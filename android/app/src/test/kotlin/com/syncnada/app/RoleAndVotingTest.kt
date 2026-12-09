package com.syncnada.app

import com.syncnada.app.protocol.ParticipantInfo
import com.syncnada.app.protocol.Role
import com.syncnada.app.protocol.SessionMode
import com.syncnada.app.protocol.SessionPolicy
import com.syncnada.app.session.HostVotingManager
import com.syncnada.app.session.RoleManager
import com.syncnada.app.session.VoteOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleAndVotingTest {

    private fun participants() = listOf(
        ParticipantInfo("owner", "Owner", Role.OWNER, connected = true),
        ParticipantInfo("host", "Host", Role.PRIMARY_HOST, connected = true),
        ParticipantInfo("co", "CoHost", Role.CO_HOST, connected = true),
        ParticipantInfo("dj", "DJ", Role.DJ, connected = true),
        ParticipantInfo("alex", "Alex", Role.LISTENER, connected = true),
        ParticipantInfo("sam", "Sam", Role.LISTENER, connected = true),
        ParticipantInfo("lee", "Lee", Role.LISTENER, connected = true),
        ParticipantInfo("pat", "Pat", Role.LISTENER, connected = true)
    )

    @Test
    fun protocolRolePermissionsEnforced() {
        val classroom = SessionPolicy.forMode(SessionMode.CLASSROOM)
        assertFalse(RoleManager.canControlPlayback(Role.LISTENER))
        assertFalse(RoleManager.canSuggestTrack(Role.LISTENER, classroom))
        assertTrue(RoleManager.canControlPlayback(Role.DJ))
        assertFalse(RoleManager.canReorderQueue(Role.DJ, classroom))
        assertFalse(RoleManager.canAssignRole(Role.DJ, Role.CO_HOST))
        assertTrue(RoleManager.canAssignRole(Role.OWNER, Role.CO_HOST))
    }

    @Test
    fun deterministicHostElectionPrefersOwnerOrCoHost() {
        val list = participants()
        val elected = RoleManager.electReplacementHost(list, "host")
        assertNotNull(elected)
        assertEquals("owner", elected!!.deviceId)
    }

    @Test
    fun majorityVotingAcceptRejectDuplicateTimeoutAndCooldown() {
        val voting = HostVotingManager(voteDurationMs = 30_000L, rejectionCooldownMs = 60_000L)
        val list = participants() // 8 connected -> 7 eligible voters when Alex requests
        val start = voting.requestHost("alex", "Alex", list, "host", nowMs = 1_000L)
        assertTrue(start is HostVotingManager.RequestResult.Started)

        // Second concurrent request gets queued
        val queued = voting.requestHost("sam", "Sam", list, "host", nowMs = 1_500L)
        assertTrue(queued is HostVotingManager.RequestResult.Queued)

        // Duplicate vote ignored
        val v1 = voting.castVote("owner", true, list, 2_000L)
        assertTrue(v1 is HostVotingManager.CastResult.Recorded)
        val dup = voting.castVote("owner", true, list, 2_100L)
        assertTrue(dup is HostVotingManager.CastResult.Ignored)

        // Need 4 of 7 accepts (>50%)
        assertTrue(voting.castVote("host", true, list, 2_200L) is HostVotingManager.CastResult.Recorded)
        assertTrue(voting.castVote("co", true, list, 2_300L) is HostVotingManager.CastResult.Recorded)
        val pass = voting.castVote("dj", true, list, 2_400L)
        assertTrue(pass is HostVotingManager.CastResult.Completed)
        val completed = pass as HostVotingManager.CastResult.Completed
        assertTrue(completed.outcome is VoteOutcome.Approved)
        // Queued request by Sam automatically starts next!
        assertNotNull(completed.nextVote)
        assertEquals("sam", completed.nextVote!!.requesterDeviceId)

        // Timeout Sam's vote after 30s
        val timedOut = voting.checkTimeout(list, nowMs = 35_000L)
        assertNotNull(timedOut)
        assertTrue(timedOut!!.first is VoteOutcome.Rejected)

        // Sam is in 60s cooldown
        val denied = voting.requestHost("sam", "Sam", list, "alex", nowMs = 40_000L)
        assertTrue(denied is HostVotingManager.RequestResult.Denied)
    }

    @Test
    fun twoDeviceRuleDecidesDirectly() {
        val voting = HostVotingManager()
        val two = listOf(
            ParticipantInfo("host", "Host", Role.PRIMARY_HOST, connected = true),
            ParticipantInfo("guest", "Guest", Role.LISTENER, connected = true)
        )
        assertTrue(voting.requestHost("guest", "Guest", two, "host", 1_000L) is HostVotingManager.RequestResult.Started)
        val res = voting.castVote("host", false, two, 2_000L)
        assertTrue(res is HostVotingManager.CastResult.Completed)
        assertTrue((res as HostVotingManager.CastResult.Completed).outcome is VoteOutcome.Rejected)
    }
}
