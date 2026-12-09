import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter/material.dart';
import 'package:qr_flutter/qr_flutter.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';
import '../widgets/host_vote_dialog.dart';
import 'library_picker_sheet.dart';

class NowPlayingScreen extends StatelessWidget {
  final SyncNadaAppState state;
  final SyncBridge bridge;
  final VoidCallback onOpenParticipants;
  final VoidCallback onOpenCalibration;
  final VoidCallback onOpenVolumePermissions;
  final VoidCallback onOpenSettings;

  const NowPlayingScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onOpenParticipants,
    required this.onOpenCalibration,
    required this.onOpenVolumePermissions,
    required this.onOpenSettings,
  });

  String _formatDuration(int ms) {
    final totalSec = (ms / 1000).floor().clamp(0, 360000);
    final m = totalSec ~/ 60;
    final s = totalSec % 60;
    return '$m:${s.toString().padLeft(2, '0')}';
  }

  void _showShareQrSheet(BuildContext context) {
    final session = state.session;
    if (session == null) return;
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      builder: (ctx) => Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(session.sessionName, style: Theme.of(ctx).textTheme.titleLarge),
            const SizedBox(height: 8),
            Text('PIN: ${session.sessionPin} • ${state.hostIp}:${state.wsPort}',
                style: Theme.of(ctx).textTheme.titleMedium),
            const SizedBox(height: 16),
            if (state.qrPayload != null)
              Container(
                color: Colors.white,
                padding: const EdgeInsets.all(12),
                child: QrImageView(
                  data: state.qrPayload!,
                  size: 200,
                ),
              ),
            const SizedBox(height: 16),
            FilledButton(
              onPressed: () => Navigator.of(ctx).pop(),
              style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(48)),
              child: const Text('Done'),
            ),
          ],
        ),
      ),
    );
  }

  void _showLibrarySheet(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      builder: (_) => LibraryPickerSheet(bridge: bridge),
    );
  }

  void _showQueueSheet(BuildContext context) {
    final session = state.session;
    if (session == null) return;
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      builder: (ctx) => DraggableScrollableSheet(
        expand: false,
        initialChildSize: 0.7,
        maxChildSize: 0.92,
        builder: (_, scrollCtrl) => Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 16, 12, 8),
              child: Row(
                children: [
                  Expanded(
                    child: Text(
                      'Queue (${session.queue.length})',
                      style: Theme.of(ctx).textTheme.titleLarge,
                    ),
                  ),
                  FilledButton.tonalIcon(
                    onPressed: () {
                      Navigator.of(ctx).pop();
                      _showLibrarySheet(context);
                    },
                    icon: const Icon(Icons.add),
                    label: const Text('Add Songs'),
                    style: FilledButton.styleFrom(minimumSize: const Size(110, 48)),
                  ),
                ],
              ),
            ),
            const Divider(height: 1),
            Expanded(
              child: session.queue.isEmpty
                  ? const Center(child: Text('No songs in queue. Tap "Add Songs" to pick local audio files.'))
                  : ReorderableListView.builder(
                      scrollController: scrollCtrl,
                      itemCount: session.queue.length,
                      onReorder: (oldIdx, newIdx) {
                        final target = newIdx > oldIdx ? newIdx - 1 : newIdx;
                        bridge.reorderQueue(oldIdx, target);
                      },
                      itemBuilder: (_, idx) {
                        final track = session.queue[idx];
                        final isCurrent = track.trackId == session.currentTrackId;
                        return ListTile(
                          key: ValueKey(track.trackId),
                          leading: Icon(
                            isCurrent ? Icons.equalizer : Icons.music_note,
                            color: isCurrent ? Theme.of(ctx).colorScheme.primary : null,
                          ),
                          title: Text(track.title, maxLines: 1, overflow: TextOverflow.ellipsis),
                          subtitle: Text(
                            '${track.artist} • ${_formatDuration(track.durationMs)}'
                            '${track.isLargeFile ? " • >50 MB" : ""}',
                          ),
                          trailing: const Icon(Icons.drag_handle),
                          onTap: state.canControlPlayback
                              ? () {
                                  bridge.selectTrack(track.trackId);
                                  Navigator.of(ctx).pop();
                                }
                              : null,
                        );
                      },
                    ),
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final session = state.session!;
    final track = session.currentTrack;
    final cs = Theme.of(context).colorScheme;
    final canControl = state.canControlPlayback;
    final connectedCount = session.participants.where((p) => p.connected).length;

    Uint8List? artBytes;
    if (state.artworkBase64 != null && state.artworkBase64!.isNotEmpty) {
      try {
        artBytes = base64Decode(state.artworkBase64!);
      } catch (_) {}
    }

    final durationMs = state.telemetry.durationMs > 0
        ? state.telemetry.durationMs
        : (track?.durationMs ?? 1).clamp(1, 360000000);
    final posMs = state.telemetry.positionMs.clamp(0, durationMs);

    final activeDownloads = state.downloads.where((d) => !d.completed && d.error == null).toList();

    return Scaffold(
      appBar: AppBar(
        title: Text(session.sessionName),
        actions: [
          IconButton(
            tooltip: 'Share QR & PIN',
            icon: const Icon(Icons.qr_code),
            onPressed: () => _showShareQrSheet(context),
          ),
          IconButton(
            tooltip: 'Participants ($connectedCount)',
            icon: Badge.count(count: connectedCount, child: const Icon(Icons.group)),
            onPressed: onOpenParticipants,
          ),
          PopupMenuButton<String>(
            tooltip: 'Session Options',
            onSelected: (value) {
              switch (value) {
                case 'calibration':
                  onOpenCalibration();
                  break;
                case 'volume':
                  onOpenVolumePermissions();
                  break;
                case 'settings':
                  onOpenSettings();
                  break;
                case 'leave':
                  bridge.leaveSession();
                  break;
              }
            },
            itemBuilder: (_) => const [
              PopupMenuItem(value: 'calibration', child: Text('Audio Calibration')),
              PopupMenuItem(value: 'volume', child: Text('Volume Permissions')),
              PopupMenuItem(value: 'settings', child: Text('Settings & Debug')),
              PopupMenuItem(value: 'leave', child: Text('Leave Session')),
            ],
          ),
        ],
      ),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
            if (state.isCoordinator && connectedCount == 1) ...[
              Card(
                color: cs.primaryContainer,
                child: ListTile(
                  leading: Icon(Icons.qr_code_2, color: cs.onPrimaryContainer),
                  title: Text(
                    'Invite Phones to Sync',
                    style: TextStyle(color: cs.onPrimaryContainer, fontWeight: FontWeight.bold),
                  ),
                  subtitle: Text(
                    'Guests can scan QR or tap this session in Nearby Hosts & Peers (PIN: ${session.sessionPin})',
                    style: TextStyle(color: cs.onPrimaryContainer),
                  ),
                  trailing: FilledButton(
                    onPressed: () => _showShareQrSheet(context),
                    style: FilledButton.styleFrom(minimumSize: const Size(84, 48)),
                    child: const Text('Show QR'),
                  ),
                ),
              ),
              const SizedBox(height: 8),
            ],
            if (state.activeVote != null)
              HostVoteBanner(
                vote: state.activeVote!,
                myDeviceId: state.deviceId,
                onAccept: () => bridge.castHostVote(true),
                onReject: () => bridge.castHostVote(false),
              ),
            if (state.volume.remoteControlActive)
              Card(
                color: cs.tertiaryContainer,
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  child: Row(
                    children: [
                      Icon(Icons.volume_down, color: cs.onTertiaryContainer),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          'Volume set by host',
                          style: TextStyle(
                            color: cs.onTertiaryContainer,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                      FilledButton.tonal(
                        onPressed: () => bridge.takeBackVolumeControl(),
                        style: FilledButton.styleFrom(minimumSize: const Size(120, 48)),
                        child: const Text('Take back control'),
                      ),
                    ],
                  ),
                ),
              ),
            if (activeDownloads.isNotEmpty) ...[
              const SizedBox(height: 8),
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('Preparing audio track (${activeDownloads.first.percent}%)'),
                      const SizedBox(height: 6),
                      LinearProgressIndicator(value: activeDownloads.first.percent / 100.0),
                    ],
                  ),
                ),
              ),
            ],
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              alignment: WrapAlignment.center,
              children: [
                Chip(
                  avatar: const Icon(Icons.verified_user, size: 18),
                  label: Text('Role: ${state.myRole}'),
                ),
                Chip(
                  avatar: const Icon(Icons.sync, size: 18),
                  label: Text(
                    state.isCoordinator
                        ? 'Clock Authority'
                        : 'Sync ±${state.clock.uncertaintyMs.toStringAsFixed(1)} ms | Drift ${state.telemetry.driftMs.toStringAsFixed(1)} ms',
                  ),
                ),
                Chip(
                  avatar: const Icon(Icons.speaker, size: 18),
                  label: Text('${state.calibration.routeCategory} (${state.calibration.calibrationMs} ms)'),
                ),
              ],
            ),
            const SizedBox(height: 20),
            Center(
              child: Container(
                width: 220,
                height: 220,
                decoration: BoxDecoration(
                  color: cs.surfaceContainerHighest,
                  borderRadius: BorderRadius.circular(24),
                ),
                clipBehavior: Clip.antiAlias,
                child: artBytes != null
                    ? Image.memory(artBytes, fit: BoxFit.cover, semanticLabel: 'Album artwork')
                    : Icon(Icons.album, size: 96, color: cs.onSurfaceVariant, semanticLabel: 'Default album art'),
              ),
            ),
            const SizedBox(height: 20),
            Text(
              track?.title ?? 'No Track Selected',
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 4),
            Text(
              track?.artist ?? 'Add local audio files to start synchronized playback',
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodyLarge?.copyWith(color: cs.onSurfaceVariant),
            ),
            const SizedBox(height: 20),
            Slider(
              value: posMs.toDouble(),
              min: 0,
              max: durationMs.toDouble(),
              onChanged: canControl ? (v) => bridge.seekTo(v.round()) : null,
            ),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text(_formatDuration(posMs)),
                  Text(_formatDuration(durationMs)),
                ],
              ),
            ),
            const SizedBox(height: 12),
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceEvenly,
              children: [
                IconButton(
                  tooltip: 'Shuffle',
                  icon: Icon(
                    Icons.shuffle,
                    color: session.shuffle ? cs.primary : null,
                  ),
                  iconSize: 28,
                  onPressed: canControl ? () => bridge.setShuffle(!session.shuffle) : null,
                ),
                IconButton(
                  tooltip: 'Previous track',
                  icon: const Icon(Icons.skip_previous),
                  iconSize: 38,
                  onPressed: canControl ? () => bridge.previousTrack() : null,
                ),
                FilledButton(
                  onPressed: canControl ? () => bridge.togglePlayPause() : null,
                  style: FilledButton.styleFrom(
                    shape: const CircleBorder(),
                    minimumSize: const Size(68, 68),
                  ),
                  child: Icon(
                    session.playbackState == 'PLAYING' ? Icons.pause : Icons.play_arrow,
                    size: 36,
                    semanticLabel: session.playbackState == 'PLAYING' ? 'Pause' : 'Play',
                  ),
                ),
                IconButton(
                  tooltip: 'Next track',
                  icon: const Icon(Icons.skip_next),
                  iconSize: 38,
                  onPressed: canControl ? () => bridge.nextTrack() : null,
                ),
                IconButton(
                  tooltip: 'Repeat mode (${session.repeatMode})',
                  icon: Icon(
                    session.repeatMode == 'ONE' ? Icons.repeat_one : Icons.repeat,
                    color: session.repeatMode != 'OFF' ? cs.primary : null,
                  ),
                  iconSize: 28,
                  onPressed: canControl ? () => bridge.cycleRepeatMode() : null,
                ),
              ],
            ),
            const SizedBox(height: 20),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton.icon(
                    onPressed: () => _showQueueSheet(context),
                    icon: const Icon(Icons.queue_music),
                    label: Text('Queue (${session.queue.length})'),
                    style: OutlinedButton.styleFrom(minimumSize: const Size.fromHeight(50)),
                  ),
                ),
                if (canControl || session.allowSuggestions) ...[
                  const SizedBox(width: 12),
                  Expanded(
                    child: FilledButton.tonalIcon(
                      onPressed: () => _showLibrarySheet(context),
                      icon: const Icon(Icons.library_music),
                      label: const Text('Add Music'),
                      style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(50)),
                    ),
                  ),
                ],
              ],
            ),
            if (state.myRole != 'PRIMARY_HOST' && state.myRole != 'OWNER' && session.allowHostVoting) ...[
              const SizedBox(height: 12),
              OutlinedButton.icon(
                onPressed: () => bridge.requestBecomeHost(),
                icon: const Icon(Icons.admin_panel_settings),
                label: const Text('Request to become Host'),
                style: OutlinedButton.styleFrom(minimumSize: const Size.fromHeight(50)),
              ),
            ],
            const SizedBox(height: 16),
            Row(
              children: [
                const Icon(Icons.volume_up),
                const SizedBox(width: 8),
                Expanded(
                  child: Slider(
                    value: state.volume.localVolume.clamp(0.0, 1.0),
                    onChanged: (v) => bridge.setLocalOutputVolume(v),
                  ),
                ),
                Text('${(state.volume.localVolume * 100).round()}%'),
              ],
            ),
          ],
          ),
        ),
      ),
    );
  }
}
