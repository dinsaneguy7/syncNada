package com.syncnada.app.session

import com.syncnada.app.protocol.ParticipantInfo

data class ActiveHostVote(
    val requestId: String,
    val requesterDeviceId: String,
    val requesterName: String,
    val eligibleVoterIds: Set<String>,
    val votes: Map<String, Boolean>,
    val startedAtMs: Long,
    val expiresAtMs: Long,
    val twoDeviceDirectDecision: Boolean
) {
    val acceptCount: Int get() = votes.values.count { it }
    val rejectCount: Int get() = votes.values.count { !it }
    val totalEligible: Int get() = eligibleVoterIds.size
}

sealed class VoteOutcome {
    data class Approved(val requesterDeviceId: String, val requesterName: String, val reason: String) : VoteOutcome()
    data class Rejected(val requesterDeviceId: String, val requesterName: String, val reason: String) : VoteOutcome()
}

/**
 * Deterministic majority-vote state machine for "Request to become Host".
 * - Freezes eligible voter set when vote begins
 * - 1 vote per device, no duplicate votes
 * - >50% accept passes; impossible majority (majority reject) fails immediately
 * - 30s timeout, 60s rejection cooldown, 1 active vote + FIFO request queue
 * - 2-device sessions let the existing host decide directly
 */
