package com.syncnada.app.protocol

/**
 * Enforces deterministic command ordering, epoch validation, and replay/duplicate rejection.
 * Rejects stale, duplicate, or out-of-order commands on both coordinator and participant receivers.
 */
class CommandFence(private val expectedSessionId: String) {

    @Volatile
    var currentEpoch: Long = 1L
        private set

    @Volatile
    var lastSequenceNumber: Long = 0L
        private set

    private val seenKeys = LinkedHashSet<String>()
    private val maxSeenCache = 256

    sealed class ValidationResult {
        data object Accepted : ValidationResult()
        data class Rejected(val reason: String) : ValidationResult()
    }

    @Synchronized
    fun reset(epoch: Long, sequenceNumber: Long) {
        currentEpoch = epoch
        lastSequenceNumber = sequenceNumber
        seenKeys.clear()
    }

    @Synchronized
    fun validateAndAdvance(envelope: PlaybackCommandEnvelope): ValidationResult {
        if (envelope.sessionId != expectedSessionId) {
            return ValidationResult.Rejected("Mismatched sessionId: ${envelope.sessionId}")
        }
        if (envelope.sessionEpoch < currentEpoch) {
            return ValidationResult.Rejected(
                "Stale epoch ${envelope.sessionEpoch} < current $currentEpoch"
            )
        }
        val key = "${envelope.sessionEpoch}:${envelope.sequenceNumber}"
        if (seenKeys.contains(key)) {
            return ValidationResult.Rejected("Duplicate command $key")
        }
        if (envelope.sessionEpoch == currentEpoch && envelope.sequenceNumber <= lastSequenceNumber) {
            return ValidationResult.Rejected(
                "Out-of-order sequence ${envelope.sequenceNumber} <= $lastSequenceNumber"
            )
        }

        if (envelope.sessionEpoch > currentEpoch) {
            currentEpoch = envelope.sessionEpoch
        }
        lastSequenceNumber = envelope.sequenceNumber
        seenKeys.add(key)
        if (seenKeys.size > maxSeenCache) {
            val iterator = seenKeys.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        return ValidationResult.Accepted
    }
}
