import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class VolumePermissionsScreen extends StatelessWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const VolumePermissionsScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  Widget build(BuildContext context) {
    final vol = state.volume;

    return Scaffold(
      appBar: AppBar(title: const Text('Volume Permissions')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Remote Volume Consent',
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
                  ),
                  const SizedBox(height: 6),
                  const Text(
                    'Consent applies only to the current Primary Host and clears automatically if the host changes or you leave.',
                  ),
                  const SizedBox(height: 12),
                  RadioListTile<String>(
                    title: const Text("Don't allow"),
                    subtitle: const Text('Reject all remote volume changes'),
                    value: 'NONE',
                    groupValue: vol.consentMode,
                    onChanged: (v) => bridge.setVolumeConsent(mode: v!, maxPermittedVolume: vol.maxPermittedVolume),
                  ),
                  RadioListTile<String>(
                    title: const Text('Allow lower-only control'),
                    subtitle: const Text('Host can reduce your app output volume, never raise it'),
                    value: 'LOWER_ONLY',
                    groupValue: vol.consentMode,
                    onChanged: (v) => bridge.setVolumeConsent(mode: v!, maxPermittedVolume: vol.maxPermittedVolume),
                  ),
                  RadioListTile<String>(
                    title: const Text('Allow lower and raise control'),
                    subtitle: const Text('Host can adjust volume up to your maximum limit'),
                    value: 'LOWER_AND_RAISE',
                    groupValue: vol.consentMode,
                    onChanged: (v) => bridge.setVolumeConsent(mode: v!, maxPermittedVolume: vol.maxPermittedVolume),
                  ),
                  if (vol.consentMode == 'LOWER_AND_RAISE') ...[
                    const SizedBox(height: 8),
                    Text('Maximum permitted volume: ${(vol.maxPermittedVolume * 100).round()}%'),
                    Slider(
                      value: vol.maxPermittedVolume.clamp(0.1, 1.0),
                      min: 0.1,
                      max: 1.0,
                      divisions: 18,
                      onChanged: (v) => bridge.setVolumeConsent(
                        mode: 'LOWER_AND_RAISE',
                        maxPermittedVolume: v,
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          if (vol.consentMode != 'NONE')
            FilledButton.tonalIcon(
              onPressed: () => bridge.takeBackVolumeControl(),
              icon: const Icon(Icons.lock),
              label: const Text('Revoke Permission & Take Back Control'),
              style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
            ),
          const SizedBox(height: 20),
          Text('Local Output Gain (${(vol.localVolume * 100).round()}%)'),
          Slider(
            value: vol.localVolume.clamp(0.0, 1.0),
            onChanged: (v) => bridge.setLocalOutputVolume(v),
          ),
        ],
      ),
    );
  }
}