class HostVotingManager(
    val voteDurationMs: Long = 30_000L,
    val rejectionCooldownMs: Long = 60_000L
) {
    var activeVote: ActiveHostVote? = null
        private set

    private val requestQueue = ArrayDeque<Pair<String, String>>() // deviceId to name
    private val cooldownUntilMs = mutableMapOf<String, Long>()
    private var requestCounter = 0L

    sealed class RequestResult {
        data class Started(val vote: ActiveHostVote) : RequestResult()
        data class Queued(val position: Int) : RequestResult()
        data class Denied(val reason: String) : RequestResult()
    }

    @Synchronized
    fun requestHost(
        requesterDeviceId: String,
        requesterName: String,
        connectedParticipants: List<ParticipantInfo>,
        currentPrimaryHostId: String,
        nowMs: Long
    ): RequestResult {
        if (requesterDeviceId == currentPrimaryHostId) {
            return RequestResult.Denied("Device is already Primary Host")
        }
        val cooldownExpiry = cooldownUntilMs[requesterDeviceId] ?: 0L
        if (nowMs < cooldownExpiry) {
            val remainingSec = ((cooldownExpiry - nowMs) / 1000L).coerceAtLeast(1L)
            return RequestResult.Denied("Cooldown active ($remainingSec s remaining)")
        }
        if (activeVote?.requesterDeviceId == requesterDeviceId ||
            requestQueue.any { it.first == requesterDeviceId }
        ) {
            return RequestResult.Denied("Host request already active or queued")
        }

        if (activeVote != null) {
            requestQueue.addLast(requesterDeviceId to requesterName)
            return RequestResult.Queued(requestQueue.size)
        }

        val vote = createVote(requesterDeviceId, requesterName, connectedParticipants, nowMs)
            ?: return RequestResult.Denied("No eligible voters available")
        activeVote = vote
        return RequestResult.Started(vote)
    }

    private fun createVote(
        requesterDeviceId: String,
        requesterName: String,
        connectedParticipants: List<ParticipantInfo>,
        nowMs: Long
    ): ActiveHostVote? {
        val eligible = connectedParticipants
            .filter { it.connected && it.deviceId != requesterDeviceId }
            .map { it.deviceId }
            .toSet()
        if (eligible.isEmpty()) return null

        requestCounter++
        return ActiveHostVote(
            requestId = "vote-$requestCounter-$nowMs",
            requesterDeviceId = requesterDeviceId,
            requesterName = requesterName,
            eligibleVoterIds = eligible,
            votes = emptyMap(),
            startedAtMs = nowMs,
            expiresAtMs = nowMs + voteDurationMs,
            twoDeviceDirectDecision = connectedParticipants.count { it.connected } <= 2
        )
    }

    sealed class CastResult {
        data class Recorded(val vote: ActiveHostVote) : CastResult()
        data class Completed(val outcome: VoteOutcome, val nextVote: ActiveHostVote?) : CastResult()
        data class Ignored(val reason: String) : CastResult()
    }

    @Synchronized
    fun castVote(
        voterDeviceId: String,
        accept: Boolean,
        connectedParticipants: List<ParticipantInfo>,
        nowMs: Long
    ): CastResult {
        val vote = activeVote ?: return CastResult.Ignored("No active host vote")
        if (nowMs >= vote.expiresAtMs) {
            val outcome = expireAndAdvance(vote, connectedParticipants, nowMs)
            return CastResult.Completed(outcome.first, outcome.second)
        }
        if (voterDeviceId !in vote.eligibleVoterIds) {
            return CastResult.Ignored("Device not in frozen eligible voter list")
        }
        if (vote.votes.containsKey(voterDeviceId)) {
            return CastResult.Ignored("Duplicate vote rejected")
        }

        val updatedVotes = vote.votes.toMutableMap().apply { put(voterDeviceId, accept) }
        val updatedVote = vote.copy(votes = updatedVotes)
        activeVote = updatedVote

        // Two-device rule: single existing host makes the decision directly.
        if (updatedVote.twoDeviceDirectDecision) {
            val outcome = if (accept) {
                VoteOutcome.Approved(
                    updatedVote.requesterDeviceId,
                    updatedVote.requesterName,
                    "Host approved request"
                )
            } else {
                cooldownUntilMs[updatedVote.requesterDeviceId] = nowMs + rejectionCooldownMs
                VoteOutcome.Rejected(
                    updatedVote.requesterDeviceId,
                    updatedVote.requesterName,
                    "Host rejected request"
                )
            }
            val next = popNextVote(connectedParticipants, nowMs)
            return CastResult.Completed(outcome, next)
        }

        val total = updatedVote.totalEligible
        val accepts = updatedVote.acceptCount
        val rejects = updatedVote.rejectCount

        // >50% required to accept
        if (accepts * 2 > total) {
            val outcome = VoteOutcome.Approved(
                updatedVote.requesterDeviceId,
                updatedVote.requesterName,
                "$accepts of $total participants accepted"
            )
            val next = popNextVote(connectedParticipants, nowMs)
            return CastResult.Completed(outcome, next)
        }

        // Majority reject or mathematically impossible to reach >50%
        val maxPossibleAccepts = total - rejects
        if (rejects * 2 > total || maxPossibleAccepts * 2 <= total) {
            cooldownUntilMs[updatedVote.requesterDeviceId] = nowMs + rejectionCooldownMs
            val outcome = VoteOutcome.Rejected(
                updatedVote.requesterDeviceId,
                updatedVote.requesterName,
                "Majority rejected ($accepts accepted, $rejects rejected of $total)"
            )
            val next = popNextVote(connectedParticipants, nowMs)
            return CastResult.Completed(outcome, next)
        }

        return CastResult.Recorded(updatedVote)
    }

    @Synchronized
    fun checkTimeout(connectedParticipants: List<ParticipantInfo>, nowMs: Long): Pair<VoteOutcome, ActiveHostVote?>? {
        val vote = activeVote ?: return null
        if (nowMs < vote.expiresAtMs) return null
        return expireAndAdvance(vote, connectedParticipants, nowMs)
    }

    private fun expireAndAdvance(
        vote: ActiveHostVote,
        connectedParticipants: List<ParticipantInfo>,
        nowMs: Long
    ): Pair<VoteOutcome, ActiveHostVote?> {
        cooldownUntilMs[vote.requesterDeviceId] = nowMs + rejectionCooldownMs
        val outcome = VoteOutcome.Rejected(
            vote.requesterDeviceId,
            vote.requesterName,
            "Voting timed out after ${voteDurationMs / 1000}s (${vote.acceptCount} of ${vote.totalEligible} accepted)"
        )
        val next = popNextVote(connectedParticipants, nowMs)
        return outcome to next
    }

    private fun popNextVote(connectedParticipants: List<ParticipantInfo>, nowMs: Long): ActiveHostVote? {
        activeVote = null
        while (requestQueue.isNotEmpty()) {
            val (nextId, nextName) = requestQueue.removeFirst()
            val candidate = createVote(nextId, nextName, connectedParticipants, nowMs)
            if (candidate != null) {
                activeVote = candidate
                return candidate
            }
        }
        return null
    }

    @Synchronized
    fun reset() {
        activeVote = null
        requestQueue.clear()
        cooldownUntilMs.clear()
    }
}
