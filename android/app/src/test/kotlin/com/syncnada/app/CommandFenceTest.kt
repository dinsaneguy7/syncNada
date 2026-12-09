package com.syncnada.app

import com.syncnada.app.protocol.CommandFence
import com.syncnada.app.protocol.PlaybackCommandEnvelope
import com.syncnada.app.protocol.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandFenceTest {

    private fun cmd(epoch: Long, seq: Long, track: String = "t1", sessionId: String = "s1") =
        PlaybackCommandEnvelope(
            sessionId = sessionId,
            sessionEpoch = epoch,
            sequenceNumber = seq,
            senderDeviceId = "host",
            commandType = "SELECT_TRACK",
            trackId = track,
            scheduledHostTimeNanos = 1_000_000_000L + seq * 1_000_000L,
            trackPositionMs = 0L,
            playbackState = PlaybackState.PLAYING
        )

    @Test
    fun rejectsStaleDuplicateOutOfOrderAndWrongSession() {
        val fence = CommandFence("s1")
        assertTrue(fence.validateAndAdvance(cmd(1, 1)) is CommandFence.ValidationResult.Accepted)
        assertTrue(fence.validateAndAdvance(cmd(1, 1)) is CommandFence.ValidationResult.Rejected)
        assertTrue(fence.validateAndAdvance(cmd(1, 0)) is CommandFence.ValidationResult.Rejected)
        assertTrue(fence.validateAndAdvance(cmd(1, 2, sessionId = "other")) is CommandFence.ValidationResult.Rejected)

        // Advance epoch to 2
        assertTrue(fence.validateAndAdvance(cmd(2, 1)) is CommandFence.ValidationResult.Accepted)
        // Stale epoch 1 rejected
        assertTrue(fence.validateAndAdvance(cmd(1, 99)) is CommandFence.ValidationResult.Rejected)
    }

    @Test
    fun rapidFiftySkipsConvergeCleanly() {
        val fence = CommandFence("s1")
        for (i in 1L..50L) {
            val res = fence.validateAndAdvance(cmd(1, i, track = "track-$i"))
            assertTrue(res is CommandFence.ValidationResult.Accepted)
        }
        assertEquals(50L, fence.lastSequenceNumber)
    }
}
