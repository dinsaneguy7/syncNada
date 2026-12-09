package com.syncnada.app

import com.syncnada.app.sync.ClockSynchronizer
import com.syncnada.app.sync.SyncSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ClockSynchronizerTest {

    @Test
    fun batchOfEightSelectsLowRttSamplesAndEstimatesAccurateOffset() {
        val sync = ClockSynchronizer(minBatchSize = 8)
        val trueOffsetNanos = 125_000_000L // Host is 125 ms ahead

        // 6 clean low-RTT samples (~4ms RTT), 2 noisy high-RTT spike samples (~120ms RTT)
        for (i in 0 until 7) {
            val t1 = 1_000_000_000L + i * 50_000_000L
            val rtt = if (i == 2 || i == 5) 120_000_000L else 4_000_000L
            val asymmetricSkew = if (i == 2) 40_000_000L else 0L
            val t2 = t1 + trueOffsetNanos + (rtt / 2L) + asymmetricSkew
            val t3 = t2 + 100_000L
            val t4 = t1 + rtt + 100_000L
            val res = sync.addSample(SyncSample(t1, t2, t3, t4))
            assertNull(res)
        }

        val t1 = 2_000_000_000L
        val t2 = t1 + trueOffsetNanos + 2_000_000L
        val t3 = t2 + 100_000L
        val t4 = t1 + 4_100_000L
        val estimate = sync.addSample(SyncSample(t1, t2, t3, t4))

        assertNotNull(estimate)
        assertTrue(estimate!!.locked)
        assertEquals(8, estimate.sampleCount)
        assertTrue(
            "Expected offset near 125ms, got ${estimate.offsetMs}ms",
            abs(estimate.offsetNanos - trueOffsetNanos) < 2_000_000L
        )
        assertTrue(estimate.uncertaintyMs < 10.0)
    }

    @Test
    fun negativeRttSamplesAreIgnored() {
        val sync = ClockSynchronizer(minBatchSize = 8)
        val bad = SyncSample(t1ClientNanos = 1000L, t2HostNanos = 2000L, t3HostNanos = 9000L, t4ClientNanos = 2000L)
        assertNull(sync.addSample(bad))
    }
}
