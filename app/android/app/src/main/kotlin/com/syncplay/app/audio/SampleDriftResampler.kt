package com.syncplay.app.audio

import kotlin.math.abs

/**
 * Pure-Kotlin sample-level PCM 16-bit stereo/mono drift corrector (frame drop/insert).
 * - |driftMs| <= 4.0: deadband (no modification)
 * - 4.0 < |driftMs| <= 100.0: sample-level frame drop or interpolated insert
 * - |driftMs| > 100.0: hard seek
 */
class SampleDriftResampler(
    val deadbandMs: Double = 4.0,
    val hardSeekThresholdMs: Double = 100.0
) {
    sealed class DriftDecision {
        data class None(val driftMs: Double) : DriftDecision()
        data class Resample(val driftMs: Double, val insertFrames: Boolean, val everyNFrames: Int) : DriftDecision()
        data class HardSeek(val driftMs: Double, val targetPositionMs: Long) : DriftDecision()
    }

    data class ResampleResult(
        val pcmBytes: ByteArray,
        val sourceFrames: Int,
        val outputFrames: Int
    )

    fun evaluate(
        expectedHostTrackPositionMs: Long,
        actualDeviceTrackPositionMs: Long,
        earphoneDelayMs: Int
    ): DriftDecision {
        val targetMs = (expectedHostTrackPositionMs + earphoneDelayMs).coerceAtLeast(0L)
        val driftMs = (actualDeviceTrackPositionMs - targetMs).toDouble()
        val absDrift = abs(driftMs)

        return when {
            absDrift <= deadbandMs -> DriftDecision.None(driftMs)
            absDrift > hardSeekThresholdMs -> DriftDecision.HardSeek(driftMs, targetMs)
            else -> {
                // Map 4..100ms drift to 1 frame dropped/inserted every 240..64 frames (~0.4%..1.5% rate)
                val norm = ((absDrift - deadbandMs) / (hardSeekThresholdMs - deadbandMs)).coerceIn(0.0, 1.0)
                val step = (240 - (norm * 176.0).toInt()).coerceIn(64, 240)
                // If device is ahead (driftMs > 0), insert frames to slow down; if behind (< 0), drop frames to catch up.
                DriftDecision.Resample(
                    driftMs = driftMs,
                    insertFrames = driftMs > 0.0,
                    everyNFrames = step
                )
            }
        }
    }

    fun processPcm16(
        pcmBytes: ByteArray,
        channels: Int,
        decision: DriftDecision
    ): ResampleResult {
        val bytesPerFrame = (2 * channels).coerceAtLeast(2)
        val totalFrames = pcmBytes.size / bytesPerFrame
        if (totalFrames <= 2 || decision !is DriftDecision.Resample) {
            return ResampleResult(pcmBytes, totalFrames, totalFrames)
        }

        val step = decision.everyNFrames.coerceAtLeast(16)
        val out = ArrayList<Byte>(pcmBytes.size + 64)
        var outFrames = 0

        var frame = 0
        while (frame < totalFrames) {
            val byteOffset = frame * bytesPerFrame
            if (!decision.insertFrames && frame > 0 && frame % step == 0 && frame + 1 < totalFrames) {
                // Drop this frame to speed up slightly; blend neighbor subtly to avoid click.
                frame++
                continue
            }

            for (b in 0 until bytesPerFrame) {
                out.add(pcmBytes[byteOffset + b])
            }
            outFrames++

            if (decision.insertFrames && frame > 0 && frame % step == 0 && frame + 1 < totalFrames) {
                // Insert one linearly interpolated frame to slow down slightly.
                val nextOffset = (frame + 1) * bytesPerFrame
                for (ch in 0 until channels) {
                    val s0 = ((pcmBytes[byteOffset + ch * 2 + 1].toInt() shl 8) or
                        (pcmBytes[byteOffset + ch * 2].toInt() and 0xFF)).toShort().toInt()
                    val s1 = ((pcmBytes[nextOffset + ch * 2 + 1].toInt() shl 8) or
                        (pcmBytes[nextOffset + ch * 2].toInt() and 0xFF)).toShort().toInt()
                    val avg = ((s0 + s1) / 2).toShort().toInt()
                    out.add((avg and 0xFF).toByte())
                    out.add(((avg ushr 8) and 0xFF).toByte())
                }
                outFrames++
            }
            frame++
        }

        return ResampleResult(out.toByteArray(), totalFrames, outFrames)
    }
}
