import 'package:flutter/material.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';

class JoinListScreen extends StatefulWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;
  final VoidCallback onJoined;

  const JoinListScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onJoined,
  });

  @override
  State<JoinListScreen> createState() => _JoinListScreenState();
}

class _JoinListScreenState extends State<JoinListScreen> {
  @override
  void initState() {
    super.initState();
    widget.bridge.startDiscovery();
  }

  @override
  void dispose() {
    widget.bridge.stopDiscovery();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final sessions = widget.state.nearbySessions;

    return Scaffold(
      appBar: AppBar(
        title: const Text('Nearby Sessions'),
        actions: [
          IconButton(
            tooltip: 'Refresh nearby sessions',
            onPressed: () => widget.bridge.startDiscovery(),
            icon: const Icon(Icons.refresh),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          if (sessions.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(24),
                child: Column(
                  children: [
                    SizedBox(
                      width: 28,
                      height: 28,
                      child: CircularProgressIndicator(
                        strokeWidth: 2.5,
                        color: SyncPlayColors.accent,
                      ),
                    ),
                    SizedBox(height: 16),
                    Text(
                      'Searching nearby phones on Wi-Fi & Nearby...',
                      textAlign: TextAlign.center,
                    ),
                  ],
                ),
              ),
            )
          else
            ...sessions.map(
              (s) => Card(
                margin: const EdgeInsets.only(bottom: 12),
                child: ListTile(
                  minVerticalPadding: 14,
                  leading: Icon(
                    s.source == 'nearby' ? Icons.bluetooth_searching : Icons.wifi,
                    color: SyncPlayColors.accent,
                    size: 30,
                  ),
                  title: Text(
                    s.sessionName,
                    style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 17),
                  ),
                  subtitle: Text(
                    'Host: ${s.hostName}',
                    style: const TextStyle(color: SyncPlayColors.muted),
                  ),
                  trailing: FilledButton(
                    onPressed: () async {
                      await widget.bridge.joinSession(s);
                      if (mounted) widget.onJoined();
                    },
                    style: FilledButton.styleFrom(
                      backgroundColor: SyncPlayColors.accent,
                      foregroundColor: SyncPlayColors.accentText,
                      minimumSize: const Size(84, 48),
                    ),
                    child: const Text('Join'),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
