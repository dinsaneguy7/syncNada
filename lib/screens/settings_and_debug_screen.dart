import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class SettingsAndDebugScreen extends StatefulWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const SettingsAndDebugScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  State<SettingsAndDebugScreen> createState() => _SettingsAndDebugScreenState();
}

class _SettingsAndDebugScreenState extends State<SettingsAndDebugScreen> {
  late final TextEditingController _nameCtrl;
  bool _showAdvancedDebug = false;
  bool _batteryExempt = false;

  @override
  void initState() {
    super.initState();
    _nameCtrl = TextEditingController(text: widget.state.deviceName);
    widget.bridge.isIgnoringBatteryOptimizations().then((val) {
      if (mounted) setState(() => _batteryExempt = val);
    });
  }

  @override
  void dispose() {
    _nameCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final s = widget.state;

    return Scaffold(
      appBar: AppBar(title: const Text('Settings & Diagnostics')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          TextField(
            controller: _nameCtrl,
            decoration: InputDecoration(
              labelText: 'Device Display Name',
              border: const OutlineInputBorder(),
              suffixIcon: IconButton(
                tooltip: 'Save device name',
                icon: const Icon(Icons.check),
                onPressed: () {
                  widget.bridge.setDeviceName(_nameCtrl.text);
                  ScaffoldMessenger.of(context).showSnackBar(
                    const SnackBar(content: Text('Device name updated')),
                  );
                },
              ),
            ),
          ),
          const SizedBox(height: 16),
          Card(
            child: ListTile(
              leading: Icon(_batteryExempt ? Icons.battery_saver : Icons.battery_alert),
              title: const Text('Background Playback Battery Optimization'),
              subtitle: Text(
                _batteryExempt
                    ? 'Unrestricted — recommended for reliable background sync'
                    : 'Battery optimization active — may pause sync when screen is locked',
              ),
              trailing: FilledButton.tonal(
                onPressed: () => widget.bridge.openBatteryOptimizationSettings(),
                style: FilledButton.styleFrom(minimumSize: const Size(84, 48)),
                child: const Text('Configure'),
              ),
            ),
          ),
          if (s.session != null && !s.isCoordinator) ...[
            const SizedBox(height: 12),
            Card(
              child: ListTile(
                leading: const Icon(Icons.hub),
                title: const Text('Relay Node Mode'),
                subtitle: Text(s.network.capabilitySummary),
                trailing: FilledButton.tonal(
                  onPressed: s.isRelayActive
                      ? null
                      : () async {
                          final ok = await widget.bridge.enableRelayMode();
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(
                                content: Text(
                                  ok
                                      ? 'Relay node started for child devices'
                                      : 'Relay unavailable on this device/session',
                                ),
                              ),
                            );
                          }
                        },
                  style: FilledButton.styleFrom(minimumSize: const Size(84, 48)),
                  child: Text(s.isRelayActive ? 'Active' : 'Enable'),
                ),
              ),
            ),
          ],
          const SizedBox(height: 16),
          SwitchListTile(
            title: const Text('Show Network & Sync Debug Telemetry'),
            subtitle: const Text('Hidden by default for everyday listeners'),
            value: _showAdvancedDebug,
            onChanged: (v) => setState(() => _showAdvancedDebug = v),
          ),
          if (_showAdvancedDebug) ...[
            const SizedBox(height: 12),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Synchronization & Network Telemetry',
                        style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold)),
                    const Divider(),
                    _kv('Connection Status', s.connectionStatus),
                    _kv('Device ID', s.deviceId),
                    _kv('Local IP / Transport', '${s.network.localIpAddress ?? "None"} (${s.network.activeTransport})'),
                    _kv('Clock Offset', '${s.clock.offsetMs.toStringAsFixed(2)} ms'),
                    _kv('Best / Median RTT', '${s.clock.bestRttMs.toStringAsFixed(2)} / ${s.clock.medianRttMs.toStringAsFixed(2)} ms'),
                    _kv('Sync Uncertainty', '±${s.clock.uncertaintyMs.toStringAsFixed(2)} ms'),
                    _kv('Measured Drift', '${s.telemetry.driftMs.toStringAsFixed(2)} ms (speed ${s.telemetry.playbackSpeed.toStringAsFixed(3)}x)'),
                    _kv('Hard Seeks', '${s.telemetry.hardSeeksCount}'),
                    _kv('Buffer Health', '${s.telemetry.bufferHealthPercent}%'),
                    _kv('Audio Output Route', '${s.calibration.displayName} (${s.calibration.calibrationMs} ms)'),
                    _kv('STA/AP Concurrency', '${s.network.staApConcurrencySupported}'),
                    _kv('Wi-Fi Direct Feature', '${s.network.wifiDirectSupported}'),
                    _kv('Relay Active', '${s.isRelayActive}'),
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
                    Text('Recent Engine Events',
                        style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold)),
                    const Divider(),
                    if (s.eventLog.isEmpty)
                      const Text('No events recorded yet.')
                    else
                      ...s.eventLog.take(15).map((e) => Padding(
                            padding: const EdgeInsets.symmetric(vertical: 2),
                            child: Text('• $e', style: Theme.of(context).textTheme.bodySmall),
                          )),
                  ],
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _kv(String k, String v) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(flex: 2, child: Text(k, style: const TextStyle(fontWeight: FontWeight.w600))),
            Expanded(flex: 3, child: Text(v)),
          ],
        ),
      );
}
