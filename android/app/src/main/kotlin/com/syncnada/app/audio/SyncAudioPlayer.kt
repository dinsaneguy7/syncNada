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
    private var pendingNextTrack: Triple<String, File, Long>? = null // trackId, file, scheduledHostStartNanos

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

    /**
     * Stages the next track before the current track completes for gapless scheduled transition.
     */
    fun stageNextTrack(trackId: String, file: File, scheduledHostStartNanos: Long) {
        pendingNextTrack = Triple(trackId, file, scheduledHostStartNanos)
    }

    fun clearStagedNextTrack() {
        pendingNextTrack = null
    }

    /**
     * Schedules playback of [file] at an exact future host-time timestamp [scheduledHostStartNanos]
     * starting at [startPositionMs]. If [scheduledHostStartNanos] is already in the past (e.g., late join),
     * computes exact live offset and begins cleanly.
     */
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
            val nowHostNanos = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
            var effectiveStartPosMs = startPositionMs
            var waitNanos = scheduledHostStartNanos - nowHostNanos

            if (waitNanos < 0L) {
                // Late join or command arrived slightly past countdown: advance start position to live timeline.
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
            val fmt = try {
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

            val track = createAudioTrack(fmt.sampleRate, fmt.channelCount)
            synchronized(trackLock) {
                audioTrack = track
                framesWrittenTotal = 0L
                basePlayheadMs = effectiveStartPosMs
                currentSpeed = 1.0f
                track.setVolume(localAppVolume)
            }

            // Pre-decode first few frames before scheduled countdown fires so audio starts on the dot.
            val preBuffer = ArrayList<ByteArray>()
            var preBytes = 0
            val targetPreBytes = fmt.sampleRate * fmt.channelCount * 2 / 10 // ~100ms
            while (preBytes < targetPreBytes && isActive) {
                val chunk = dec.readNextPcmChunk(5_000L) ?: break
                if (chunk.first.isNotEmpty()) {
                    preBuffer.add(chunk.first)
                    preBytes += chunk.first.size
                    if (chunk.second >= 0L && preBuffer.size == 1) {
                        basePlayheadMs = chunk.second / 1000L
                    }
                } else {
                    break
                }
            }

            if (waitNanos > 2_000_000L) {
                val waitMs = (waitNanos / 1_000_000L) - 2L
                if (waitMs > 0L) delay(waitMs)
                val targetLocalNanos = clockSync.localTimeFromHost(scheduledHostStartNanos)
                while (clockProvider.elapsedRealtimeNanos() < targetLocalNanos && isActive) {
                    // Tight sub-2ms busy-yield for crisp speaker alignment.
                    Thread.yield()
                }
            }

            if (!isActive || !isPlaying) {
                dec.close()
                return@launch
            }

            synchronized(trackLock) {
                track.play()
            }

            for (buf in preBuffer) {
                writePcm(track, buf, fmt.channelCount)
            }

            var lastDriftCheckMs = System.currentTimeMillis()
            var lastTelemetryMs = 0L

            while (isActive && isPlaying) {
                val chunk = dec.readNextPcmChunk(10_000L)
                if (chunk == null) {
                    // End of track reached — wait briefly for AudioTrack to drain and transition seamlessly.
                    val remainingFrames = (framesWrittenTotal - queryPlaybackHeadFrames(track)).coerceAtLeast(0L)
                    val drainMs = ((remainingFrames * 1000L) / fmt.sampleRate).coerceIn(0L, 400L)
                    if (drainMs > 0L) delay(drainMs)

                    val staged = pendingNextTrack
                    if (staged != null) {
                        pendingNextTrack = null
                        val nextHostNow = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
                        val nextStart = if (staged.third > nextHostNow) staged.third else nextHostNow + 50_000_000L
                        onTrackCompleted?.invoke(trackId)
                        // Coordinator or staged handoff takes over immediately.
                    } else {
                        isPlaying = false
                        onTrackCompleted?.invoke(trackId)
                    }
                    break
                }

                if (chunk.first.isNotEmpty()) {
                    writePcm(track, chunk.first, fmt.channelCount)
                }

                val nowWallMs = System.currentTimeMillis()
                if (nowWallMs - lastDriftCheckMs >= 150L) {
                    lastDriftCheckMs = nowWallMs
                    evaluateAndCorrectDrift(track, dec)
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

    private fun evaluateAndCorrectDrift(track: AudioTrack, dec: AudioDecoder) {
        val nowHostNanos = clockSync.hostTimeFromLocal(clockProvider.elapsedRealtimeNanos())
        val elapsedSinceAnchorMs = ((nowHostNanos - anchorHostTimeNanos) / 1_000_000L).coerceAtLeast(0L)
        val expectedPosMs = anchorTrackPosMs + elapsedSinceAnchorMs
        val actualPosMs = measureActualTrackPositionMs(track)

        when (val action = driftCorrector.evaluate(expectedPosMs, actualPosMs, calibrationOffsetMs)) {
            is DriftAction.None -> {
                lastDriftMs = action.driftMs
                if (currentSpeed != 1.0f) {
                    applyPlaybackSpeed(track, 1.0f)
                }
            }
            is DriftAction.AdjustSpeed -> {
                lastDriftMs = action.driftMs
                applyPlaybackSpeed(track, action.speed)
            }
            is DriftAction.HardSeek -> {
                lastDriftMs = action.driftMs
                hardSeeksCount++
                synchronized(trackLock) {
                    runCatching {
                        track.pause()
                        track.flush()
                        dec.seekTo(action.targetPositionMs)
                        framesWrittenTotal = 0L
                        basePlayheadMs = action.targetPositionMs
                        applyPlaybackSpeed(track, 1.0f)
                        track.play()
                    }
                }
            }
        }
    }

    private fun applyPlaybackSpeed(track: AudioTrack, speed: Float) {
        if (kotlin.math.abs(speed - currentSpeed) < 0.0008f) return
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
        val playedFrames = queryPlaybackHeadFrames(track)
        val playedMs = (playedFrames * 1000L) / currentSampleRate.coerceAtLeast(8000)
        return basePlayheadMs + playedMs
    }

    private fun queryPlaybackHeadFrames(track: AudioTrack): Long {
        val ts = AudioTimestamp()
        if (track.getTimestamp(ts)) {
            return ts.framePosition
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
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /**
     * Generates a crisp 1000 Hz metronome click every 500 ms aligned to the host timeline
     * for Bluetooth and speaker output latency calibration.
     */
    fun startClickTrack() {
        stopClickTrack()
        clickJob = scope.launch {
            val sr = 44100
            val track = createAudioTrack(sr, 1)
            track.setVolume(localAppVolume)
            track.play()

            val clickSamples = sr / 40 // 25 ms click burst
            val silenceSamples = (sr / 2) - clickSamples // 475 ms silence = 500 ms beat
            val beatBuf = ShortArray(sr / 2)
            for (i in 0 until clickSamples) {
                val env = 1.0 - (i.toDouble() / clickSamples)
                beatBuf[i] = (sin(2.0 * PI * 1000.0 * i / sr) * env * 22000.0).toInt().toShort()
            }
            for (i in clickSamples until beatBuf.size) {
                beatBuf[i] = 0
            }

            // Align first beat to next 500ms boundary in calibrated host time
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
