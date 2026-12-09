package com.syncnada.app.sync

import kotlin.math.abs

sealed class DriftAction {
    data class None(val driftMs: Double) : DriftAction()
    data class AdjustSpeed(val speed: Float, val driftMs: Double) : DriftAction()
    data class HardSeek(val targetPositionMs: Long, val driftMs: Double) : DriftAction()
}

/**
 * Monitors continuous playback drift against the common host timeline (plus local output calibration)
 * and chooses deadband, gradual pitch-preserving resampling, or hard seek above safety threshold.
 */
class DriftCorrector(
    val deadbandMs: Double = 12.0,
    val hardSeekThresholdMs: Double = 200.0,
    val maxSpeedAdjustment: Float = 0.015f
) {
    fun evaluate(
        expectedHostTrackPositionMs: Long,
        actualDeviceTrackPositionMs: Long,
        localCalibrationOffsetMs: Int
    ): DriftAction {
        // Positive calibration advances target position to compensate Bluetooth/output latency.
        val calibratedTargetMs = (expectedHostTrackPositionMs + localCalibrationOffsetMs).coerceAtLeast(0L)
        val driftMs = (actualDeviceTrackPositionMs - calibratedTargetMs).toDouble()
        val absDrift = abs(driftMs)

        return when {
            absDrift <= deadbandMs -> DriftAction.None(driftMs)
            absDrift > hardSeekThresholdMs -> DriftAction.HardSeek(calibratedTargetMs, driftMs)
            else -> {
                // Proportional speed nudge: if ahead (driftMs > 0), slow down (< 1.0f); if behind, speed up (> 1.0f).
                val normalized = (absDrift / hardSeekThresholdMs).toFloat().coerceIn(0f, 1f)
                val delta = (0.002f + normalized * (maxSpeedAdjustment - 0.002f))
                val speed = if (driftMs > 0) 1.0f - delta else 1.0f + delta
                DriftAction.AdjustSpeed(speed.coerceIn(0.95f, 1.05f), driftMs)
            }
        }
    }
}
