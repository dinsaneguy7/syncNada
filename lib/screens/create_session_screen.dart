import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class CreateSessionScreen extends StatefulWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const CreateSessionScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  State<CreateSessionScreen> createState() => _CreateSessionScreenState();
}

class _CreateSessionScreenState extends State<CreateSessionScreen> {
  final _nameController = TextEditingController(text: 'SyncNada Party');
  String _mode = 'PARTY';
  bool _allowHostVoting = true;
  bool _allowSuggestions = true;
  bool _relayEnabled = true;
  bool _requirePinForNearby = false;
  bool _launching = false;

  @override
  void dispose() {
    _nameController.dispose();
    super.dispose();
  }

  void _applyPreset(String mode) {
    setState(() {
      _mode = mode;
      switch (mode) {
        case 'CLASSROOM':
          _allowHostVoting = false;
          _allowSuggestions = false;
          _relayEnabled = true;
          _requirePinForNearby = true;
          break;
        case 'PARTY':
          _allowHostVoting = true;
          _allowSuggestions = true;
          _relayEnabled = true;
          _requirePinForNearby = false;
          break;
        case 'TRIP':
          _allowHostVoting = true;
          _allowSuggestions = true;
          _relayEnabled = true;
          _requirePinForNearby = false;
          break;
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final relaySupported =
        widget.state.network.staApConcurrencySupported || widget.state.network.wifiDirectSupported;

    return Scaffold(
      appBar: AppBar(title: const Text('Start Session')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          TextField(
            controller: _nameController,
            decoration: const InputDecoration(
              labelText: 'Session Name',
              border: OutlineInputBorder(),
              prefixIcon: Icon(Icons.music_note),
            ),
          ),
          const SizedBox(height: 20),
          Text('Session Template', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 8),
          SegmentedButton<String>(
            segments: const [
              ButtonSegment(value: 'CLASSROOM', label: Text('Classroom')),
              ButtonSegment(value: 'PARTY', label: Text('Party')),
              ButtonSegment(value: 'TRIP', label: Text('Trip')),
              ButtonSegment(value: 'CUSTOM', label: Text('Custom')),
            ],
            selected: {_mode},
            onSelectionChanged: (s) => _applyPreset(s.first),
          ),
          const SizedBox(height: 20),
          SwitchListTile(
            title: const Text('Allow Host Requests & Majority Voting'),
            subtitle: const Text('Participants can request host privileges via >50% vote'),
            value: _allowHostVoting,
            onChanged: (v) => setState(() {
              _mode = 'CUSTOM';
              _allowHostVoting = v;
            }),
          ),
          SwitchListTile(
            title: const Text('Allow Track Suggestions / DJ Uploads'),
            subtitle: const Text('Participants & DJs can queue local audio files'),
            value: _allowSuggestions,
            onChanged: (v) => setState(() {
              _mode = 'CUSTOM';
              _allowSuggestions = v;
            }),
          ),
          SwitchListTile(
            title: const Text('Require PIN for Nearby Devices'),
            subtitle: const Text('Off by default in Party/Trip so guests join in 1 tap'),
            value: _requirePinForNearby,
            onChanged: (v) => setState(() {
              _mode = 'CUSTOM';
              _requirePinForNearby = v;
            }),
          ),
          SwitchListTile(
            title: const Text('Enable Relay Mode'),
            subtitle: Text(
              relaySupported
                  ? 'Extend session tree up to 3 levels, 6 children per relay'
                  : 'Hardware note: STA/AP concurrency unavailable; same-LAN relay only',
            ),
            value: _relayEnabled,
            onChanged: (v) => setState(() {
              _mode = 'CUSTOM';
              _relayEnabled = v;
            }),
          ),
          const SizedBox(height: 24),
          FilledButton.icon(
            onPressed: _launching
                ? null
                : () async {
                    setState(() => _launching = true);
                    try {
                      await widget.bridge.requestPermissions();
                      await widget.bridge.createSession(
                        sessionName: _nameController.text.trim().isEmpty
                            ? 'SyncNada Session'
                            : _nameController.text.trim(),
                        mode: _mode,
                        allowHostVoting: _allowHostVoting,
                        allowSuggestions: _allowSuggestions,
                        relayEnabled: _relayEnabled,
                        requirePinForNearby: _requirePinForNearby,
                      );
                      if (context.mounted) Navigator.of(context).pop();
                    } catch (e) {
                      if (context.mounted) {
                        ScaffoldMessenger.of(context).showSnackBar(
                          SnackBar(content: Text('Could not start session: $e')),
                        );
                      }
                    } finally {
                      if (mounted) setState(() => _launching = false);
                    }
                  },
            icon: const Icon(Icons.podcasts),
            label: Text(_launching ? 'Launching...' : 'Launch Session'),
            style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(56)),
          ),
        ],
      ),
    );
  }
}
