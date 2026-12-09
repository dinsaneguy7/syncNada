package com.syncnada.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.PlaybackParams
import com.syncnada.app.sync.ClockSynchronizer
import com.syncnada.app.sync.DriftAction
import com.syncnada.app.sync.DriftCorrector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

data class PlaybackTelemetry(
    val trackId: String?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val driftMs: Double,
    val playbackSpeed: Float,
    val bufferHealthPercent: Int,
    val hardSeeksCount: Int
)

/**
 * Low-level synchronized native audio engine built on AudioTrack + MediaCodec + monotonic
 * SystemClock.elapsedRealtimeNanos() and AudioTimestamp telemetry.
 */
class SyncAudioPlayer(
    private val clockProvider: ClockProvider = SystemClockProvider(),
    private val clockSync: ClockSynchronizer,
    private val driftCorrector: DriftCorrector = DriftCorrector()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var playbackJob: Job? = null
    private var clickJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var decoder: AudioDecoder? = null

    @Volatile
    var currentTrackId: String? = null
        private set

    @Volatile
    var currentFile: File? = null
        private set

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var localAppVolume: Float = 1.0f
        private set

    @Volatile
    var calibrationOffsetMs: Int = 0

    @Volatile
    private var anchorHostTimeNanos: Long = 0L

    @Volatile
    private var anchorTrackPosMs: Long = 0L

    @Volatile
    private var currentTrackDurationMs: Long = 0L

    @Volatile
    private var basePlayheadMs: Long = 0L

    @Volatile
    private var baselineFrameOffset: Long = 0L

    @Volatile
    private var framesWrittenTotal: Long = 0L

    @Volatile
    private var currentSampleRate: Int = 44100

    @Volatile
    private var currentChannels: Int = 2

    @Volatile
    private var currentSpeed: Float = 1.0f

    @Volatile
    private var lastDriftMs: Double = 0.0

    @Volatile
    private var hardSeeksCount: Int = 0

    @Volatile
    private var playbackStartedWallMs: Long = 0L

    @Volatile
    private var lastHardSeekWallMs: Long = 0L

    @Volatile
    private var lastSpeedChangeWallMs: Long = 0L

    @Volatile
    private var pendingNextTrack: Triple<String, File, Long>? = null

    var onTrackCompleted: ((String) -> Unit)? = null
    var onTelemetry: ((PlaybackTelemetry) -> Unit)? = null

    private val trackLock = Any()

    fun setLocalVolume(volume: Float, rampMs: Long = 0L) {
        val target = volume.coerceIn(0f, 1f)
        if (rampMs <= 0L) {
            localAppVolume = target
            runCatching { audioTrack?.setVolume(target) }
            return
        }
        val start = localAppVolume
        scope.launch {
            val steps = 15
            val stepDelay = (rampMs / steps).coerceAtLeast(10L)
            for (i in 1..steps) {
                val fraction = i.toFloat() / steps.toFloat()
                val v = start + (target - start) * fraction
                localAppVolume = v
                runCatching { audioTrack?.setVolume(v) }
                delay(stepDelay)
            }
        }
    }

    fun stageNextTrack(trackId: String, file: File, scheduledHostStartNanos: Long) {
        pendingNextTrack = Triple(trackId, file, scheduledHostStartNanos)
    }

    fun clearStagedNextTrack() {
        pendingNextTrack = null
    }

    fun playAtHostTime(
        trackId: String,
        file: File,
        durationMs: Long,
        scheduledHostStartNanos: Long,
        startPositionMs: Long
    ) {
        stopPlaybackOnly()
        currentTrackId = trackId
        currentFile = file
        currentTrackDurationMs = durationMs
        anchorHostTimeNanos = scheduledHostStartNanos
        anchorTrackPosMs = startPositionMs
        isPlaying = true

        playbackJob = scope.launch {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            val nowHostNanos = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
            var effectiveStartPosMs = startPositionMs
            var waitNanos = scheduledHostStartNanos - nowHostNanos

            if (waitNanos < 0L) {
                val elapsedMs = (-waitNanos) / 1_000_000L
                effectiveStartPosMs = (startPositionMs + elapsedMs + calibrationOffsetMs).coerceAtLeast(0L)
                waitNanos = 0L
            }

            if (durationMs > 0L && effectiveStartPosMs >= durationMs) {
                isPlaying = false
                onTrackCompleted?.invoke(trackId)
                return@launch
            }

            val dec = AudioDecoder()
            var fmt = try {
                dec.open(file, effectiveStartPosMs)
            } catch (_: Throwable) {
                dec.close()
                isPlaying = false
                return@launch
            }
            decoder = dec
            currentSampleRate = fmt.sampleRate
            currentChannels = fmt.channelCount
            if (currentTrackDurationMs <= 0L && fmt.durationUs > 0L) {
                currentTrackDurationMs = fmt.durationUs / 1000L
            }

            // Pre-decode initial PCM frames so any INFO_OUTPUT_FORMAT_CHANGED resolves BEFORE AudioTrack starts!
            val preBuffer = ArrayList<ByteArray>()
            var preBytes = 0
            var warmupRetries = 0
            val targetPreBytes = fmt.sampleRate * fmt.channelCount * 2 / 8 // ~125ms
            while (preBytes < targetPreBytes && isActive && warmupRetries < 25) {
                val chunk = dec.readNextPcmChunk(10_000L) ?: break
                if (chunk.first.isNotEmpty()) {
                    preBuffer.add(chunk.first)
                    preBytes += chunk.first.size
                    if (chunk.second >= 0L && preBuffer.size == 1) {
                        basePlayheadMs = (chunk.second / 1000L).coerceAtLeast(0L)
                    }
                    fmt = dec.format
                } else {
                    warmupRetries++
                }
            }
            currentSampleRate = fmt.sampleRate
            currentChannels = fmt.channelCount

            var track = createAudioTrack(fmt.sampleRate, fmt.channelCount)
            synchronized(trackLock) {
                audioTrack = track
                framesWrittenTotal = 0L
                baselineFrameOffset = 0L
                if (preBuffer.isEmpty()) {
                    basePlayheadMs = effectiveStartPosMs
                }
                currentSpeed = 1.0f
                track.setVolume(localAppVolume)
            }

            // Write pre-decoded frames BEFORE countdown so track.play() fires instantaneously!
            for (buf in preBuffer) {
                writePcm(track, buf, fmt.channelCount)
            }

            if (waitNanos > 0L) {
                val targetLocalNanos = clockSync.localTimeFromHost(scheduledHostStartNanos)
                val remainingNanos = targetLocalNanos - clockProvider.elapsedRealtimeNanos()
                if (remainingNanos > 2_000_000L) {
                    val waitMs = (remainingNanos / 1_000_000L) - 2L
                    if (waitMs > 0L) delay(waitMs)
                    while (clockProvider.elapsedRealtimeNanos() < targetLocalNanos && isActive) {
                        Thread.yield()
                    }
                }
            }

            if (!isActive || !isPlaying) {
                dec.close()
                return@launch
            }

            val nowWall = System.currentTimeMillis()
            playbackStartedWallMs = nowWall
            lastHardSeekWallMs = nowWall

            synchronized(trackLock) {
                track.play()
            }

            var lastDriftCheckMs = nowWall
            var lastTelemetryMs = 0L

            while (isActive && isPlaying) {
                val chunk = dec.readNextPcmChunk(10_000L)
                if (chunk == null) {
                    val remainingFrames = (framesWrittenTotal - queryRawPlaybackHeadFrames(track)).coerceAtLeast(0L)
                    val drainMs = ((remainingFrames * 1000L) / currentSampleRate.coerceAtLeast(8000)).coerceIn(0L, 400L)
                    if (drainMs > 0L) delay(drainMs)

                    pendingNextTrack = null
                    isPlaying = false
                    onTrackCompleted?.invoke(trackId)
                    break
                }

                // If codec changed output sampleRate/channelCount mid-stream, recreate AudioTrack cleanly.
                val latestFmt = dec.format
                if (latestFmt.sampleRate != currentSampleRate || latestFmt.channelCount != currentChannels) {
                    val currentPos = measureActualTrackPositionMs(track)
                    currentSampleRate = latestFmt.sampleRate
                    currentChannels = latestFmt.channelCount
                    val newTrack = createAudioTrack(currentSampleRate, currentChannels)
                    synchronized(trackLock) {
                        runCatching { track.stop() }
                        runCatching { track.release() }
                        track = newTrack
                        audioTrack = newTrack
                        framesWrittenTotal = 0L
                        baselineFrameOffset = 0L
                        basePlayheadMs = currentPos
                        currentSpeed = 1.0f
                        newTrack.setVolume(localAppVolume)
                        newTrack.play()
                    }
                }

                if (chunk.first.isNotEmpty()) {
                    writePcm(track, chunk.first, currentChannels)
                }

                val nowWallMs = System.currentTimeMillis()
                if (nowWallMs - lastDriftCheckMs >= 400L) {
                    lastDriftCheckMs = nowWallMs
                    track = evaluateAndCorrectDrift(track, dec, nowWallMs)
                }

                if (nowWallMs - lastTelemetryMs >= 200L) {
                    lastTelemetryMs = nowWallMs
                    val posMs = measureActualTrackPositionMs(track)
                    onTelemetry?.invoke(
                        PlaybackTelemetry(
                            trackId = currentTrackId,
                            isPlaying = isPlaying,
                            positionMs = posMs,
                            durationMs = currentTrackDurationMs,
                            driftMs = lastDriftMs,
                            playbackSpeed = currentSpeed,
                            bufferHealthPercent = if (framesWrittenTotal > 0) 100 else 50,
                            hardSeeksCount = hardSeeksCount
                        )
                    )
                }
            }
        }
    }

    fun pause(atTrackPosMs: Long) {
        isPlaying = false
        anchorTrackPosMs = atTrackPosMs
        playbackJob?.cancel()
        synchronized(trackLock) {
            runCatching { audioTrack?.pause() }
            runCatching { audioTrack?.flush() }
        }
        onTelemetry?.invoke(
            PlaybackTelemetry(
                trackId = currentTrackId,
                isPlaying = false,
                positionMs = atTrackPosMs,
                durationMs = currentTrackDurationMs,
                driftMs = 0.0,
                playbackSpeed = 1.0f,
                bufferHealthPercent = 100,
                hardSeeksCount = hardSeeksCount
            )
        )
    }

    fun stopAll() {
        stopPlaybackOnly()
        stopClickTrack()
        currentTrackId = null
        currentFile = null
    }

    private fun stopPlaybackOnly() {
        isPlaying = false
        playbackJob?.cancel()
        playbackJob = null
        synchronized(trackLock) {
            runCatching { audioTrack?.pause() }
            runCatching { audioTrack?.flush() }
            runCatching { audioTrack?.release() }
            audioTrack = null
        }
        decoder?.close()
        decoder = null
    }

    private fun evaluateAndCorrectDrift(track: AudioTrack, dec: AudioDecoder, nowWallMs: Long): AudioTrack {
        // Give AudioFlinger / DSP pipeline 1500ms after startup or seek before evaluating drift.
        if (nowWallMs - playbackStartedWallMs < 1500L) return track
        if (nowWallMs - lastHardSeekWallMs < 2500L) return track

        val rawFrames = queryRawPlaybackHeadFrames(track)
        if (rawFrames <= baselineFrameOffset) return track

        val nowHostNanos = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
        val elapsedSinceAnchorMs = ((nowHostNanos - anchorHostTimeNanos) / 1_000_000L).coerceAtLeast(0L)
        val expectedPosMs = anchorTrackPosMs + elapsedSinceAnchorMs
        val actualPosMs = measureActualTrackPositionMs(track)

        when (val action = driftCorrector.evaluate(expectedPosMs, actualPosMs, calibrationOffsetMs)) {
            is DriftAction.None -> {
                lastDriftMs = action.driftMs
                if (currentSpeed != 1.0f) {
                    applyPlaybackSpeed(track, 1.0f, nowWallMs)
                }
            }
            is DriftAction.AdjustSpeed -> {
                lastDriftMs = action.driftMs
                applyPlaybackSpeed(track, action.speed, nowWallMs)
            }
            is DriftAction.HardSeek -> {
                lastDriftMs = action.driftMs
                lastHardSeekWallMs = nowWallMs
                hardSeeksCount++
                // Recreate AudioTrack cleanly so framePosition is guaranteed to reset to 0 on all HALs.
                dec.seekTo(action.targetPositionMs)
                val seekPreBuffer = ArrayList<ByteArray>()
                var seekBytes = 0
                var retries = 0
                while (seekBytes < 8192 && retries < 15) {
                    val c = dec.readNextPcmChunk(5_000L) ?: break
                    if (c.first.isNotEmpty()) {
                        seekPreBuffer.add(c.first)
                        seekBytes += c.first.size
                    } else {
                        retries++
                    }
                }
                val freshTrack = createAudioTrack(currentSampleRate, currentChannels)
                synchronized(trackLock) {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                    audioTrack = freshTrack
                    framesWrittenTotal = 0L
                    baselineFrameOffset = 0L
                    basePlayheadMs = action.targetPositionMs
                    currentSpeed = 1.0f
                    freshTrack.setVolume(localAppVolume)
                }
                for (b in seekPreBuffer) {
                    writePcm(freshTrack, b, currentChannels)
                }
                synchronized(trackLock) {
                    freshTrack.play()
                }
                return freshTrack
            }
        }
        return track
    }

    private fun applyPlaybackSpeed(track: AudioTrack, speed: Float, nowWallMs: Long) {
        if (abs(speed - currentSpeed) < 0.004f) return
        if (speed != 1.0f && nowWallMs - lastSpeedChangeWallMs < 600L) return
        lastSpeedChangeWallMs = nowWallMs
        currentSpeed = speed
        runCatching {
            val params = PlaybackParams().setSpeed(speed).setPitch(1.0f)
            track.playbackParams = params
        }
    }

    private fun writePcm(track: AudioTrack, bytes: ByteArray, channelCount: Int) {
        var offset = 0
        while (offset < bytes.size && isPlaying) {
            val written = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written > 0) {
                offset += written
                val bytesPerFrame = 2 * channelCount
                if (bytesPerFrame > 0) {
                    framesWrittenTotal += (written / bytesPerFrame).toLong()
                }
            } else {
                break
            }
        }
    }

    fun measureActualTrackPositionMs(): Long {
        val track = audioTrack ?: return anchorTrackPosMs
        return measureActualTrackPositionMs(track)
    }

    private fun measureActualTrackPositionMs(track: AudioTrack): Long {
        val playedFrames = (queryInterpolatedPlaybackHeadFrames(track) - baselineFrameOffset).coerceAtLeast(0L)
        val playedMs = (playedFrames * 1000L) / currentSampleRate.coerceAtLeast(8000)
        return basePlayheadMs + playedMs
    }

    private fun queryRawPlaybackHeadFrames(track: AudioTrack): Long {
        val ts = AudioTimestamp()
        if (track.getTimestamp(ts) && ts.framePosition > 0L) {
            return ts.framePosition
        }
        return track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
    }

    private fun queryInterpolatedPlaybackHeadFrames(track: AudioTrack): Long {
        val ts = AudioTimestamp()
        if (track.getTimestamp(ts) && ts.framePosition > 0L) {
            val deltaNanos = (System.nanoTime() - ts.nanoTime).coerceIn(0L, 500_000_000L)
            val extraFrames = (deltaNanos * currentSampleRate.toLong()) / 1_000_000_000L
            return ts.framePosition + extraFrames
        }
        return track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
    }

    private fun createAudioTrack(sampleRate: Int, channelCount: Int): AudioTrack {
        val channelMask = if (channelCount <= 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(8192)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    fun startClickTrack() {
        stopClickTrack()
        clickJob = scope.launch {
            val sr = 44100
            val track = createAudioTrack(sr, 1)
            track.setVolume(localAppVolume)
            track.play()

            val clickSamples = sr / 40
            val beatBuf = ShortArray(sr / 2)
            for (i in 0 until clickSamples) {
                val env = 1.0 - (i.toDouble() / clickSamples)
                beatBuf[i] = (sin(2.0 * PI * 1000.0 * i / sr) * env * 22000.0).toInt().toShort()
            }
            for (i in clickSamples until beatBuf.size) {
                beatBuf[i] = 0
            }

            val periodNs = 500_000_000L
            val hostNow = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
            val nextBeatHost = ((hostNow / periodNs) + 1L) * periodNs - (calibrationOffsetMs * 1_000_000L)
            val waitLocal = clockSync.localTimeFromHost(nextBeatHost)
            while (clockProvider.elapsedRealtimeNanos() < waitLocal && isActive) {
                delay(2)
            }

            try {
                while (isActive) {
                    track.write(beatBuf, 0, beatBuf.size, AudioTrack.WRITE_BLOCKING)
                }
            } finally {
                runCatching {
                    track.pause()
                    track.flush()
                    track.release()
                }
            }
        }
    }

    fun stopClickTrack() {
        clickJob?.cancel()
        clickJob = null
    }
}
