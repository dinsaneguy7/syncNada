enum SessionRole {
  host,
  coHost,
  dj,
  listener;

  static SessionRole fromWire(String? raw) => switch (raw) {
        'host' => SessionRole.host,
        'co_host' => SessionRole.coHost,
        'dj' => SessionRole.dj,
        _ => SessionRole.listener,
      };
}

enum PermissionAction {
  addSong,
  playPause,
  skipTrack,
  seek,
  reorderQueue,
  setSessionVolume,
  toggleDj,
  togglePoolMode,
  removePeer,
  transferHost,
  endSession,
}

class PermissionDecision {
  final bool allowed;
  final String? lockReason;

  const PermissionDecision.allow()
      : allowed = true,
        lockReason = null;

  const PermissionDecision.deny(this.lockReason) : allowed = false;
}

class PermissionPolicy {
  const PermissionPolicy._();

  static PermissionDecision evaluate({
    required SessionRole role,
    required PermissionAction action,
    required bool poolMode,
  }) {
    switch (action) {
      case PermissionAction.addSong:
        if (role == SessionRole.host ||
            role == SessionRole.coHost ||
            role == SessionRole.dj) {
          return const PermissionDecision.allow();
        }
        if (poolMode) {
          return const PermissionDecision.allow();
        }
        return const PermissionDecision.deny(
          'Only host, DJs, or Pool mode can add songs',
        );

      case PermissionAction.playPause:
      case PermissionAction.skipTrack:
      case PermissionAction.seek:
      case PermissionAction.reorderQueue:
        if (role == SessionRole.host ||
            role == SessionRole.coHost ||
            role == SessionRole.dj) {
          return const PermissionDecision.allow();
        }
        return const PermissionDecision.deny(
          'Only the host and DJs can skip or control songs',
        );

      case PermissionAction.setSessionVolume:
        if (role == SessionRole.host ||
            role == SessionRole.coHost ||
            role == SessionRole.dj) {
          return const PermissionDecision.allow();
        }
        return const PermissionDecision.deny(
          'Only the host and DJs can move Everyone volume',
        );

      case PermissionAction.toggleDj:
      case PermissionAction.togglePoolMode:
      case PermissionAction.removePeer:
        if (role == SessionRole.host || role == SessionRole.coHost) {
          return const PermissionDecision.allow();
        }
        return const PermissionDecision.deny(
          'Only the host or co-host can manage people',
        );

      case PermissionAction.transferHost:
      case PermissionAction.endSession:
        if (role == SessionRole.host) {
          return const PermissionDecision.allow();
        }
        return const PermissionDecision.deny(
          'Only the host can transfer ownership or end session',
        );
    }
  }

  /// Clamps incoming session volume so it never exceeds the device's own volume.
  static double effectiveAppGain({
    required double sessionVolume,
    required double deviceLocalVolume,
  }) {
    final safeSession = sessionVolume.clamp(0.0, 1.0);
    final safeLocal = deviceLocalVolume.clamp(0.0, 1.0);
    return safeSession < safeLocal ? safeSession : safeLocal;
  }
}
