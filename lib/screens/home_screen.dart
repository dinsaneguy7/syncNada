import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class HomeScreen extends StatelessWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;
  final VoidCallback onOpenCreate;
  final VoidCallback onOpenJoin;
  final VoidCallback onOpenSettings;
  final VoidCallback onOpenCalibration;

  const HomeScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onOpenCreate,
    required this.onOpenJoin,
    required this.onOpenSettings,
    required this.onOpenCalibration,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;

    return Scaffold(
      appBar: AppBar(
        title: const Text('SyncNada'),
        actions: [
          IconButton(
            tooltip: 'Audio Calibration',
            icon: const Icon(Icons.tune),
            onPressed: onOpenCalibration,
          ),
          IconButton(
            tooltip: 'Settings & Diagnostics',
            icon: const Icon(Icons.settings),
            onPressed: onOpenSettings,
          ),
        ],
      ),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.all(20),
          children: [
            Card(
              elevation: 0,
              color: cs.primaryContainer,
              child: Padding(
                padding: const EdgeInsets.all(20),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Icon(Icons.speaker_group, size: 32, color: cs.onPrimaryContainer),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Text(
                            'Offline Multi-Device Sound System',
                            style: Theme.of(context).textTheme.titleLarge?.copyWith(
                                  color: cs.onPrimaryContainer,
                                  fontWeight: FontWeight.bold,
                                ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Text(
                      'Play local music in lockstep across phones over Wi-Fi or Hotspot — zero internet or accounts required.',
                      style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                            color: cs.onPrimaryContainer,
                          ),
                    ),
                    const SizedBox(height: 12),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: [
                        Chip(
                          avatar: const Icon(Icons.wifi, size: 18),
                          label: Text(state.network.localIpAddress ?? state.network.activeTransport),
                        ),
                        Chip(
                          avatar: const Icon(Icons.headphones, size: 18),
                          label: Text('${state.calibration.routeCategory} (${state.calibration.calibrationMs} ms)'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
            if (state.network.wifiNoInternetWarning) ...[
              const SizedBox(height: 12),
              Card(
                color: cs.tertiaryContainer,
                child: Padding(
                  padding: const EdgeInsets.all(14),
                  child: Row(
                    children: [
                      Icon(Icons.info_outline, color: cs.onTertiaryContainer),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          'Connected to offline Wi-Fi/Hotspot without internet. SyncNada binds sockets directly to this local network.',
                          style: TextStyle(color: cs.onTertiaryContainer),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
            const SizedBox(height: 20),
            FilledButton.icon(
              onPressed: onOpenCreate,
              icon: const Icon(Icons.add_circle_outline),
              label: const Text('Start Session (Host)'),
              style: FilledButton.styleFrom(
                minimumSize: const Size.fromHeight(56),
                textStyle: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
              ),
            ),
            const SizedBox(height: 12),
            OutlinedButton.icon(
              onPressed: onOpenJoin,
              icon: const Icon(Icons.qr_code_scanner),
              label: const Text('Join Session'),
              style: OutlinedButton.styleFrom(
                minimumSize: const Size.fromHeight(56),
                textStyle: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
              ),
            ),
            const SizedBox(height: 28),
            Text(
              'Recent Sessions',
              style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            if (state.recentSessions.isEmpty)
              const Card(
                child: Padding(
                  padding: EdgeInsets.all(16),
                  child: Text('No recent sessions yet. Start or join a session to begin.'),
                ),
              )
            else
              ...state.recentSessions.map(
                (r) => Card(
                  child: ListTile(
                    minVerticalPadding: 12,
                    leading: const Icon(Icons.history),
                    title: Text(r.sessionName),
                    subtitle: Text('${r.hostIp}:${r.wsPort} • PIN ${r.pin}'),
                    trailing: FilledButton.tonal(
                      onPressed: () {
                        bridge.joinSession(
                          hostIp: r.hostIp,
                          wsPort: r.wsPort,
                          httpPort: r.httpPort,
                          pin: r.pin,
                        );
                      },
                      style: FilledButton.styleFrom(minimumSize: const Size(72, 48)),
                      child: const Text('Rejoin'),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
