import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter/material.dart' hide RepeatMode;
import 'package:syncplay_core/syncplay_core.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';
import '../widgets/lockable_control.dart';

class PlayerScreen extends StatelessWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;
  final VoidCallback onOpenSongs;
  final VoidCallback onOpenPeople;
  final VoidCallback onOpenSettings;

  const PlayerScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onOpenSongs,
    required this.onOpenPeople,
    required this.onOpenSettings,
  });

  String _fmt(int ms) {
    final s = (ms / 1000).floor().clamp(0, 360000);
    return '${s ~/ 60}:${(s % 60).toString().padLeft(2, '0')}';
  }

  @override
  Widget build(BuildContext context) {
    final track = state.currentTrack;
    Uint8List? artBytes;
    if (state.artworkBase64 != null && state.artworkBase64!.isNotEmpty) {
      try {
        artBytes = base64Decode(state.artworkBase64!);
      } catch (_) {}
    }

    final durationMs = state.durationMs > 0
        ? state.durationMs
        : (track?.durationMs ?? 1).clamp(1, 360000000);
    final posMs = state.positionMs.clamp(0, durationMs);
    final isPlaying = state.playbackStatus == PlaybackStatus.playing;

    final skipDecision = state.can(PermissionAction.skipTrack);
    final playDecision = state.can(PermissionAction.playPause);
    final seekDecision = state.can(PermissionAction.seek);
    final sessionVolDecision = state.can(PermissionAction.setSessionVolume);

    return Scaffold(
      appBar: AppBar(
        title: Text(state.inSession ? state.sessionName : 'Now Playing'),
        actions: [
          IconButton(
            tooltip: 'Settings',
            onPressed: onOpenSettings,
            icon: const Icon(Icons.settings),
          ),
        ],
      ),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Center(
                child: Container(
                  width: 210,
                  height: 210,
                  decoration: BoxDecoration(
                    color: SyncPlayColors.card,
                    borderRadius: BorderRadius.circular(20),
                    border: Border.all(color: SyncPlayColors.line),
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: artBytes != null
                      ? Image.memory(
                          artBytes,
                          fit: BoxFit.cover,
                          semanticLabel: 'Album artwork',
                        )
                      : const Icon(
                          Icons.album,
                          size: 92,
                          color: SyncPlayColors.accent,
                          semanticLabel: 'Album artwork',
                        ),
                ),
              ),
              const SizedBox(height: 18),
              Text(
                track?.title ?? 'No Song Selected',
                textAlign: TextAlign.center,
                style: Theme.of(context).textTheme.titleLarge,
              ),
              const SizedBox(height: 4),
              Text(
                track?.artist ?? 'Tap Songs to pick a track',
                textAlign: TextAlign.center,
                style: const TextStyle(color: SyncPlayColors.muted),
              ),
              const SizedBox(height: 16),
              LockableControl(
                decision: seekDecision,
                child: Column(
                  children: [
                    Slider(
                      value: posMs.toDouble(),
                      min: 0,
                      max: durationMs.toDouble(),
                      activeColor: SyncPlayColors.accent,
                      onChanged: seekDecision.allowed
                          ? (v) => bridge.seekTo(v.round())
                          : null,
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      child: Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Text(_fmt(posMs), style: const TextStyle(color: SyncPlayColors.muted)),
                          Text(_fmt(durationMs), style: const TextStyle(color: SyncPlayColors.muted)),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 14),
              LockableControl(
                decision: skipDecision.allowed ? playDecision : skipDecision,
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                  children: [
                    IconButton(
                      tooltip: 'Shuffle',
                      onPressed: skipDecision.allowed
                          ? () => bridge.setShuffle(!state.shuffle)
                          : null,
                      icon: Icon(
                        Icons.shuffle,
                        color: state.shuffle ? SyncPlayColors.accent : SyncPlayColors.muted,
                      ),
                    ),
                    IconButton(
                      tooltip: 'Previous song',
                      onPressed: skipDecision.allowed ? () => bridge.previousTrack() : null,
                      iconSize: 40,
                      icon: const Icon(Icons.skip_previous),
                    ),
                    FilledButton(
                      onPressed: playDecision.allowed ? () => bridge.togglePlayPause() : null,
                      style: FilledButton.styleFrom(
                        backgroundColor: SyncPlayColors.accent,
                        foregroundColor: SyncPlayColors.accentText,
                        shape: const CircleBorder(),
                        minimumSize: const Size(68, 68),
                      ),
                      child: Icon(
                        isPlaying ? Icons.pause : Icons.play_arrow,
                        size: 36,
                        semanticLabel: isPlaying ? 'Pause' : 'Play',
                      ),
                    ),
                    IconButton(
                      tooltip: 'Next song',
                      onPressed: skipDecision.allowed ? () => bridge.nextTrack() : null,
                      iconSize: 40,
                      icon: const Icon(Icons.skip_next),
                    ),
                    IconButton(
                      tooltip: 'Repeat (${state.repeatMode.name})',
                      onPressed: skipDecision.allowed ? () => bridge.cycleRepeat() : null,
                      icon: Icon(
                        state.repeatMode == RepeatMode.one ? Icons.repeat_one : Icons.repeat,
                        color: state.repeatMode != RepeatMode.off
                            ? SyncPlayColors.accent
                            : SyncPlayColors.muted,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 18),
              LockableControl(
                decision: sessionVolDecision,
                child: Card(
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                    child: Row(
                      children: [
                        const Text('Everyone', style: TextStyle(fontWeight: FontWeight.w600)),
                        Expanded(
                          child: Slider(
                            value: state.sessionVolume.clamp(0.0, 1.0),
                            activeColor: SyncPlayColors.accent,
                            onChanged: sessionVolDecision.allowed
                                ? (v) => bridge.setSessionVolume(v)
                                : null,
                          ),
                        ),
                        Text('${(state.sessionVolume * 100).round()}%'),
                      ],
                    ),
                  ),
                ),
              ),
              const SizedBox(height: 10),
              Card(
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                  child: Row(
                    children: [
                      const Text('My volume', style: TextStyle(fontWeight: FontWeight.w600)),
                      Expanded(
                        child: Slider(
                          value: state.myVolume.clamp(0.0, 1.0),
                          activeColor: SyncPlayColors.success,
                          onChanged: (v) => bridge.setMyVolume(v),
                        ),
                      ),
                      Text('${(state.myVolume * 100).round()}%'),
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 16),
              Row(
                children: [
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: onOpenSongs,
                      style: OutlinedButton.styleFrom(
                        backgroundColor: SyncPlayColors.card,
                        foregroundColor: SyncPlayColors.text,
                        side: const BorderSide(color: SyncPlayColors.line),
                        minimumSize: const Size.fromHeight(52),
                      ),
                      icon: const Icon(Icons.queue_music, color: SyncPlayColors.accent),
                      label: Text('Songs (${state.queue.length})'),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: OutlinedButton.icon(
                      onPressed: onOpenPeople,
                      style: OutlinedButton.styleFrom(
                        backgroundColor: SyncPlayColors.card,
                        foregroundColor: SyncPlayColors.text,
                        side: const BorderSide(color: SyncPlayColors.line),
                        minimumSize: const Size.fromHeight(52),
                      ),
                      icon: const Icon(Icons.group, color: SyncPlayColors.accent),
                      label: Text('People (${state.peers.length})'),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}
