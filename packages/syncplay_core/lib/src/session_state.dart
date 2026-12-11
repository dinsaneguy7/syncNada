import 'permissions.dart';

enum PlaybackStatus {
  stopped,
  playing,
  paused;

  static PlaybackStatus fromWire(String? raw) => switch (raw) {
        'playing' => PlaybackStatus.playing,
        'paused' => PlaybackStatus.paused,
        _ => PlaybackStatus.stopped,
      };
}

enum RepeatMode {
  off,
  all,
  one;

  static RepeatMode fromWire(String? raw) => switch (raw) {
        'all' => RepeatMode.all,
        'one' => RepeatMode.one,
        _ => RepeatMode.off,
      };
}

class SessionTrack {
  final String trackId;
  final String sha256;
  final String title;
  final String artist;
  final int durationMs;
  final int sizeBytes;
  final String addedById;

  const SessionTrack({
    required this.trackId,
    required this.sha256,
    required this.title,
    required this.artist,
    required this.durationMs,
    required this.sizeBytes,
    required this.addedById,
  });

  bool get isLargeFile => sizeBytes > 50 * 1024 * 1024;

  Map<String, Object?> toJson() => {
        'trackId': trackId,
        'sha256': sha256,
        'title': title,
        'artist': artist,
        'durationMs': durationMs,
        'sizeBytes': sizeBytes,
        'addedById': addedById,
      };

  factory SessionTrack.fromJson(Map<String, dynamic> j) => SessionTrack(
        trackId: j['trackId'] as String? ?? '',
        sha256: j['sha256'] as String? ?? '',
        title: j['title'] as String? ?? 'Unknown Title',
        artist: j['artist'] as String? ?? 'Unknown Artist',
        durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
        sizeBytes: (j['sizeBytes'] as num?)?.toInt() ?? 0,
        addedById: j['addedById'] as String? ?? '',
      );
}

class SessionPeer {
  final String deviceId;
  final String name;
  final SessionRole role;
  final bool connected;
  final int treeDepth;
  final String? parentId;
  final double rttMs;
  final double driftMs;

  const SessionPeer({
    required this.deviceId,
    required this.name,
    required this.role,
    this.connected = true,
    this.treeDepth = 0,
    this.parentId,
    this.rttMs = 0.0,
    this.driftMs = 0.0,
  });

  SessionPeer copyWith({
    SessionRole? role,
    bool? connected,
    int? treeDepth,
    String? parentId,
    double? rttMs,
    double? driftMs,
  }) =>
      SessionPeer(
        deviceId: deviceId,
        name: name,
        role: role ?? this.role,
        connected: connected ?? this.connected,
        treeDepth: treeDepth ?? this.treeDepth,
        parentId: parentId ?? this.parentId,
        rttMs: rttMs ?? this.rttMs,
        driftMs: driftMs ?? this.driftMs,
      );

  Map<String, Object?> toJson() => {
        'deviceId': deviceId,
        'name': name,
        'role': role.name,
        'connected': connected,
        'treeDepth': treeDepth,
        'parentId': parentId,
        'rttMs': rttMs,
        'driftMs': driftMs,
      };

  factory SessionPeer.fromJson(Map<String, dynamic> j) => SessionPeer(
        deviceId: j['deviceId'] as String? ?? '',
        name: j['name'] as String? ?? 'Phone',
        role: SessionRole.fromWire(j['role'] as String?),
        connected: j['connected'] as bool? ?? true,
        treeDepth: (j['treeDepth'] as num?)?.toInt() ?? 0,
        parentId: j['parentId'] as String?,
        rttMs: (j['rttMs'] as num?)?.toDouble() ?? 0.0,
        driftMs: (j['driftMs'] as num?)?.toDouble() ?? 0.0,
      );
}

class SessionState {
  final String sessionId;
  final String sessionName;
  final String hostDeviceId;
  final int epoch;
  final int sequenceNumber;
  final bool poolMode;
  final double sessionVolume;
  final PlaybackStatus status;
  final String? currentTrackId;
  final int anchorHostTimeNanos;
  final int anchorTrackPositionMs;
  final bool shuffle;
  final RepeatMode repeatMode;
  final List<SessionTrack> queue;
  final List<SessionPeer> peers;

  const SessionState({
    required this.sessionId,
    required this.sessionName,
    required this.hostDeviceId,
    this.epoch = 1,
    this.sequenceNumber = 0,
    this.poolMode = false,
    this.sessionVolume = 1.0,
    this.status = PlaybackStatus.stopped,
    this.currentTrackId,
    this.anchorHostTimeNanos = 0,
    this.anchorTrackPositionMs = 0,
    this.shuffle = false,
    this.repeatMode = RepeatMode.off,
    this.queue = const [],
    this.peers = const [],
  });

