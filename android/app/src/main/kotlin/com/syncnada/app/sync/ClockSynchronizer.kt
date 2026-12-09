package com.syncnada.app.sync

import kotlin.math.abs
import kotlin.math.max

data class SyncSample(
    val t1ClientNanos: Long,
    val t2HostNanos: Long,
    val t3HostNanos: Long,
    val t4ClientNanos: Long
) {
    val rttNanos: Long get() = (t4ClientNanos - t1ClientNanos) - (t3HostNanos - t2HostNanos)
    val offsetNanos: Long get() = ((t2HostNanos - t1ClientNanos) + (t3HostNanos - t4ClientNanos)) / 2L
}

data class ClockSyncEstimate(
    val offsetNanos: Long,
    val uncertaintyNanos: Long,
    val bestRttNanos: Long,
    val medianRttNanos: Long,
    val sampleCount: Int,
    val locked: Boolean,
    val lastSyncLocalNanos: Long
) {
    val offsetMs: Double get() = offsetNanos / 1_000_000.0
    val uncertaintyMs: Double get() = uncertaintyNanos / 1_000_000.0
    val bestRttMs: Double get() = bestRttNanos / 1_000_000.0
    val medianRttMs: Double get() = medianRttNanos / 1_000_000.0
}

/**
 * NTP-style clock synchronizer collecting batches of >= 8 samples, selecting low-RTT
 * non-outlier samples, estimating offset and uncertainty, and smoothing periodic updates.
 */
class ClockSynchronizer(
    private val minBatchSize: Int = 8,
    val resyncIntervalMs: Long = 10_000L
) {
    private val pendingBatch = mutableListOf<SyncSample>()

    @Volatile
    var currentEstimate: ClockSyncEstimate = ClockSyncEstimate(
        offsetNanos = 0L,
        uncertaintyNanos = 50_000_000L,
        bestRttNanos = 0L,
        medianRttNanos = 0L,
        sampleCount = 0,
        locked = false,
        lastSyncLocalNanos = 0L
    )
        private set

    @Synchronized
    fun reset() {
        pendingBatch.clear()
        currentEstimate = ClockSyncEstimate(
            offsetNanos = 0L,
            uncertaintyNanos = 50_000_000L,
            bestRttNanos = 0L,
            medianRttNanos = 0L,
            sampleCount = 0,
            locked = false,
            lastSyncLocalNanos = 0L
        )
    }

    @Synchronized
    fun addSample(sample: SyncSample, parentUncertaintyNanos: Long = 0L): ClockSyncEstimate? {
        if (sample.rttNanos < 0L || sample.rttNanos > 2_000_000_000L) {
            return null
        }
        pendingBatch.add(sample)
        if (pendingBatch.size < minBatchSize) {
            return null
        }
        val computed = computeBatchEstimate(pendingBatch.toList(), parentUncertaintyNanos, sample.t4ClientNanos)
        pendingBatch.clear()
        currentEstimate = computed
        return computed
    }

    @Synchronized
    fun computeBatchEstimate(
        samples: List<SyncSample>,
        parentUncertaintyNanos: Long = 0L,
        nowLocalNanos: Long = samples.lastOrNull()?.t4ClientNanos ?: 0L
    ): ClockSyncEstimate {
        val valid = samples.filter { it.rttNanos >= 0L && it.rttNanos <= 2_000_000_000L }
            .sortedBy { it.rttNanos }
        if (valid.isEmpty()) return currentEstimate

        val keepCount = max(3, (valid.size * 0.4).toInt().coerceAtLeast(1)).coerceAtMost(valid.size)
        val lowRttSamples = valid.take(keepCount)

        val sortedOffsets = lowRttSamples.map { it.offsetNanos }.sorted()
        val medianOffset = if (sortedOffsets.size % 2 == 1) {
            sortedOffsets[sortedOffsets.size / 2]
        } else {
            val mid = sortedOffsets.size / 2
            (sortedOffsets[mid - 1] / 2L) + (sortedOffsets[mid] / 2L)
        }

        val smoothedOffset = if (!currentEstimate.locked) {
            medianOffset
        } else {
            val delta = medianOffset - currentEstimate.offsetNanos
            // If step is massive (> 150 ms), snap immediately; otherwise smooth with alpha=0.35
            if (abs(delta) > 150_000_000L) {
                medianOffset
            } else {
                currentEstimate.offsetNanos + (delta * 0.35).toLong()
            }
        }

        val bestRtt = valid.first().rttNanos
        val allRtts = valid.map { it.rttNanos }
        val medianRtt = allRtts[allRtts.size / 2]
        val offsetSpread = (sortedOffsets.last() - sortedOffsets.first()) / 2L
        val uncertainty = (bestRtt / 2L) + offsetSpread + parentUncertaintyNanos

        return ClockSyncEstimate(
            offsetNanos = smoothedOffset,
            uncertaintyNanos = uncertainty,
            bestRttNanos = bestRtt,
            medianRttNanos = medianRtt,
            sampleCount = valid.size,
            locked = true,
            lastSyncLocalNanos = nowLocalNanos
        )
    }

    fun hostTimeFromLocal(localNanos: Long): Long = localNanos + currentEstimate.offsetNanos

    fun localTimeFromHost(hostNanos: Long): Long = hostNanos - currentEstimate.offsetNanos
}
