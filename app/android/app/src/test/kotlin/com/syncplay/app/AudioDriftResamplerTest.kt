package com.syncplay.app

import com.syncplay.app.audio.SampleDriftResampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDriftResamplerTest {

    private val resampler = SampleDriftResampler(deadbandMs = 4.0, hardSeekThresholdMs = 100.0)

    @Test
    fun deadbandReturnsNoneAndLeavesPcmUntouched() {
        val decision = resampler.evaluate(10_000L, 10_003L, earphoneDelayMs = 0)
        assertTrue(decision is SampleDriftResampler.DriftDecision.None)

        val pcm = ByteArray(400) { it.toByte() }
        val res = resampler.processPcm16(pcm, channels = 2, decision = decision)
        assertEquals(100, res.sourceFrames)
        assertEquals(100, res.outputFrames)
    }

    @Test
    fun aheadDriftInsertsInterpolatedFramesToSlowDown() {
        val decision = resampler.evaluate(10_000L, 10_050L, earphoneDelayMs = 0)
        assertTrue(decision is SampleDriftResampler.DriftDecision.Resample)
        val r = decision as SampleDriftResampler.DriftDecision.Resample
        assertTrue(r.insertFrames)

        // 400 stereo frames = 1600 bytes
        val pcm = ByteArray(1600) { (it % 120).toByte() }
        val out = resampler.processPcm16(pcm, channels = 2, decision = decision)
        assertTrue(out.outputFrames > out.sourceFrames)
    }

    @Test
    fun behindDriftDropsFramesToCatchUp() {
        val decision = resampler.evaluate(10_000L, 9_950L, earphoneDelayMs = 0)
        assertTrue(decision is SampleDriftResampler.DriftDecision.Resample)
        val r = decision as SampleDriftResampler.DriftDecision.Resample
        assertTrue(!r.insertFrames)

        val pcm = ByteArray(1600) { (it % 120).toByte() }
        val out = resampler.processPcm16(pcm, channels = 2, decision = decision)
        assertTrue(out.outputFrames < out.sourceFrames)
    }

    @Test
    fun driftOver100MsTriggersHardSeekWithEarphoneDelay() {
        val decision = resampler.evaluate(10_000L, 10_000L, earphoneDelayMs = 140)
        assertTrue(decision is SampleDriftResampler.DriftDecision.HardSeek)
        assertEquals(10_140L, (decision as SampleDriftResampler.DriftDecision.HardSeek).targetPositionMs)
    }
}
