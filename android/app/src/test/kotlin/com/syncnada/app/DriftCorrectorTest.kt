package com.syncnada.app

import com.syncnada.app.sync.DriftAction
import com.syncnada.app.sync.DriftCorrector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriftCorrectorTest {

    private val corrector = DriftCorrector(deadbandMs = 12.0, hardSeekThresholdMs = 200.0)

    @Test
    fun deadbandProducesNoSpeedChange() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_008L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.None)
    }

    @Test
    fun moderateAheadDriftSlowsPlaybackSmoothly() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_040L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.AdjustSpeed)
        val speed = (action as DriftAction.AdjustSpeed).speed
        assertTrue("Expected speed < 1.0, got $speed", speed < 1.0f && speed >= 0.98f)
    }

    @Test
    fun moderateBehindDriftSpeedsUpPlaybackSmoothly() {
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 9_960L, localCalibrationOffsetMs = 0)
        assertTrue(action is DriftAction.AdjustSpeed)
        val speed = (action as DriftAction.AdjustSpeed).speed
        assertTrue("Expected speed > 1.0, got $speed", speed > 1.0f && speed <= 1.02f)
    }

    @Test
    fun excessiveDriftTriggersHardSeekWithCalibrationOffset() {
        // Bluetooth calibration +250ms => target is 10_250ms, actual is 10_000ms => -250ms drift => HardSeek(10_250)
        val action = corrector.evaluate(expectedHostTrackPositionMs = 10_000L, actualDeviceTrackPositionMs = 10_000L, localCalibrationOffsetMs = 250)
        assertTrue(action is DriftAction.HardSeek)
        assertEquals(10_250L, (action as DriftAction.HardSeek).targetPositionMs)
    }
}
