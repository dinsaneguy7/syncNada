import 'dart:convert';
import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class JoinSessionScreen extends StatefulWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const JoinSessionScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  State<JoinSessionScreen> createState() => _JoinSessionScreenState();
}

class _JoinSessionScreenState extends State<JoinSessionScreen> {
  final _ipController = TextEditingController();
  final _portController = TextEditingController(text: '8765');
  final _pinController = TextEditingController();

  String _consentMode = 'NONE';
  double _maxVolume = 0.8;

  @override
  void initState() {
    super.initState();
    widget.bridge.startDiscovery();
  }

  @override
  void dispose() {
    widget.bridge.stopDiscovery();
    _ipController.dispose();
    _portController.dispose();
    _pinController.dispose();
    super.dispose();
  }

  Future<void> _connect({
    required String hostIp,
    required int wsPort,
    required int httpPort,
    required String pin,
    String? token,
  }) async {
    await widget.bridge.requestPermissions();
    await widget.bridge.joinSession(
      hostIp: hostIp,
      wsPort: wsPort,
      httpPort: httpPort,
      pin: pin,
      token: token,
    );
    await widget.bridge.setVolumeConsent(
      mode: _consentMode,
      maxPermittedVolume: _maxVolume,
    );
    if (mounted) Navigator.of(context).pop();
  }

  Future<void> _scanQr() async {
    final raw = await widget.bridge.scanQrCode();
    if (raw == null || raw.isEmpty) return;
    try {
      final map = jsonDecode(raw) as Map<String, dynamic>;
      await _connect(
        hostIp: map['hostIp'] as String,
        wsPort: (map['wsPort'] as num).toInt(),
        httpPort: (map['httpPort'] as num).toInt(),
        pin: map['sessionPin'] as String? ?? '',
        token: map['sessionToken'] as String?,
      );
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Invalid SyncNada QR code')),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Join Session'),
        actions: [
          IconButton(
            tooltip: 'Refresh Nearby Sessions',
            icon: const Icon(Icons.refresh),
            onPressed: () => widget.bridge.startDiscovery(),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          FilledButton.icon(
            onPressed: _scanQr,
            icon: const Icon(Icons.qr_code_scanner),
            label: const Text('Scan Session QR Code'),
            style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(54)),
          ),
          const SizedBox(height: 20),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Allow the host to control my volume?',
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
                  ),
                  const SizedBox(height: 4),
                  const Text('Off by default. You can revoke or override locally anytime.'),
                  const SizedBox(height: 8),
                  RadioListTile<String>(
                    title: const Text("Don't allow"),
                    value: 'NONE',
                    groupValue: _consentMode,
                    onChanged: (v) => setState(() => _consentMode = v!),
                  ),
                  RadioListTile<String>(
                    title: const Text('Allow lower-only control'),
                    value: 'LOWER_ONLY',
                    groupValue: _consentMode,
                    onChanged: (v) => setState(() => _consentMode = v!),
                  ),
                  RadioListTile<String>(
                    title: const Text('Allow lower and raise control'),
                    value: 'LOWER_AND_RAISE',
                    groupValue: _consentMode,
                    onChanged: (v) => setState(() => _consentMode = v!),
                  ),
                  if (_consentMode == 'LOWER_AND_RAISE') ...[
                    Text('Maximum permitted volume: ${(_maxVolume * 100).round()}%'),
                    Slider(
                      value: _maxVolume,
                      min: 0.1,
                      max: 1.0,
                      divisions: 18,
                      onChanged: (v) => setState(() => _maxVolume = v),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 20),
          Text('Nearby Sessions (Local Network)', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 8),
          if (widget.state.discoveredSessions.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(16),
                child: Text('Searching for nearby SyncNada sessions on Wi-Fi / Hotspot...'),
              ),
            )
          else
            ...widget.state.discoveredSessions.map(
              (s) => Card(
                child: ListTile(
                  leading: const Icon(Icons.speaker_group),
                  title: Text(s.sessionName),
                  subtitle: Text('${s.hostDeviceName} • ${s.hostIp}:${s.wsPort} (${s.mode})'),
                  trailing: FilledButton.tonal(
                    onPressed: () {
                      _ipController.text = s.hostIp;
                      _portController.text = s.wsPort.toString();
                      if (_pinController.text.trim().isNotEmpty) {
                        _connect(
                          hostIp: s.hostIp,
                          wsPort: s.wsPort,
                          httpPort: s.httpPort,
                          pin: _pinController.text.trim(),
                        );
                      } else {
                        ScaffoldMessenger.of(context).showSnackBar(
                          const SnackBar(content: Text('Enter the 6-digit Session PIN below to join')),
                        );
                      }
                    },
                    style: FilledButton.styleFrom(minimumSize: const Size(72, 48)),
                    child: const Text('Select'),
                  ),
                ),
              ),
            ),
          const SizedBox(height: 20),
          Text('Join via PIN & IP Address', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 10),
          TextField(
            controller: _pinController,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(
              labelText: '6-digit Session PIN',
              border: OutlineInputBorder(),
            ),
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                flex: 3,
                child: TextField(
                  controller: _ipController,
                  decoration: const InputDecoration(
                    labelText: 'Host IP (e.g. 192.168.43.1)',
                    border: OutlineInputBorder(),
                  ),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: TextField(
                  controller: _portController,
                  keyboardType: TextInputType.number,
                  decoration: const InputDecoration(
                    labelText: 'Port',
                    border: OutlineInputBorder(),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          FilledButton(
            onPressed: () {
              final ip = _ipController.text.trim();
              final wsPort = int.tryParse(_portController.text.trim()) ?? 8765;
              final pin = _pinController.text.trim();
              if (ip.isEmpty || pin.isEmpty) {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('Please enter both Host IP and Session PIN')),
                );
                return;
              }
              _connect(hostIp: ip, wsPort: wsPort, httpPort: wsPort + 1, pin: pin);
            },
            style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
            child: const Text('Connect'),
          ),
        ],
      ),
    );
  }
}
