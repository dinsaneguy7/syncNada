class RelayNode {
  final String deviceId;
  final String? parentId;
  final int depth;
  final bool relayCapable;
  final int maxChildren;
  final List<String> childrenIds;
  final String? hotspotSsid;
  final String? hotspotPassphrase;
  final double linkErrorMs;
  final double accumulatedErrorMs;

  const RelayNode({
    required this.deviceId,
    this.parentId,
    required this.depth,
    required this.relayCapable,
    required this.maxChildren,
    this.childrenIds = const [],
    this.hotspotSsid,
    this.hotspotPassphrase,
    this.linkErrorMs = 0.0,
    this.accumulatedErrorMs = 0.0,
  });

  RelayNode copyWith({
    String? parentId,
    int? depth,
    List<String>? childrenIds,
    double? linkErrorMs,
    double? accumulatedErrorMs,
  }) =>
      RelayNode(
        deviceId: deviceId,
        parentId: parentId ?? this.parentId,
        depth: depth ?? this.depth,
        relayCapable: relayCapable,
        maxChildren: maxChildren,
        childrenIds: childrenIds ?? this.childrenIds,
        hotspotSsid: hotspotSsid,
        hotspotPassphrase: hotspotPassphrase,
        linkErrorMs: linkErrorMs ?? this.linkErrorMs,
        accumulatedErrorMs: accumulatedErrorMs ?? this.accumulatedErrorMs,
      );
}

/// Layered hotspot relay tree (max depth 3, max 6 children per relay node).
class RelayTree {
  final int maxChildrenPerNode;
  final int maxDepth;
  final Map<String, RelayNode> _nodes = {};

  RelayTree({
    this.maxChildrenPerNode = 6,
    this.maxDepth = 3,
  });

  List<RelayNode> get nodes => _nodes.values.toList(growable: false);

  RelayNode? nodeFor(String deviceId) => _nodes[deviceId];

  void clear() => _nodes.clear();

  void registerRoot(String hostId) {
    _nodes.clear();
    _nodes[hostId] = RelayNode(
      deviceId: hostId,
      parentId: null,
      depth: 0,
      relayCapable: true,
      maxChildren: maxChildrenPerNode,
    );
  }

  RelayNode? attachNode({
    required String deviceId,
    required bool relayCapable,
    String? preferredParentId,
    String? hotspotSsid,
    String? hotspotPassphrase,
    double linkErrorMs = 2.5,
  }) {
    final parent = _selectParent(preferredParentId);
    if (parent == null) return null;
    final depth = parent.depth + 1;
    if (depth > maxDepth) return null;

    _nodes[parent.deviceId] = parent.copyWith(
      childrenIds: [...parent.childrenIds, deviceId],
    );

    final node = RelayNode(
      deviceId: deviceId,
      parentId: parent.deviceId,
      depth: depth,
      relayCapable: relayCapable,
      maxChildren: (relayCapable && depth < maxDepth) ? maxChildrenPerNode : 0,
      hotspotSsid: hotspotSsid,
      hotspotPassphrase: hotspotPassphrase,
      linkErrorMs: linkErrorMs,
      accumulatedErrorMs: parent.accumulatedErrorMs + linkErrorMs,
    );
    _nodes[deviceId] = node;
    return node;
  }

  RelayNode? _selectParent(String? preferredParentId) {
    if (preferredParentId != null) {
      final preferred = _nodes[preferredParentId];
      if (preferred != null &&
          preferred.depth < maxDepth &&
          preferred.childrenIds.length < preferred.maxChildren) {
        return preferred;
      }
    }
    final candidates = _nodes.values
        .where(
          (n) => n.depth < maxDepth && n.childrenIds.length < n.maxChildren,
        )
        .toList()
      ..sort((a, b) {
        final byDepth = a.depth.compareTo(b.depth);
        if (byDepth != 0) return byDepth;
        final byChildren = a.childrenIds.length.compareTo(b.childrenIds.length);
        if (byChildren != 0) return byChildren;
        return a.deviceId.compareTo(b.deviceId);
      });
    return candidates.isEmpty ? null : candidates.first;
  }

  /// Removes [disconnectedId] and re-attaches its orphaned children to valid parents.
  Map<String, RelayNode?> detachAndReassign(String disconnectedId) {
    final removed = _nodes.remove(disconnectedId);
    if (removed == null) return const {};

    if (removed.parentId != null) {
      final parent = _nodes[removed.parentId];
      if (parent != null) {
        _nodes[parent.deviceId] = parent.copyWith(
          childrenIds:
              parent.childrenIds.where((id) => id != disconnectedId).toList(),
        );
      }
    }

    final result = <String, RelayNode?>{};
    final queue = List<String>.from(removed.childrenIds);
    while (queue.isNotEmpty) {
      final orphanId = queue.removeAt(0);
      final orphan = _nodes[orphanId];
      if (orphan == null) continue;
      final newParent = _selectParent(null);
      if (newParent != null && newParent.depth + 1 <= maxDepth) {
        _nodes[newParent.deviceId] = newParent.copyWith(
          childrenIds: [...newParent.childrenIds, orphanId],
        );
        final updated = orphan.copyWith(
          parentId: newParent.deviceId,
          depth: newParent.depth + 1,
          accumulatedErrorMs: newParent.accumulatedErrorMs + orphan.linkErrorMs,
        );
        _nodes[orphanId] = updated;
        result[orphanId] = newParent;
        _updateSubtreeDepths(updated);
      } else {
        _nodes.remove(orphanId);
        result[orphanId] = null;
        queue.addAll(orphan.childrenIds);
      }
    }
    return result;
  }

  void _updateSubtreeDepths(RelayNode parent) {
    for (final childId in parent.childrenIds) {
      final child = _nodes[childId];
      if (child == null) continue;
      final updated = child.copyWith(
        depth: parent.depth + 1,
        accumulatedErrorMs: parent.accumulatedErrorMs + child.linkErrorMs,
      );
      _nodes[childId] = updated;
      _updateSubtreeDepths(updated);
    }
  }
}
