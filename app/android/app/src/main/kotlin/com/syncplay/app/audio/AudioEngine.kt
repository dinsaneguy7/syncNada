package com.syncplay.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class AudioTelemetry(
    val trackId: String?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val driftMs: Double,
    val bufferHealthPercent: Int,
    val hardSeeksCount: Int
)

/**
 * Low-level MediaCodec + AudioTrack audio engine using AudioTrack.getTimestamp()
 * and sample-level frame drop/insert drift correction (hard seek only > 100 ms).
 */
class AudioEngine(
    private val resampler: SampleDriftResampler = SampleDriftResampler(),
    private val hostClockNowNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val localFromHostNanos: (Long) -> Long = { it }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val trackLock = Any()

    private var playbackJob: Job? = null
    private var volumeRampJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var decoder: AudioDecoder? = null

    @Volatile var currentTrackId: String? = null; private set
    @Volatile var isPlaying: Boolean = false; private set
    @Volatile var currentGain: Float = 1.0f; private set
    @Volatile var earphoneDelayMs: Int = 0
    @Volatile var synchronizeToHostTimeline: Boolean = false

    @Volatile private var anchorHostNanos: Long = 0L
    @Volatile private var anchorPosMs: Long = 0L
    @Volatile private var trackDurationMs: Long = 0L
    @Volatile private var basePlayheadMs: Long = 0L
    @Volatile private var netResampleFrameDelta: Long = 0L
    @Volatile private var framesWrittenTotal: Long = 0L
    @Volatile private var sampleRate: Int = 44100
    @Volatile private var channels: Int = 2
    @Volatile private var lastDriftMs: Double = 0.0
    @Volatile private var hardSeeksCount: Int = 0
    @Volatile private var startedWallMs: Long = 0L
    @Volatile private var lastHardSeekWallMs: Long = 0L
    @Volatile private var currentDecision: SampleDriftResampler.DriftDecision =
        SampleDriftResampler.DriftDecision.None(0.0)

    var onTrackCompleted: ((String) -> Unit)? = null
    var onTelemetry: ((AudioTelemetry) -> Unit)? = null

    fun setOutputGain(gain: Float, rampMs: Long = 300L) {
        val target = gain.coerceIn(0f, 1f)
        volumeRampJob?.cancel()
        if (rampMs <= 0L) {
            currentGain = target
            runCatching { audioTrack?.setVolume(target) }
            return
        }
        val start = currentGain
        volumeRampJob = scope.launch {
            val steps = 15
            val stepDelay = (rampMs / steps).coerceAtLeast(10L)
            for (i in 1..steps) {
                val v = start + (target - start) * (i.toFloat() / steps.toFloat())
                currentGain = v
                runCatching { audioTrack?.setVolume(v) }
                delay(stepDelay)
            }
        }
    }

    fun play(
        trackId: String,
        file: File,
        durationMs: Long,
        scheduledHostStartNanos: Long,
        startPositionMs: Long,
        syncToHost: Boolean
    ) {
        stopPlaybackOnly()
        currentTrackId = trackId
        trackDurationMs = durationMs
        anchorHostNanos = scheduledHostStartNanos
        anchorPosMs = startPositionMs
        synchronizeToHostTimeline = syncToHost
        isPlaying = true

        playbackJob = scope.launch {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            val nowHostNanos = hostClockNowNanos()
            var effectiveStartMs = startPositionMs
            var waitNanos = scheduledHostStartNanos - nowHostNanos

            if (syncToHost && waitNanos < 0L) {
                val elapsedMs = (-waitNanos) / 1_000_000L
                effectiveStartMs = (startPositionMs + elapsedMs + earphoneDelayMs).coerceAtLeast(0L)
                waitNanos = 0L
            } else if (!syncToHost) {
                waitNanos = 0L
            }

            if (durationMs > 0L && effectiveStartMs >= durationMs) {
                isPlaying = false
                onTrackCompleted?.invoke(trackId)
                return@launch
            }

            val dec = AudioDecoder()
            var fmt = try {
                dec.open(file, effectiveStartMs)
            } catch (_: Throwable) {
                dec.close()
                isPlaying = false
                return@launch
            }
            decoder = dec
            if (trackDurationMs <= 0L && fmt.durationUs > 0L) {
                trackDurationMs = fmt.durationUs / 1000L
            }

            val preBuffer = ArrayList<ByteArray>()
            var preBytes = 0
            var retries = 0
            val targetPreBytes = fmt.sampleRate * fmt.channelCount * 2 / 8
            while (preBytes < targetPreBytes && isActive && retries < 25) {
                val chunk = dec.readNextPcmChunk(10_000L) ?: break
                if (chunk.first.isNotEmpty()) {
                    preBuffer.add(chunk.first)
                    preBytes += chunk.first.size
                    if (chunk.second >= 0L && preBuffer.size == 1) {
                        basePlayheadMs = (chunk.second / 1000L).coerceAtLeast(0L)
                    }
                    fmt = dec.format
                } else {
                    retries++
                }
            }
            sampleRate = fmt.sampleRate
            channels = fmt.channelCount

            var track = createAudioTrack(sampleRate, channels)
            synchronized(trackLock) {
                audioTrack = track
                framesWrittenTotal = 0L
                netResampleFrameDelta = 0L
                if (preBuffer.isEmpty()) basePlayheadMs = effectiveStartMs
                track.setVolume(currentGain)
            }

            for (buf in preBuffer) {
                writePcm(track, buf, channels)
            }

            if (syncToHost && waitNanos > 0L) {
                val targetLocalNanos = localFromHostNanos(scheduledHostStartNanos)
                val remaining = targetLocalNanos - SystemClock.elapsedRealtimeNanos()
                if (remaining > 2_000_000L) {
                    val waitMs = (remaining / 1_000_000L) - 2L
                    if (waitMs > 0L) delay(waitMs)
                    while (SystemClock.elapsedRealtimeNanos() < targetLocalNanos && isActive) {
                        Thread.yield()
                    }
                }
            }

            if (!isActive || !isPlaying) {
                dec.close()
                return@launch
            }

            val nowWall = System.currentTimeMillis()
            startedWallMs = nowWall
            lastHardSeekWallMs = nowWall

            synchronized(trackLock) { track.play() }

            var lastDriftEvalMs = nowWall
            var lastTelemetryMs = 0L

            while (isActive && isPlaying) {
                val chunk = dec.readNextPcmChunk(10_000L)
                if (chunk == null) {
                    val remainingFrames = (framesWrittenTotal - queryRawFrames(track)).coerceAtLeast(0L)
                    val drainMs = ((remainingFrames * 1000L) / sampleRate.coerceAtLeast(8000)).coerceIn(0L, 400L)
                    if (drainMs > 0L) delay(drainMs)
                    isPlaying = false
                    onTrackCompleted?.invoke(trackId)
                    break
                }

                val latestFmt = dec.format
                if (latestFmt.sampleRate != sampleRate || latestFmt.channelCount != channels) {
                    val pos = measurePositionMs(track)
                    sampleRate = latestFmt.sampleRate
                    channels = latestFmt.channelCount
                    val fresh = createAudioTrack(sampleRate, channels)
                    synchronized(trackLock) {
                        runCatching { track.stop() }
                        runCatching { track.release() }
                        track = fresh
                        audioTrack = fresh
                        framesWrittenTotal = 0L
                        netResampleFrameDelta = 0L
                        basePlayheadMs = pos
                        fresh.setVolume(currentGain)
                        fresh.play()
                    }
                }

                if (chunk.first.isNotEmpty()) {
                    val resampled = resampler.processPcm16(chunk.first, channels, currentDecision)
                    netResampleFrameDelta += (resampled.outputFrames - resampled.sourceFrames)
                    writePcm(track, resampled.pcmBytes, channels)
                }

                val nowMs = System.currentTimeMillis()
                if (synchronizeToHostTimeline && nowMs - lastDriftEvalMs >= 250L) {
                    lastDriftEvalMs = nowMs
                    track = evaluateDrift(track, dec, nowMs)
                }

                if (nowMs - lastTelemetryMs >= 250L) {
                    lastTelemetryMs = nowMs
                    onTelemetry?.invoke(
                        AudioTelemetry(
                            trackId = currentTrackId,
                            isPlaying = isPlaying,
                            positionMs = measurePositionMs(track),
                            durationMs = trackDurationMs,
                            driftMs = lastDriftMs,
                            bufferHealthPercent = if (framesWrittenTotal > 0) 100 else 50,
                            hardSeeksCount = hardSeeksCount
                        )
                    )
                }
            }
        }
    }

    fun pause(atPosMs: Long) {
        isPlaying = false
        anchorPosMs = atPosMs
        playbackJob?.cancel()
        synchronized(trackLock) {
            runCatching { audioTrack?.pause() }
            runCatching { audioTrack?.flush() }
        }
        onTelemetry?.invoke(
            AudioTelemetry(currentTrackId, false, atPosMs, trackDurationMs, 0.0, 100, hardSeeksCount)
        )
    }

    fun stop() {
        stopPlaybackOnly()
        currentTrackId = null
    }

    fun measureCurrentPositionMs(): Long {
        val track = audioTrack ?: return anchorPosMs
        return measurePositionMs(track)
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
        currentDecision = SampleDriftResampler.DriftDecision.None(0.0)
    }

    private fun evaluateDrift(track: AudioTrack, dec: AudioDecoder, nowWallMs: Long): AudioTrack {
        if (nowWallMs - startedWallMs < 1500L) return track
        if (nowWallMs - lastHardSeekWallMs < 2500L) return track
        val rawFrames = queryRawFrames(track)
        if (rawFrames <= 0L) return track

        val elapsedMs = ((hostClockNowNanos() - anchorHostNanos) / 1_000_000L).coerceAtLeast(0L)
        val expectedMs = anchorPosMs + elapsedMs
        val actualMs = measurePositionMs(track)

        val decision = resampler.evaluate(expectedMs, actualMs, earphoneDelayMs)
        currentDecision = decision
        when (decision) {
            is SampleDriftResampler.DriftDecision.None -> lastDriftMs = decision.driftMs
            is SampleDriftResampler.DriftDecision.Resample -> lastDriftMs = decision.driftMs
            is SampleDriftResampler.DriftDecision.HardSeek -> {
                lastDriftMs = decision.driftMs
                lastHardSeekWallMs = nowWallMs
                hardSeeksCount++
                currentDecision = SampleDriftResampler.DriftDecision.None(0.0)
                dec.seekTo(decision.targetPositionMs)
                val seekPre = ArrayList<ByteArray>()
                var bytes = 0
                var tries = 0
                var actualSeekPosMs = -1L
                while (bytes < 8192 && tries < 40) {
                    val c = dec.readNextPcmChunk(5_000L) ?: break
                    if (c.first.isNotEmpty()) {
                        val chunkMs = if (c.second >= 0L) c.second / 1000L else -1L
                        if (chunkMs in 0L until (decision.targetPositionMs - 15L)) {
                            continue
                        }
                        if (actualSeekPosMs < 0L && chunkMs >= 0L) {
                            actualSeekPosMs = chunkMs
                        }
                        seekPre.add(c.first)
                        bytes += c.first.size
                    } else tries++
                }
                val fresh = createAudioTrack(sampleRate, channels)
                synchronized(trackLock) {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                    audioTrack = fresh
                    framesWrittenTotal = 0L
                    netResampleFrameDelta = 0L
                    basePlayheadMs = if (actualSeekPosMs >= 0L) actualSeekPosMs else decision.targetPositionMs
                    fresh.setVolume(currentGain)
                }
                for (b in seekPre) writePcm(fresh, b, channels)
                synchronized(trackLock) { fresh.play() }
                return fresh
            }
        }
        return track
    }

    private fun writePcm(track: AudioTrack, bytes: ByteArray, ch: Int) {
        var offset = 0
        while (offset < bytes.size && isPlaying) {
            val w = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_BLOCKING)
            if (w > 0) {
                offset += w
                val bpf = (2 * ch).coerceAtLeast(2)
                framesWrittenTotal += (w / bpf).toLong()
            } else break
        }
    }

    private fun measurePositionMs(track: AudioTrack): Long {
        val playedFrames = (queryInterpolatedFrames(track) - netResampleFrameDelta).coerceAtLeast(0L)
        val playedMs = (playedFrames * 1000L) / sampleRate.coerceAtLeast(8000)
        return basePlayheadMs + playedMs
    }

    private fun queryRawFrames(track: AudioTrack): Long {
        val ts = AudioTimestamp()
        if (track.getTimestamp(ts) && ts.framePosition > 0L) return ts.framePosition
        return track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
    }

    private fun queryInterpolatedFrames(track: AudioTrack): Long {
        val ts = AudioTimestamp()
        if (track.getTimestamp(ts) && ts.framePosition > 0L) {
            val deltaNs = (System.nanoTime() - ts.nanoTime).coerceIn(0L, 500_000_000L)
            val extra = (deltaNs * sampleRate.toLong()) / 1_000_000_000L
            return ts.framePosition + extra
        }
        return track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
    }

    private fun createAudioTrack(sr: Int, ch: Int): AudioTrack {
        val mask = if (ch <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sr, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(8192)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setChannelMask(mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }
}
