import 'package:flutter/material.dart';
import 'package:syncplay_core/syncplay_core.dart';
import '../models/player_models.dart';
import '../theme/syncplay_theme.dart';

class MiniPlayer extends StatelessWidget {
  final SyncPlayState state;
  final VoidCallback onTap;
  final VoidCallback onTogglePlay;

  const MiniPlayer({
    super.key,
    required this.state,
    required this.onTap,
    required this.onTogglePlay,
  });

  @override
  Widget build(BuildContext context) {
    final track = state.currentTrack;
    if (track == null) return const SizedBox.shrink();
    final playDecision = state.can(PermissionAction.playPause);
    final isPlaying = state.playbackStatus == PlaybackStatus.playing;

    return Material(
      color: SyncPlayColors.card,
      child: InkWell(
        onTap: onTap,
        child: Container(
          decoration: const BoxDecoration(
            border: Border(top: BorderSide(color: SyncPlayColors.line)),
          ),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
          child: Row(
            children: [
              Container(
                width: 48,
                height: 48,
                decoration: BoxDecoration(
                  color: SyncPlayColors.bg,
                  borderRadius: BorderRadius.circular(10),
                ),
                child: const Icon(
                  Icons.music_note,
                  color: SyncPlayColors.accent,
                  semanticLabel: 'Now playing track',
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      track.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        color: SyncPlayColors.text,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    Text(
                      state.inSession
                          ? '${track.artist} • ${state.peers.length} together'
                          : track.artist,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        color: SyncPlayColors.muted,
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),
              IconButton(
                tooltip: isPlaying ? 'Pause' : 'Play',
                onPressed: playDecision.allowed ? onTogglePlay : null,
                icon: Icon(
                  isPlaying ? Icons.pause_circle_filled : Icons.play_circle_filled,
                  size: 36,
                  color: playDecision.allowed
                      ? SyncPlayColors.accent
                      : SyncPlayColors.lockedText,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
