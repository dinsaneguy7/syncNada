package com.syncnada.app.session

import com.syncnada.app.protocol.ParticipantInfo
import com.syncnada.app.protocol.Role
import com.syncnada.app.protocol.SessionPolicy

/**
 * Protocol-level authorization checks enforced on the host/coordinator and receiver.
 * Never trusts UI state alone.
 */
object RoleManager {

    fun canControlPlayback(role: Role): Boolean = when (role) {
        Role.OWNER, Role.PRIMARY_HOST, Role.CO_HOST, Role.DJ -> true
        Role.LISTENER -> false
    }

    fun canManageQueue(role: Role): Boolean = when (role) {
        Role.OWNER, Role.PRIMARY_HOST, Role.CO_HOST, Role.DJ -> true
        Role.LISTENER -> false
    }

    fun canReorderQueue(role: Role, policy: SessionPolicy): Boolean = when (role) {
        Role.OWNER, Role.PRIMARY_HOST, Role.CO_HOST -> true
        Role.DJ -> policy.allowDjReorder
        Role.LISTENER -> false
    }

    fun canSuggestTrack(role: Role, policy: SessionPolicy): Boolean = when (role) {
        Role.OWNER, Role.PRIMARY_HOST, Role.CO_HOST, Role.DJ -> true
        Role.LISTENER -> policy.allowSuggestions
    }

    fun canAssignRole(actorRole: Role, targetNewRole: Role): Boolean = when (actorRole) {
        Role.OWNER -> true
        Role.PRIMARY_HOST -> targetNewRole in setOf(Role.CO_HOST, Role.DJ, Role.LISTENER)
        Role.CO_HOST, Role.DJ, Role.LISTENER -> false
    }

    fun canApproveRequests(role: Role): Boolean = when (role) {
        Role.OWNER, Role.PRIMARY_HOST, Role.CO_HOST -> true
        Role.DJ, Role.LISTENER -> false
    }

    fun canRemoveDevice(actorRole: Role, targetRole: Role): Boolean = when (actorRole) {
        Role.OWNER -> targetRole != Role.OWNER
        Role.PRIMARY_HOST -> targetRole !in setOf(Role.OWNER, Role.PRIMARY_HOST)
        else -> false
    }

    fun canConfigurePolicy(role: Role): Boolean = role == Role.OWNER

    fun canDirectGrantHost(role: Role): Boolean =
        role == Role.OWNER || role == Role.PRIMARY_HOST

    /**
     * Deterministic election when Primary Host leaves/disconnects.
     * Prefers Owner -> Co-Host -> DJ -> Listener, then relay/server capability, then deviceId.
     */
    fun electReplacementHost(
        participants: List<ParticipantInfo>,
        departedHostDeviceId: String
    ): ParticipantInfo? {
        val candidates = participants.filter {
            it.connected && it.deviceId != departedHostDeviceId
        }
        if (candidates.isEmpty()) return null

        val rolePriority = mapOf(
            Role.OWNER to 0,
            Role.PRIMARY_HOST to 1,
            Role.CO_HOST to 2,
            Role.DJ to 3,
            Role.LISTENER to 4
        )

        return candidates.minWithOrNull(
            compareBy<ParticipantInfo> { rolePriority[it.role] ?: 99 }
                .thenByDescending { it.relayCapable }
                .thenBy { it.deviceId }
        )
    }
}
