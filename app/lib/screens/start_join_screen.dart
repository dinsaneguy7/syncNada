import 'package:flutter/material.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';

class StartJoinScreen extends StatefulWidget {
  final SyncPlayBridge bridge;
  final VoidCallback onStarted;
  final VoidCallback onOpenJoinList;

  const StartJoinScreen({
    super.key,
    required this.bridge,
    required this.onStarted,
    required this.onOpenJoinList,
  });

  @override
  State<StartJoinScreen> createState() => _StartJoinScreenState();
}

class _StartJoinScreenState extends State<StartJoinScreen> {
  final _nameCtrl = TextEditingController(text: 'SyncPlay');
  bool _starting = false;

  @override
  void dispose() {
    _nameCtrl.dispose();
    super.dispose();
  }

  Future<void> _startHost() async {
    setState(() => _starting = true);
    try {
      await widget.bridge.requestPermissions();
      final label = _nameCtrl.text.trim().isEmpty ? 'SyncPlay' : _nameCtrl.text.trim();
      await widget.bridge.startHostSession(label);
      if (mounted) widget.onStarted();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Could not start: $e')),
        );
      }
    } finally {
      if (mounted) setState(() => _starting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Listen together')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            TextField(
              controller: _nameCtrl,
              decoration: InputDecoration(
                labelText: 'Session Name',
                filled: true,
                fillColor: SyncPlayColors.card,
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(14),
                ),
              ),
            ),
            const SizedBox(height: 24),
            FilledButton.icon(
              onPressed: _starting ? null : _startHost,
              style: FilledButton.styleFrom(
                backgroundColor: SyncPlayColors.accent,
                foregroundColor: SyncPlayColors.accentText,
                minimumSize: const Size.fromHeight(84),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(18),
                ),
                textStyle: const TextStyle(
                  fontSize: 20,
                  fontWeight: FontWeight.w700,
                ),
              ),
              icon: const Icon(Icons.podcasts, size: 32),
              label: Text(_starting ? 'Starting...' : 'Start (Host)'),
            ),
            const SizedBox(height: 18),
            OutlinedButton.icon(
              onPressed: () async {
                await widget.bridge.requestPermissions();
                if (mounted) widget.onOpenJoinList();
              },
              style: OutlinedButton.styleFrom(
                backgroundColor: SyncPlayColors.card,
                foregroundColor: SyncPlayColors.text,
                side: const BorderSide(color: SyncPlayColors.line, width: 1.5),
                minimumSize: const Size.fromHeight(84),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(18),
                ),
                textStyle: const TextStyle(
                  fontSize: 20,
                  fontWeight: FontWeight.w700,
                ),
              ),
              icon: const Icon(Icons.wifi_find, size: 32, color: SyncPlayColors.accent),
              label: const Text('Join'),
            ),
            const SizedBox(height: 18),
            const Text(
              'Connect all phones to the same Wi-Fi or the host phone hotspot. No PIN, QR, or internet needed.',
              textAlign: TextAlign.center,
              style: TextStyle(color: SyncPlayColors.muted),
            ),
          ],
        ),
      ),
    );
  }
}
