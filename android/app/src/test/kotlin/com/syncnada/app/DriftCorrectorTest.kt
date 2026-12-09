package com.syncnada.app

import com.syncnada.app.sync.DriftAction
import com.syncnada.app.sync.DriftCorrector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriftCorrectorTest {

    private val corrector = DriftCorrector(deadbandMs = 4.0, hardSeekThresholdMs = 80.0)

    @Test
    fun deadbandProducesNoSpeedChange() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_003L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.None)
    }

    @Test
    fun moderateAheadDriftSlowsPlaybackSmoothly() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_030L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.AdjustSpeed)
        val speed = (action as DriftAction.AdjustSpeed).speed
        assertTrue("Expected speed < 1.0, got $speed", speed < 1.0f && speed >= 0.98f)
    }

    @Test
    fun moderateBehindDriftSpeedsUpPlaybackSmoothly() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 9_975L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.AdjustSpeed)
        val speed = (action as DriftAction.AdjustSpeed).speed
        assertTrue("Expected speed > 1.0, got $speed", speed > 1.0f && speed <= 1.02f)
    }

    @Test
    fun excessiveDriftTriggersHardSeekWithCalibrationOffset() {
        // Bluetooth calibration +150ms => target is 10_150ms, actual is 10_000ms => -150ms drift => HardSeek(10_150)
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_000L, localCalibrationOffsetMs = 150)
        assertTrue(action is DriftAction.HardSeek)
        assertEquals(10_150L, (action as DriftAction.HardSeek).targetPositionMs)
    }
}
