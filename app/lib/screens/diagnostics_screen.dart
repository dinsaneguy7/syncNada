import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../models/player_models.dart';
import '../theme/syncplay_theme.dart';

class DiagnosticsScreen extends StatelessWidget {
  final SyncPlayState state;

  const DiagnosticsScreen({super.key, required this.state});

  @override
  Widget build(BuildContext context) {
    final myDepth = state.peers
        .where((p) => p.deviceId == state.deviceId)
        .map((p) => p.treeDepth)
        .fold<int>(0, (_, d) => d);

    final reportText = [
      'Device: ${state.deviceName} (${state.deviceId})',
      'Role: ${state.myRole.name} | InSession: ${state.inSession}',
      'Transport: ${state.transportLabel} (${state.localIp ?? "None"})',
      'Clock Offset: ${state.clockOffsetMs.toStringAsFixed(2)} ms (locked=${state.clockLocked})',
      'Best RTT: ${state.bestRttMs.toStringAsFixed(2)} ms',
      'Uncertainty: ±${state.uncertaintyMs.toStringAsFixed(2)} ms',
      'Measured Drift: ${state.driftMs.toStringAsFixed(2)} ms',
      'Buffer Health: ${state.bufferHealthPercent}% | Hard Seeks: ${state.hardSeeksCount}',
      'Tree Depth: $myDepth | STA/AP Relay: ${state.staApSupported} | Nearby: ${state.nearbyAvailable}',
      'Output Device: ${state.outputDevice} (${state.earphoneDelayMs} ms)',
      '--- Logs ---',
      ...state.logs,
    ].join('\n');

    return Scaffold(
      appBar: AppBar(
        title: const Text('Diagnostics'),
        actions: [
          IconButton(
            tooltip: 'Export logs',
            onPressed: () async {
              await Clipboard.setData(ClipboardData(text: reportText));
              if (context.mounted) {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('Diagnostics log copied to clipboard')),
                );
              }
            },
            icon: const Icon(Icons.copy),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                children: [
                  _row('Clock offset', '${state.clockOffsetMs.toStringAsFixed(2)} ms'),
                  _row('RTT (best)', '${state.bestRttMs.toStringAsFixed(2)} ms'),
                  _row('Playback drift', '${state.driftMs.toStringAsFixed(2)} ms'),
                  _row('Buffer health', '${state.bufferHealthPercent}%'),
                  _row('Tree depth', '$myDepth'),
                  _row('Output device', '${state.outputDevice} (${state.earphoneDelayMs} ms)'),
                  _row('Transport', '${state.transportLabel} (${state.localIp ?? "none"})'),
                  _row('Relay capable (STA/AP)', '${state.staApSupported}'),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Event Log', style: TextStyle(fontWeight: FontWeight.bold)),
                  const Divider(),
                  if (state.logs.isEmpty)
                    const Text('No events logged yet.', style: TextStyle(color: SyncPlayColors.muted))
                  else
                    ...state.logs.map(
                      (l) => Padding(
                        padding: const EdgeInsets.symmetric(vertical: 2),
                        child: Text('• $l', style: const TextStyle(fontSize: 12)),
                      ),
                    ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _row(String k, String v) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 5),
        child: Row(
          children: [
            Expanded(child: Text(k, style: const TextStyle(color: SyncPlayColors.muted))),
            Expanded(child: Text(v, textAlign: TextAlign.end)),
          ],
        ),
      );
}
