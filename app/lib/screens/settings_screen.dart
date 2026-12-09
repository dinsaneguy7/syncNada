import 'package:flutter/material.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';

class SettingsScreen extends StatefulWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;
  final VoidCallback onOpenDiagnostics;

  const SettingsScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onOpenDiagnostics,
  });

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  bool _batteryIgnored = false;

  @override
  void initState() {
    super.initState();
    widget.bridge.isBatteryOptimizationIgnored().then((v) {
      if (mounted) setState(() => _batteryIgnored = v);
    });
  }

  @override
  Widget build(BuildContext context) {
    final s = widget.state;

    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(
                        s.isBluetooth ? Icons.bluetooth_audio : Icons.headphones,
                        color: SyncPlayColors.accent,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          s.outputDevice,
                          style: const TextStyle(fontWeight: FontWeight.bold),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Text(
                    'Earphone delay: ${s.earphoneDelayMs} ms (saved for this device)',
                    style: const TextStyle(color: SyncPlayColors.muted),
                  ),
                  Slider(
                    value: s.earphoneDelayMs.toDouble().clamp(0, 500),
                    min: 0,
                    max: 500,
                    divisions: 100,
                    activeColor: SyncPlayColors.accent,
                    onChanged: (v) {
                      final snapped = ((v / 5).round() * 5).clamp(0, 500);
                      widget.bridge.setEarphoneDelayMs(snapped);
                    },
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          Card(
            child: ListTile(
              minVerticalPadding: 14,
              leading: Icon(
                _batteryIgnored ? Icons.battery_saver : Icons.battery_alert,
                color: _batteryIgnored ? SyncPlayColors.success : SyncPlayColors.accent,
              ),
              title: const Text('Background Battery Optimization'),
              subtitle: Text(
                _batteryIgnored
                    ? 'Unrestricted — safe for screen-off sync'
                    : 'Disable optimization so playback continues with screen locked',
                style: const TextStyle(color: SyncPlayColors.muted),
              ),
              trailing: FilledButton.tonal(
                onPressed: () => widget.bridge.openBatteryOptimization(),
                style: FilledButton.styleFrom(minimumSize: const Size(84, 48)),
                child: const Text('Disable'),
              ),
            ),
          ),
          const SizedBox(height: 12),
          Card(
            child: ListTile(
              minVerticalPadding: 14,
              leading: const Icon(Icons.analytics_outlined, color: SyncPlayColors.accent),
              title: const Text('Diagnostics'),
              subtitle: const Text(
                'Live clock offset, RTT, drift, tree depth & log export',
                style: TextStyle(color: SyncPlayColors.muted),
              ),
              trailing: const Icon(Icons.chevron_right),
              onTap: widget.onOpenDiagnostics,
            ),
          ),
        ],
      ),
    );
  }
}
