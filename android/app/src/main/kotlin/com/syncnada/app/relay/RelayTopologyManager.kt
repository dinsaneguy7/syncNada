package com.syncnada.app.relay

import com.syncnada.app.protocol.ParticipantInfo

data class RelayNodeInfo(
    val deviceId: String,
    val deviceName: String,
    val parentDeviceId: String?,
    val depth: Int,
    val maxChildren: Int,
    val childrenIds: List<String>,
    val relayEndpointUrl: String?,
    val accumulatedUncertaintyMs: Double
)

/**
 * Manages the tree-based relay hierarchy (max 6 children per relay, max 3 relay levels by default)
 * and computes parent assignment, hop uncertainty accumulation, and parent failover.
 */
class RelayTopologyManager(
    val maxChildrenPerRelay: Int = 6,
    val maxRelayDepth: Int = 3
) {
    private val nodes = linkedMapOf<String, RelayNodeInfo>()

    @Synchronized
    fun clear() {
        nodes.clear()
    }

    @Synchronized
    fun registerRoot(rootDeviceId: String, rootName: String, rootEndpointUrl: String) {
        nodes[rootDeviceId] = RelayNodeInfo(
            deviceId = rootDeviceId,
            deviceName = rootName,
            parentDeviceId = null,
            depth = 0,
            maxChildren = maxChildrenPerRelay,
            childrenIds = emptyList(),
            relayEndpointUrl = rootEndpointUrl,
            accumulatedUncertaintyMs = 0.0
        )
    }

    @Synchronized
    fun attachDevice(
        deviceId: String,
        deviceName: String,
        preferredParentId: String?,
        relayCapable: Boolean,
        endpointUrl: String?,
        linkUncertaintyMs: Double
    ): RelayNodeInfo? {
        val parent = selectParent(preferredParentId) ?: return null
        val newDepth = parent.depth + 1
        if (newDepth > maxRelayDepth) return null

        val updatedParent = parent.copy(
            childrenIds = (parent.childrenIds + deviceId).distinct()
        )
        nodes[parent.deviceId] = updatedParent

        val node = RelayNodeInfo(
            deviceId = deviceId,
            deviceName = deviceName,
            parentDeviceId = parent.deviceId,
            depth = newDepth,
            maxChildren = if (relayCapable && newDepth < maxRelayDepth) maxChildrenPerRelay else 0,
            childrenIds = emptyList(),
            relayEndpointUrl = endpointUrl,
            accumulatedUncertaintyMs = parent.accumulatedUncertaintyMs + linkUncertaintyMs
        )
        nodes[deviceId] = node
        return node
    }

    @Synchronized
    fun selectParent(preferredParentId: String?): RelayNodeInfo? {
        if (preferredParentId != null) {
            val preferred = nodes[preferredParentId]
            if (preferred != null &&
                preferred.depth < maxRelayDepth &&
                preferred.childrenIds.size < preferred.maxChildren
            ) {
                return preferred
            }
        }
        // Breadth-first preference: lowest depth with spare child capacity.
        return nodes.values
            .filter { it.depth < maxRelayDepth && it.childrenIds.size < it.maxChildren }
            .minWithOrNull(compareBy<RelayNodeInfo> { it.depth }.thenBy { it.childrenIds.size }.thenBy { it.deviceId })
    }

    /**
     * When a relay node disconnects, detaches the subtree cleanly and returns orphaned direct children
     * along with candidate fallback parent endpoints so they can reconnect without stopping playback.
     */
    @Synchronized
    fun handleRelayDisconnect(disconnectedRelayId: String): List<Pair<String, RelayNodeInfo?>> {
        val disconnected = nodes.remove(disconnectedRelayId) ?: return emptyList()
        disconnected.parentDeviceId?.let { pId ->
            nodes[pId]?.let { parent ->
                nodes[pId] = parent.copy(childrenIds = parent.childrenIds.filterNot { it == disconnectedRelayId })
            }
        }
        val orphans = disconnected.childrenIds
        val reassignments = mutableListOf<Pair<String, RelayNodeInfo?>>()
        for (childId in orphans) {
            val childNode = nodes[childId]
            val fallbackParent = selectParent(null)
            if (childNode != null && fallbackParent != null && fallbackParent.depth + 1 <= maxRelayDepth) {
                nodes[fallbackParent.deviceId] = fallbackParent.copy(
                    childrenIds = (fallbackParent.childrenIds + childId).distinct()
                )
                nodes[childId] = childNode.copy(
                    parentDeviceId = fallbackParent.deviceId,
                    depth = fallbackParent.depth + 1
                )
                reassignments.add(childId to fallbackParent)
            } else {
                reassignments.add(childId to fallbackParent)
            }
        }
        return reassignments
    }

    @Synchronized
    fun snapshot(): List<RelayNodeInfo> = nodes.values.toList()

    @Synchronized
    fun updateUncertainty(deviceId: String, linkUncertaintyMs: Double) {
        val node = nodes[deviceId] ?: return
        val parentUncertainty = node.parentDeviceId?.let { nodes[it]?.accumulatedUncertaintyMs } ?: 0.0
        nodes[deviceId] = node.copy(accumulatedUncertaintyMs = parentUncertainty + linkUncertaintyMs)
    }

    fun applyToParticipants(participants: List<ParticipantInfo>): List<ParticipantInfo> =
        participants.map { p ->
            val node = nodes[p.deviceId]
            if (node != null) {
                p.copy(
                    relayDepth = node.depth,
                    parentDeviceId = node.parentDeviceId,
                    childCount = node.childrenIds.size,
                    uncertaintyMs = node.accumulatedUncertaintyMs
                )
            } else {
                p
            }
        }
}
