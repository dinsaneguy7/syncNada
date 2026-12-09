import 'package:flutter/material.dart';
import '../models/player_models.dart';
import '../services/native_bridge.dart';
import '../theme/syncplay_theme.dart';
import '../widgets/mini_player.dart';

class MusicScreen extends StatefulWidget {
  final SyncPlayState state;
  final SyncPlayBridge bridge;
  final VoidCallback onListenTogether;
  final VoidCallback onOpenPlayer;
  final VoidCallback onOpenSettings;

  const MusicScreen({
    super.key,
    required this.state,
    required this.bridge,
    required this.onListenTogether,
    required this.onOpenPlayer,
    required this.onOpenSettings,
  });

  @override
  State<MusicScreen> createState() => _MusicScreenState();
}

class _MusicScreenState extends State<MusicScreen> {
  List<DeviceSong> _songs = const [];
  String _query = '';
  bool _loading = true;
  bool _hasPermission = true;

  @override
  void initState() {
    super.initState();
    _loadSongs();
  }

  Future<void> _loadSongs({bool promptPermission = false}) async {
    setState(() => _loading = true);
    try {
      final list = await widget.bridge.scanLibrary(promptPermission: promptPermission);
      final perm = await widget.bridge.hasAudioPermission();
      if (mounted) {
        setState(() {
          _songs = list;
          _hasPermission = perm;
          _loading = false;
        });
      }
    } catch (_) {
      if (mounted) setState(() => _loading = false);
    }
  }

  String _fmt(int ms) {
    final s = (ms / 1000).floor().clamp(0, 360000);
    return '${s ~/ 60}:${(s % 60).toString().padLeft(2, '0')}';
  }

  @override
  Widget build(BuildContext context) {
    final filtered = _query.trim().isEmpty
        ? _songs
        : _songs.where((s) {
            final q = _query.toLowerCase();
            return s.title.toLowerCase().contains(q) ||
                s.artist.toLowerCase().contains(q);
          }).toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('SyncPlay'),
        actions: [
          IconButton(
            tooltip: 'Refresh songs',
            onPressed: () => _loadSongs(promptPermission: true),
            icon: const Icon(Icons.refresh),
          ),
          IconButton(
            tooltip: 'Settings',
            onPressed: widget.onOpenSettings,
            icon: const Icon(Icons.settings),
          ),
        ],
      ),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 10),
            child: Row(
              children: [
                Expanded(
                  child: TextField(
                    decoration: InputDecoration(
                      hintText: 'Search songs or artists...',
                      hintStyle: const TextStyle(color: SyncPlayColors.muted),
                      prefixIcon: const Icon(Icons.search),
                      filled: true,
                      fillColor: SyncPlayColors.card,
                      border: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(12),
                        borderSide: const BorderSide(color: SyncPlayColors.line),
                      ),
                    ),
                    onChanged: (v) => setState(() => _query = v),
                  ),
                ),
                const SizedBox(width: 10),
                FilledButton.icon(
                  onPressed: widget.onListenTogether,
                  style: FilledButton.styleFrom(
                    backgroundColor: SyncPlayColors.accent,
                    foregroundColor: SyncPlayColors.accentText,
                    minimumSize: const Size(140, 52),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(12),
                    ),
                  ),
                  icon: const Icon(Icons.speaker_group),
                  label: Text(
                    widget.state.inSession ? 'Session (${widget.state.peers.length})' : 'Listen together',
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : filtered.isEmpty
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(24),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Icon(
                                Icons.library_music,
                                size: 56,
                                color: SyncPlayColors.muted,
                              ),
                              const SizedBox(height: 12),
                              Text(
                                _hasPermission
                                    ? 'No songs found on this phone yet.'
                                    : 'Allow music access to show songs on this phone.',
                                style: const TextStyle(color: SyncPlayColors.muted),
                                textAlign: TextAlign.center,
                              ),
                              const SizedBox(height: 12),
                              FilledButton.tonal(
                                onPressed: () => _loadSongs(promptPermission: true),
                                style: FilledButton.styleFrom(
                                  minimumSize: const Size(140, 48),
                                ),
                                child: Text(_hasPermission ? 'Scan Songs' : 'Allow & Scan Songs'),
                              ),
                            ],
                          ),
                        ),
                      )
                    : ListView.separated(
                        itemCount: filtered.length,
                        separatorBuilder: (context, index) =>
                            const Divider(height: 1, color: SyncPlayColors.line),
                        itemBuilder: (_, idx) {
                          final song = filtered[idx];
                          return ListTile(
                            minVerticalPadding: 10,
                            leading: Container(
                              width: 44,
                              height: 44,
                              decoration: BoxDecoration(
                                color: SyncPlayColors.card,
                                borderRadius: BorderRadius.circular(8),
                              ),
                              child: const Icon(
                                Icons.music_note,
                                color: SyncPlayColors.accent,
                              ),
                            ),
                            title: Text(
                              song.title,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                            subtitle: Text(
                              '${song.artist} • ${_fmt(song.durationMs)}',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: const TextStyle(color: SyncPlayColors.muted),
                            ),
                            trailing: const Icon(
                              Icons.play_arrow,
                              color: SyncPlayColors.muted,
                            ),
                            onTap: () {
                              widget.bridge.playTracks(filtered, idx);
                              widget.onOpenPlayer();
                            },
                          );
                        },
                      ),
          ),
          MiniPlayer(
            state: widget.state,
            onTap: widget.onOpenPlayer,
            onTogglePlay: () => widget.bridge.togglePlayPause(),
          ),
        ],
      ),
    );
  }
}
