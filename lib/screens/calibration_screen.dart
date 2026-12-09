import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class CalibrationScreen extends StatefulWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;

  const CalibrationScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  @override
  State<CalibrationScreen> createState() => _CalibrationScreenState();
}

class _CalibrationScreenState extends State<CalibrationScreen> {
  bool _clickTrackRunning = false;

  @override
  void dispose() {
    if (_clickTrackRunning) {
      widget.bridge.setClickTrackEnabled(false);
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final cal = widget.state.calibration;
    final cs = Theme.of(context).colorScheme;

    return Scaffold(
      appBar: AppBar(title: const Text('Audio Calibration')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Card(
            child: ListTile(
              leading: Icon(cal.isBluetooth ? Icons.bluetooth_audio : Icons.speaker),
              title: Text(cal.displayName),
              subtitle: Text('Detected route: ${cal.routeCategory} • Local only (cannot be changed remotely)'),
            ),
          ),
          const SizedBox(height: 12),
          Card(
            color: cs.secondaryContainer,
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Text(
                'Note: Bluetooth codec buffering and hardware DSP delays vary across earphones and speakers. '
                'Adjust positive (+) values to play earlier and compensate Bluetooth latency, or negative (-) values to delay.',
                style: TextStyle(color: cs.onSecondaryContainer),
              ),
            ),
          ),
          const SizedBox(height: 20),
          SwitchListTile(
            title: const Text('Click-Track Alignment Test'),
            subtitle: const Text('Plays a 1 kHz beat every 500 ms aligned to the host timeline'),
            value: _clickTrackRunning,
            onChanged: (v) async {
              setState(() => _clickTrackRunning = v);
              await widget.bridge.setClickTrackEnabled(v);
            },
          ),
          const SizedBox(height: 20),
          Text(
            'Offset: ${cal.calibrationMs >= 0 ? "+" : ""}${cal.calibrationMs} ms',
            textAlign: TextAlign.center,
            style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold),
          ),
          Slider(
            value: cal.calibrationMs.toDouble().clamp(-300, 500),
            min: -300,
            max: 500,
            divisions: 160,
            label: '${cal.calibrationMs} ms',
            onChanged: (v) {
              final snapped = ((v / 5).round() * 5).clamp(-300, 500);
              widget.bridge.setCalibrationOffset(snapped);
            },
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              OutlinedButton(
                onPressed: () => widget.bridge.setCalibrationOffset((cal.calibrationMs - 5).clamp(-300, 500)),
                style: OutlinedButton.styleFrom(minimumSize: const Size(80, 48)),
                child: const Text('-5 ms'),
              ),
              TextButton(
                onPressed: () => widget.bridge.setCalibrationOffset(0),
                style: TextButton.styleFrom(minimumSize: const Size(80, 48)),
                child: const Text('Reset 0'),
              ),
              OutlinedButton(
                onPressed: () => widget.bridge.setCalibrationOffset((cal.calibrationMs + 5).clamp(-300, 500)),
                style: OutlinedButton.styleFrom(minimumSize: const Size(80, 48)),
                child: const Text('+5 ms'),
              ),
            ],
          ),
          const SizedBox(height: 24),
          Text('Saved Output Profiles', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 8),
          if (cal.savedProfiles.isEmpty)
            const Card(
              child: Padding(
                padding: EdgeInsets.all(16),
                child: Text('No non-zero saved profiles yet. Profiles auto-save per output device.'),
              ),
            )
          else
            ...cal.savedProfiles.entries.map(
              (e) => Card(
                child: ListTile(
                  leading: const Icon(Icons.save),
                  title: Text(e.key),
                  trailing: Text('${e.value >= 0 ? "+" : ""}${e.value} ms'),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