  SessionTrack? get currentTrack {
    if (currentTrackId == null) return null;
    for (final t in queue) {
      if (t.trackId == currentTrackId) return t;
    }
    return null;
  }

  SessionRole roleFor(String deviceId) {
    for (final p in peers) {
      if (p.deviceId == deviceId) return p.role;
    }
    return SessionRole.listener;
  }

  SessionState copyWith({
    int? epoch,
    int? sequenceNumber,
    String? hostDeviceId,
    bool? poolMode,
    double? sessionVolume,
    PlaybackStatus? status,
    String? currentTrackId,
    bool clearCurrentTrack = false,
    int? anchorHostTimeNanos,
    int? anchorTrackPositionMs,
    bool? shuffle,
    RepeatMode? repeatMode,
    List<SessionTrack>? queue,
    List<SessionPeer>? peers,
  }) =>
      SessionState(
        sessionId: sessionId,
        sessionName: sessionName,
        hostDeviceId: hostDeviceId ?? this.hostDeviceId,
        epoch: epoch ?? this.epoch,
        sequenceNumber: sequenceNumber ?? this.sequenceNumber,
        poolMode: poolMode ?? this.poolMode,
        sessionVolume: sessionVolume ?? this.sessionVolume,
        status: status ?? this.status,
        currentTrackId:
            clearCurrentTrack ? null : (currentTrackId ?? this.currentTrackId),
        anchorHostTimeNanos: anchorHostTimeNanos ?? this.anchorHostTimeNanos,
        anchorTrackPositionMs:
            anchorTrackPositionMs ?? this.anchorTrackPositionMs,
        shuffle: shuffle ?? this.shuffle,
        repeatMode: repeatMode ?? this.repeatMode,
        queue: queue ?? this.queue,
        peers: peers ?? this.peers,
      );

  Map<String, Object?> toJson() => {
        'sessionId': sessionId,
        'sessionName': sessionName,
        'hostDeviceId': hostDeviceId,
        'epoch': epoch,
        'sequenceNumber': sequenceNumber,
        'poolMode': poolMode,
        'sessionVolume': sessionVolume,
        'status': status.name,
        'currentTrackId': currentTrackId,
        'anchorHostTimeNanos': anchorHostTimeNanos,
        'anchorTrackPositionMs': anchorTrackPositionMs,
        'shuffle': shuffle,
        'repeatMode': repeatMode.name,
        'queue': queue.map((t) => t.toJson()).toList(),
        'peers': peers.map((p) => p.toJson()).toList(),
      };

  factory SessionState.fromJson(Map<String, dynamic> j) => SessionState(
        sessionId: j['sessionId'] as String? ?? '',
        sessionName: j['sessionName'] as String? ?? 'SyncPlay Session',
        hostDeviceId: j['hostDeviceId'] as String? ?? '',
        epoch: (j['epoch'] as num?)?.toInt() ?? 1,
        sequenceNumber: (j['sequenceNumber'] as num?)?.toInt() ?? 0,
        poolMode: j['poolMode'] as bool? ?? false,
        sessionVolume: (j['sessionVolume'] as num?)?.toDouble() ?? 1.0,
        status: PlaybackStatus.fromWire(j['status'] as String?),
        currentTrackId: j['currentTrackId'] as String?,
        anchorHostTimeNanos:
            (j['anchorHostTimeNanos'] as num?)?.toInt() ?? 0,
        anchorTrackPositionMs:
            (j['anchorTrackPositionMs'] as num?)?.toInt() ?? 0,
        shuffle: j['shuffle'] as bool? ?? false,
        repeatMode: RepeatMode.fromWire(j['repeatMode'] as String?),
        queue: (j['queue'] as List<dynamic>? ?? const [])
            .map((e) => SessionTrack.fromJson(e as Map<String, dynamic>))
            .toList(),
        peers: (j['peers'] as List<dynamic>? ?? const [])
            .map((e) => SessionPeer.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}

/// Rejects stale epochs, duplicate messages, and out-of-order sequences.
class CommandFence {
  final String sessionId;
  int _epoch = 1;
  int _lastSeq = 0;

  CommandFence(this.sessionId);

  int get epoch => _epoch;
  int get lastSequence => _lastSeq;

  void reset({required int epoch, required int sequence}) {
    _epoch = epoch;
    _lastSeq = sequence;
  }

  bool accept({
    required String msgSessionId,
    required int epoch,
    required int sequenceNumber,
  }) {
    if (msgSessionId != sessionId) return false;
    if (epoch < _epoch) return false;
    if (epoch == _epoch && sequenceNumber <= _lastSeq) return false;
    _epoch = epoch;
    _lastSeq = sequenceNumber;
    return true;
  }
}
