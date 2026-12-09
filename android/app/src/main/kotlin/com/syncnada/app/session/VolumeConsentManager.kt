package com.syncnada.app.session

import com.syncnada.app.protocol.VolumeConsentMode

data class VolumeConsentGrant(
    val sessionId: String,
    val controllerDeviceId: String,
    val mode: VolumeConsentMode,
    val maxPermittedVolume: Float
)

sealed class RemoteVolumeDecision {
    data class Apply(val clampedVolume: Float, val controllerDeviceId: String) : RemoteVolumeDecision()
    data class Rejected(val reason: String) : RemoteVolumeDecision()
}

/**
 * Receiver-side authoritative enforcement of participant volume consent.
 * - Default is NONE (off)
 * - Scoped to exact (sessionId, controllerDeviceId)
 * - Never auto-transfers on host handoff
 * - Lower-only mode rejects increases
 * - Lower-and-raise clamps to participant's maxPermittedVolume
 */
class VolumeConsentManager {

    @Volatile
    var currentGrant: VolumeConsentGrant? = null
        private set

    @Volatile
    var remoteControlActiveIndicator: Boolean = false
        private set

    @Volatile
    var activeControllerDeviceId: String? = null
        private set

    @Synchronized
    fun setConsent(
        sessionId: String,
        controllerDeviceId: String,
        mode: VolumeConsentMode,
        maxPermittedVolume: Float
    ) {
        if (mode == VolumeConsentMode.NONE || controllerDeviceId.isBlank()) {
            revokeConsent()
            return
        }
        currentGrant = VolumeConsentGrant(
            sessionId = sessionId,
            controllerDeviceId = controllerDeviceId,
            mode = mode,
            maxPermittedVolume = maxPermittedVolume.coerceIn(0.0f, 1.0f)
        )
    }

    @Synchronized
    fun revokeConsent() {
        currentGrant = null
        remoteControlActiveIndicator = false
        activeControllerDeviceId = null
    }

    @Synchronized
    fun onHostChanged(newPrimaryHostId: String) {
        val grant = currentGrant ?: return
        if (grant.controllerDeviceId != newPrimaryHostId) {
            revokeConsent()
        }
    }

    @Synchronized
    fun onLocalVolumeOverride() {
        remoteControlActiveIndicator = false
    }

    @Synchronized
    fun evaluateRemoteVolumeCommand(
        sessionId: String,
        senderDeviceId: String,
        requestedVolume: Float,
        currentLocalAppVolume: Float
    ): RemoteVolumeDecision {
        val grant = currentGrant
            ?: return RemoteVolumeDecision.Rejected("No volume consent granted")
        if (grant.sessionId != sessionId) {
            return RemoteVolumeDecision.Rejected("Session mismatch")
        }
        if (grant.controllerDeviceId != senderDeviceId) {
            return RemoteVolumeDecision.Rejected(
                "Controller $senderDeviceId does not have active consent (granted to ${grant.controllerDeviceId})"
            )
        }

        val sanitizedRequest = requestedVolume.coerceIn(0.0f, 1.0f)
        return when (grant.mode) {
            VolumeConsentMode.NONE -> {
                RemoteVolumeDecision.Rejected("Volume consent is NONE")
            }
            VolumeConsentMode.LOWER_ONLY -> {
                if (sanitizedRequest > currentLocalAppVolume + 0.001f) {
                    RemoteVolumeDecision.Rejected("LOWER_ONLY mode forbids raising volume")
                } else {
                    remoteControlActiveIndicator = true
                    activeControllerDeviceId = senderDeviceId
                    RemoteVolumeDecision.Apply(sanitizedRequest, senderDeviceId)
                }
            }
            VolumeConsentMode.LOWER_AND_RAISE -> {
                val clamped = sanitizedRequest.coerceAtMost(grant.maxPermittedVolume)
                remoteControlActiveIndicator = true
                activeControllerDeviceId = senderDeviceId
                RemoteVolumeDecision.Apply(clamped, senderDeviceId)
            }
        }
    }
}
