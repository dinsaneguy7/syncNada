import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class ParticipantsScreen extends StatelessWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const ParticipantsScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  Widget build(BuildContext context) {
    final session = state.session;
    if (session == null) {
      return Scaffold(
        appBar: AppBar(title: const Text('Participants')),
        body: const Center(child: Text('No active session')),
      );
    }

    final amOwnerOrHost = state.myRole == 'OWNER' || state.myRole == 'PRIMARY_HOST';

    return Scaffold(
      appBar: AppBar(title: Text('Participants (${session.participants.length})')),
      body: ListView.builder(
        padding: const EdgeInsets.all(16),
        itemCount: session.participants.length,
        itemBuilder: (context, idx) {
          final p = session.participants[idx];
          final isMe = p.deviceId == state.deviceId;
          final canRemoteVolume = state.canControlPlayback &&
              p.volumeConsentMode != 'NONE' &&
              p.connected;

          return Card(
            margin: const EdgeInsets.only(bottom: 12),
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(
                        p.connected ? Icons.smartphone : Icons.portable_wifi_off,
                        color: p.connected ? Colors.green : Colors.grey,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          '${p.deviceName}${isMe ? " (You)" : ""}',
                          style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
                        ),
                      ),
                      Chip(label: Text(p.role)),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Output: ${p.outputRoute} • Sync ±${p.uncertaintyMs.toStringAsFixed(1)} ms • '
                    'RTT ${p.rttMs.toStringAsFixed(1)} ms • Relay Depth ${p.relayDepth}',
                  ),
                  const SizedBox(height: 4),
                  Text(
                    'Volume permission: ${p.volumeConsentMode}'
                    '${p.volumeConsentMode == "LOWER_AND_RAISE" ? " (max ${(p.maxPermittedVolume * 100).round()}%)" : ""}',
                  ),
                  if (canRemoteVolume) ...[
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        const Text('Remote Vol:'),
                        Expanded(
                          child: Slider(
                            value: 0.5,
                            onChanged: (v) => bridge.sendRemoteVolume(p.deviceId, v),
                          ),
                        ),
                      ],
                    ),
                  ],
                  if (amOwnerOrHost && !isMe && p.role != 'OWNER') ...[
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: [
                        PopupMenuButton<String>(
                          onSelected: (role) => bridge.assignRole(p.deviceId, role),
                          itemBuilder: (_) => const [
                            PopupMenuItem(value: 'PRIMARY_HOST', child: Text('Grant Primary Host')),
                            PopupMenuItem(value: 'CO_HOST', child: Text('Make Co-Host')),
                            PopupMenuItem(value: 'DJ', child: Text('Make DJ')),
                            PopupMenuItem(value: 'LISTENER', child: Text('Make Listener')),
                          ],
                          child: const Chip(
                            avatar: Icon(Icons.manage_accounts, size: 18),
                            label: Text('Change Role'),
                          ),
                        ),
                        ActionChip(
                          avatar: const Icon(Icons.person_remove, size: 18),
                          label: const Text('Remove'),
                          onPressed: () => bridge.kickDevice(p.deviceId),
                        ),
                      ],
                    ),
                  ],
                ],
              ),
            ),
          );
        },
      ),
    );
  }
}
