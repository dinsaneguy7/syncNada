import 'package:flutter/material.dart';
import 'package:syncplay_core/syncplay_core.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';
import '../widgets/lockable_control.dart';

class PeopleScreen extends StatelessWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;
  final VoidCallback onEndedOrLeft;

  const PeopleScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onEndedOrLeft,
  });

  @override
  Widget build(BuildContext context) {
    final poolDecision = state.can(PermissionAction.togglePoolMode);
    final djDecision = state.can(PermissionAction.toggleDj);
    final endDecision = state.can(PermissionAction.endSession);

    return Scaffold(
      appBar: AppBar(title: Text('People (${state.peers.length})')),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          LockableControl(
            decision: poolDecision,
            child: Card(
              child: SwitchListTile(
                title: const Text('Pool mode'),
                subtitle: const Text(
                  'Allow everyone to add songs to the queue',
                  style: TextStyle(color: SyncPlayColors.muted),
                ),
                activeColor: SyncPlayColors.accent,
                value: state.poolMode,
                onChanged: poolDecision.allowed
                    ? (v) => bridge.setPoolMode(v)
                    : null,
              ),
            ),
          ),
          const SizedBox(height: 14),
          if (state.peers.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(16),
                child: Text('Not in a session. Tap "Listen together" on Music screen to start or join.'),
              ),
            )
          else
            ...state.peers.map((p) {
              final isMe = p.deviceId == state.deviceId;
              final isHostPeer = p.role == SessionRole.host;
              return Card(
                margin: const EdgeInsets.only(bottom: 10),
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Row(
                    children: [
                      Icon(
                        p.connected ? Icons.smartphone : Icons.portable_wifi_off,
                        color: p.connected ? SyncPlayColors.success : SyncPlayColors.muted,
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '${p.name}${isMe ? " (You)" : ""}',
                              style: const TextStyle(fontWeight: FontWeight.bold),
                            ),
                            Text(
                              '${p.role.name.toUpperCase()} • Depth ${p.treeDepth}',
                              style: const TextStyle(
                                color: SyncPlayColors.muted,
                                fontSize: 12,
                              ),
                            ),
                          ],
                        ),
                      ),
                      if (!isHostPeer) ...[
                        LockableControl(
                          decision: djDecision,
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Text('DJ', style: TextStyle(fontSize: 13)),
                              Checkbox(
                                value: p.role == SessionRole.dj,
                                activeColor: SyncPlayColors.accent,
                                onChanged: djDecision.allowed
                                    ? (v) => bridge.setPeerDj(p.deviceId, v == true)
                                    : null,
                              ),
                            ],
                          ),
                        ),
                        if (djDecision.allowed)
                          IconButton(
                            tooltip: 'Remove ${p.name}',
                            onPressed: () => bridge.removePeer(p.deviceId),
                            icon: const Icon(Icons.person_remove, color: SyncPlayColors.danger),
                          ),
                      ],
                    ],
                  ),
                ),
              );
            }),
          const SizedBox(height: 20),
          if (state.inSession)
            state.isHost
                ? LockableControl(
                    decision: endDecision,
                    child: FilledButton.icon(
                      onPressed: () async {
                        await bridge.leaveOrEndSession();
                        onEndedOrLeft();
                      },
                      style: FilledButton.styleFrom(
                        backgroundColor: SyncPlayColors.danger,
                        foregroundColor: SyncPlayColors.bg,
                        minimumSize: const Size.fromHeight(54),
                      ),
                      icon: const Icon(Icons.stop_circle),
                      label: const Text('End session'),
                    ),
                  )
                : OutlinedButton.icon(
                    onPressed: () async {
                      await bridge.leaveOrEndSession();
                      onEndedOrLeft();
                    },
                    style: OutlinedButton.styleFrom(
                      foregroundColor: SyncPlayColors.danger,
                      side: const BorderSide(color: SyncPlayColors.danger),
                      minimumSize: const Size.fromHeight(54),
                    ),
                    icon: const Icon(Icons.exit_to_app),
                    label: const Text('Leave session'),
                  ),
        ],
      ),
    );
  }
}
