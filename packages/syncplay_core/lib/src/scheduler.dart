import 'session_state.dart';

class ScheduledPlayback {
  final String trackId;
  final int scheduledHostStartNanos;
  final int startPositionMs;
  final PlaybackStatus status;

  const ScheduledPlayback({
    required this.trackId,
    required this.scheduledHostStartNanos,
    required this.startPositionMs,
    required this.status,
  });
}

class PlaybackScheduler {
  static const int defaultNewTrackCountdownMs = 2000;
  static const int defaultPrefetchedCountdownMs = 500;

  const PlaybackScheduler._();

  static ScheduledPlayback schedule({
    required String trackId,
    required int hostNowNanos,
    required int positionMs,
    required PlaybackStatus status,
    required bool prefetched,
  }) {
    final countdownMs = status != PlaybackStatus.playing
        ? 100
        : (prefetched
            ? defaultPrefetchedCountdownMs
            : defaultNewTrackCountdownMs);
    return ScheduledPlayback(
      trackId: trackId,
      scheduledHostStartNanos: hostNowNanos + countdownMs * 1000000,
      startPositionMs: positionMs < 0 ? 0 : positionMs,
      status: status,
    );
  }

  static int expectedPositionMs({
    required SessionState state,
    required int hostNowNanos,
  }) {
    if (state.status != PlaybackStatus.playing) {
      return state.anchorTrackPositionMs;
    }
    final elapsedMs = (hostNowNanos - state.anchorHostTimeNanos) ~/ 1000000;
    if (elapsedMs <= 0) return state.anchorTrackPositionMs;
    return state.anchorTrackPositionMs + elapsedMs;
  }

  static SessionTrack? nextTrackFor(SessionState state) {
    if (state.queue.isEmpty) return null;
    if (state.currentTrackId == null) return state.queue.first;
    if (state.repeatMode == RepeatMode.one) return state.currentTrack;
    final idx = state.queue.indexWhere((t) => t.trackId == state.currentTrackId);
    if (idx >= 0 && idx + 1 < state.queue.length) {
      return state.queue[idx + 1];
    }
    if (state.repeatMode == RepeatMode.all) {
      return state.queue.first;
    }
    return null;
  }
}
