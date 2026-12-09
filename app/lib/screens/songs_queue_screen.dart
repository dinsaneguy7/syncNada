import 'package:flutter/material.dart';
import 'package:syncplay_core/syncplay_core.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';
import '../widgets/lockable_control.dart';

class SongsQueueScreen extends StatelessWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;

  const SongsQueueScreen({
    super.key,
    required this.state,
    required this.bridge,
  });

  Future<void> _openAddSongPicker(BuildContext context) async {
    final songs = await bridge.scanLibrary(promptPermission: true);
    if (!context.mounted) return;
    final selected = <String>{};
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: SyncPlayColors.bg,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModalState) => DraggableScrollableSheet(
          expand: false,
          initialChildSize: 0.78,
          maxChildSize: 0.92,
          builder: (_, ctrl) => Column(
            children: [
              Padding(
                padding: const EdgeInsets.all(16),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        'Add Song (${songs.length})',
                        style: Theme.of(ctx).textTheme.titleLarge,
                      ),
                    ),
                    FilledButton(
                      onPressed: selected.isEmpty
                          ? null
                          : () async {
                              await bridge.addUris(selected.toList());
                              if (ctx.mounted) Navigator.of(ctx).pop();
                            },
                      style: FilledButton.styleFrom(
                        backgroundColor: SyncPlayColors.accent,
                        foregroundColor: SyncPlayColors.accentText,
                        minimumSize: const Size(100, 48),
                      ),
                      child: Text('Add (${selected.length})'),
                    ),
                  ],
                ),
              ),
              const Divider(height: 1),
              Expanded(
                child: ListView.builder(
                  controller: ctrl,
                  itemCount: songs.length,
                  itemBuilder: (_, idx) {
                    final s = songs[idx];
                    final checked = selected.contains(s.uri);
                    return CheckboxListTile(
                      value: checked,
                      activeColor: SyncPlayColors.accent,
                      title: Text(s.title, maxLines: 1, overflow: TextOverflow.ellipsis),
                      subtitle: Text(
                        '${s.artist}${s.isLargeFile ? " • >50 MB" : ""}',
                        style: const TextStyle(color: SyncPlayColors.muted),
                      ),
                      onChanged: (v) {
                        setModalState(() {
                          if (v == true) {
                            selected.add(s.uri);
                          } else {
                            selected.remove(s.uri);
                          }
                        });
                      },
                    );
                  },
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final addDecision = state.can(PermissionAction.addSong);
    final skipDecision = state.can(PermissionAction.skipTrack);
    final reorderDecision = state.can(PermissionAction.reorderQueue);

    return Scaffold(
      appBar: AppBar(title: Text('Songs (${state.queue.length})')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.all(16),
            child: LockableControl(
              decision: addDecision,
              child: FilledButton.icon(
                onPressed: addDecision.allowed
                    ? () => _openAddSongPicker(context)
                    : null,
                style: FilledButton.styleFrom(
                  backgroundColor: SyncPlayColors.accent,
                  foregroundColor: SyncPlayColors.accentText,
                  minimumSize: const Size.fromHeight(52),
                ),
                icon: const Icon(Icons.add),
                label: const Text('Add song'),
              ),
            ),
          ),
          Expanded(
            child: state.queue.isEmpty
                ? const Center(
                    child: Text(
                      'Queue is empty. Tap "Add song" above.',
                      style: TextStyle(color: SyncPlayColors.muted),
                    ),
                  )
                : ReorderableListView.builder(
                    buildDefaultDragHandles: reorderDecision.allowed,
                    itemCount: state.queue.length,
                    onReorder: (oldIdx, newIdx) {
                      if (!reorderDecision.allowed) return;
                      final target = newIdx > oldIdx ? newIdx - 1 : newIdx;
                      bridge.reorderQueue(oldIdx, target);
                    },
                    itemBuilder: (_, idx) {
                      final t = state.queue[idx];
                      final isCur = t.trackId == state.currentTrackId;
                      final pct = state.downloads[t.sha256];
                      return ListTile(
                        key: ValueKey(t.trackId),
                        leading: Icon(
                          isCur ? Icons.equalizer : Icons.music_note,
                          color: isCur ? SyncPlayColors.accent : SyncPlayColors.muted,
                        ),
                        title: Text(t.title, maxLines: 1, overflow: TextOverflow.ellipsis),
                        subtitle: Text(
                          pct != null
                              ? '${t.artist} • Downloading $pct%'
                              : '${t.artist}${t.isLargeFile ? " • >50 MB" : ""}',
                          style: const TextStyle(color: SyncPlayColors.muted),
                        ),
                        trailing: reorderDecision.allowed
                            ? const Icon(Icons.drag_handle, color: SyncPlayColors.muted)
                            : null,
                        onTap: skipDecision.allowed
                            ? () => bridge.selectTrack(t.trackId)
                            : null,
                      );
                    },
                  ),
          ),
        ],
      ),
    );
  }
}
