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
    bool openJoin = false,
  }) async {
    await widget.bridge.requestPermissions();
    await widget.bridge.joinSession(
      hostIp: hostIp,
      wsPort: wsPort,
      httpPort: httpPort,
      pin: pin,
      token: token,
      openJoin: openJoin,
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

  Future<void> _promptPinAndJoin(DiscoveredSessionModel s) async {
    final pinCtrl = TextEditingController();
    final entered = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Join ${s.sessionName}'),
        content: TextField(
          controller: pinCtrl,
          keyboardType: TextInputType.number,
          autofocus: true,
          decoration: const InputDecoration(
            labelText: 'Enter 6-digit Session PIN',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            style: TextButton.styleFrom(minimumSize: const Size(72, 48)),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(pinCtrl.text.trim()),
            style: FilledButton.styleFrom(minimumSize: const Size(84, 48)),
            child: const Text('Join'),
          ),
        ],
      ),
    );
    if (entered != null && entered.isNotEmpty) {
      await _connect(
        hostIp: s.hostIp,
        wsPort: s.wsPort,
        httpPort: s.httpPort,
        pin: entered,
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Join Session'),
        actions: [
          IconButton(
            tooltip: 'Refresh Nearby Hosts & Peers',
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
            style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(56)),
          ),
          const SizedBox(height: 20),
          Text('Nearby Hosts & Peers', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 4),
          const Text('Tap any nearby Host or Peer to join and sync automatically in the background.'),
          const SizedBox(height: 8),
          if (widget.state.discoveredSessions.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(16),
                child: Row(
                  children: [
                    SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2)),
                    SizedBox(width: 14),
                    Expanded(
                      child: Text('Searching for nearby Hosts & Peers on Wi-Fi / Hotspot...'),
                    ),
                  ],
                ),
              ),
            )
          else
            ...widget.state.discoveredSessions.map(
              (s) => Card(
                child: ListTile(
                  leading: Icon(s.peerRole == 'HOST' ? Icons.podcasts : Icons.smartphone),
                  title: Row(
                    children: [
                      Expanded(
                        child: Text(s.sessionName, overflow: TextOverflow.ellipsis),
                      ),
                      const SizedBox(width: 6),
                      Chip(
                        label: Text(s.peerRole),
                        visualDensity: VisualDensity.compact,
                      ),
                    ],
                  ),
                  subtitle: Text('${s.hostDeviceName} • ${s.mode} • ${s.openJoin ? "1-tap join" : "PIN required"}'),
                  trailing: FilledButton.tonal(
                    onPressed: () {
                      if (s.openJoin) {
                        _connect(
                          hostIp: s.hostIp,
                          wsPort: s.wsPort,
                          httpPort: s.httpPort,
                          pin: '',
                          openJoin: true,
                        );
                      } else {
                        _promptPinAndJoin(s);
                      }
                    },
                    style: FilledButton.styleFrom(minimumSize: const Size(72, 48)),
                    child: const Text('Join'),
                  ),
                ),
              ),
            ),
          const SizedBox(height: 16),
          Card(
            child: ExpansionTile(
              title: const Text('Allow the host to control my volume?'),
              subtitle: Text(
                _consentMode == 'NONE'
                    ? "Off by default (Don't allow)"
                    : _consentMode == 'LOWER_ONLY'
                        ? 'Lower-only control enabled'
                        : 'Lower & raise up to ${(_maxVolume * 100).round()}%',
              ),
              children: [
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
                  Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 16),
                    child: Text('Maximum permitted volume: ${(_maxVolume * 100).round()}%'),
                  ),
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
          const SizedBox(height: 12),
          Card(
            child: ExpansionTile(
              title: const Text('Manual IP & PIN Fallback'),
              subtitle: const Text('Use if local discovery is blocked by router'),
              childrenPadding: const EdgeInsets.fromLTRB(16, 4, 16, 16),
              children: [
                TextField(
                  controller: _pinController,
                  keyboardType: TextInputType.number,
                  decoration: const InputDecoration(
                    labelText: '6-digit Session PIN (leave blank if open)',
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
                const SizedBox(height: 12),
                FilledButton(
                  onPressed: () {
                    final ip = _ipController.text.trim();
                    final wsPort = int.tryParse(_portController.text.trim()) ?? 8765;
                    final pin = _pinController.text.trim();
                    if (ip.isEmpty) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(content: Text('Please enter the Host IP')),
                      );
                      return;
                    }
                    _connect(
                      hostIp: ip,
                      wsPort: wsPort,
                      httpPort: wsPort + 1,
                      pin: pin,
                      openJoin: pin.isEmpty,
                    );
                  },
                  style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(50)),
                  child: const Text('Connect'),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
