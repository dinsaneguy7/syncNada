import 'dart:convert';
import 'package:syncplay_core/syncplay_core.dart';

class DeviceSong {
  final String uri;
  final String title;
  final String artist;
  final int durationMs;
  final int sizeBytes;
  final String mimeType;
  final String displayName;

  const DeviceSong({
    required this.uri,
    required this.title,
    required this.artist,
    required this.durationMs,
    required this.sizeBytes,
    required this.mimeType,
    required this.displayName,
  });

  bool get isLargeFile => sizeBytes > 50 * 1024 * 1024;

  Map<String, Object?> toNativeMap() => {
        'uri': uri,
        'title': title,
        'artist': artist,
        'durationMs': durationMs,
        'sizeBytes': sizeBytes,
      };

  factory DeviceSong.fromJson(Map<String, dynamic> j) => DeviceSong(
        uri: j['uri'] as String? ?? '',
        title: j['title'] as String? ?? 'Unknown Track',
        artist: j['artist'] as String? ?? 'Local Audio',
        durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
        sizeBytes: (j['sizeBytes'] as num?)?.toInt() ?? 0,
        mimeType: j['mimeType'] as String? ?? 'audio/mpeg',
        displayName: j['displayName'] as String? ?? '',
      );
}

class NearbySessionItem {
  final String source;
  final String sessionName;
  final String hostName;
  final String hostIp;
  final int wsPort;
  final int httpPort;
  final String? hotspotSsid;
  final String? hotspotPass;

  const NearbySessionItem({
    required this.source,
    required this.sessionName,
    required this.hostName,
    required this.hostIp,
    required this.wsPort,
    required this.httpPort,
    this.hotspotSsid,
    this.hotspotPass,
  });

  factory NearbySessionItem.fromJson(Map<String, dynamic> j) =>
      NearbySessionItem(
        source: j['source'] as String? ?? 'lan',
        sessionName: j['sessionName'] as String? ?? 'SyncPlay Session',
        hostName: j['hostName'] as String? ?? 'Host',
        hostIp: j['hostIp'] as String? ?? '',
        wsPort: (j['wsPort'] as num?)?.toInt() ?? 8765,
        httpPort: (j['httpPort'] as num?)?.toInt() ?? 8766,
        hotspotSsid: j['hotspotSsid'] as String?,
        hotspotPass: j['hotspotPass'] as String?,
      );
}

class SyncPlayState {
  final String deviceId;
  final String deviceName;
  final bool inSession;
  final bool isHost;
  final String sessionId;
  final String sessionName;
  final SessionRole myRole;
  final bool poolMode;
  final double sessionVolume;
  final double myVolume;
  final PlaybackStatus playbackStatus;
  final String? currentTrackId;
  final bool shuffle;
  final RepeatMode repeatMode;
  final String? notice;
  final String? artworkBase64;
  final int positionMs;
  final int durationMs;
  final double driftMs;
  final int bufferHealthPercent;
  final int hardSeeksCount;
  final double clockOffsetMs;
  final double bestRttMs;
  final double uncertaintyMs;
  final bool clockLocked;
  final String outputDevice;
  final String outputCategory;
  final int earphoneDelayMs;
  final bool isBluetooth;
  final String transportLabel;
  final String? localIp;
  final bool staApSupported;
  final bool nearbyAvailable;
  final List<SessionTrack> queue;
  final List<SessionPeer> peers;
  final List<NearbySessionItem> nearbySessions;
  final Map<String, int> downloads;
  final List<String> logs;

  const SyncPlayState({
    this.deviceId = '',
    this.deviceName = 'Android Phone',
    this.inSession = false,
    this.isHost = false,
    this.sessionId = '',
    this.sessionName = '',
    this.myRole = SessionRole.host,
    this.poolMode = false,
    this.sessionVolume = 1.0,
    this.myVolume = 1.0,
    this.playbackStatus = PlaybackStatus.stopped,
    this.currentTrackId,
    this.shuffle = false,
    this.repeatMode = RepeatMode.off,
    this.notice,
    this.artworkBase64,
    this.positionMs = 0,
    this.durationMs = 0,
    this.driftMs = 0.0,
    this.bufferHealthPercent = 100,
    this.hardSeeksCount = 0,
    this.clockOffsetMs = 0.0,
    this.bestRttMs = 0.0,
    this.uncertaintyMs = 0.0,
    this.clockLocked = false,
    this.outputDevice = 'Phone Speaker',
    this.outputCategory = 'Speaker',
    this.earphoneDelayMs = 0,
    this.isBluetooth = false,
    this.transportLabel = 'Offline',
    this.localIp,
    this.staApSupported = false,
    this.nearbyAvailable = false,
    this.queue = const [],
    this.peers = const [],
    this.nearbySessions = const [],
    this.downloads = const {},
    this.logs = const [],
  });

  SessionTrack? get currentTrack {
    if (currentTrackId == null) return null;
    for (final t in queue) {
      if (t.trackId == currentTrackId) return t;
    }
    return null;
  }

  PermissionDecision can(PermissionAction action) {
    if (!inSession) return const PermissionDecision.allow();
    return PermissionPolicy.evaluate(
      role: myRole,
      action: action,
      poolMode: poolMode,
    );
  }

  SyncPlayState withArtwork(String? art) => SyncPlayState(
        deviceId: deviceId,
        deviceName: deviceName,
        inSession: inSession,
        isHost: isHost,
        sessionId: sessionId,
        sessionName: sessionName,
        myRole: myRole,
        poolMode: poolMode,
        sessionVolume: sessionVolume,
        myVolume: myVolume,
        playbackStatus: playbackStatus,
        currentTrackId: currentTrackId,
        shuffle: shuffle,
        repeatMode: repeatMode,
        notice: notice,
        artworkBase64: art,
        positionMs: positionMs,
        durationMs: durationMs,
        driftMs: driftMs,
        bufferHealthPercent: bufferHealthPercent,
        hardSeeksCount: hardSeeksCount,
        clockOffsetMs: clockOffsetMs,
        bestRttMs: bestRttMs,
        uncertaintyMs: uncertaintyMs,
        clockLocked: clockLocked,
        outputDevice: outputDevice,
        outputCategory: outputCategory,
        earphoneDelayMs: earphoneDelayMs,
        isBluetooth: isBluetooth,
        transportLabel: transportLabel,
        localIp: localIp,
        staApSupported: staApSupported,
        nearbyAvailable: nearbyAvailable,
        queue: queue,
        peers: peers,
        nearbySessions: nearbySessions,
        downloads: downloads,
        logs: logs,
      );

  factory SyncPlayState.fromJsonString(String raw) {
    final j = jsonDecode(raw) as Map<String, dynamic>;
    final dlRaw = (j['downloads'] as Map<String, dynamic>?) ?? const {};
    return SyncPlayState(
      deviceId: j['deviceId'] as String? ?? '',
      deviceName: j['deviceName'] as String? ?? 'Phone',
      inSession: j['inSession'] as bool? ?? false,
      isHost: j['isHost'] as bool? ?? false,
      sessionId: j['sessionId'] as String? ?? '',
      sessionName: j['sessionName'] as String? ?? '',
      myRole: SessionRole.fromWire(j['myRole'] as String?),
      poolMode: j['poolMode'] as bool? ?? false,
      sessionVolume: (j['sessionVolume'] as num?)?.toDouble() ?? 1.0,
      myVolume: (j['myVolume'] as num?)?.toDouble() ?? 1.0,
      playbackStatus: PlaybackStatus.fromWire(j['playbackStatus'] as String?),
      currentTrackId: j['currentTrackId'] as String?,
      shuffle: j['shuffle'] as bool? ?? false,
      repeatMode: RepeatMode.fromWire(j['repeatMode'] as String?),
      notice: j['notice'] as String?,
      artworkBase64: j['artworkBase64'] as String?,
      positionMs: (j['positionMs'] as num?)?.toInt() ?? 0,
      durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
      driftMs: (j['driftMs'] as num?)?.toDouble() ?? 0.0,
      bufferHealthPercent: (j['bufferHealthPercent'] as num?)?.toInt() ?? 100,
      hardSeeksCount: (j['hardSeeksCount'] as num?)?.toInt() ?? 0,
      clockOffsetMs: (j['clockOffsetMs'] as num?)?.toDouble() ?? 0.0,
      bestRttMs: (j['bestRttMs'] as num?)?.toDouble() ?? 0.0,
      uncertaintyMs: (j['uncertaintyMs'] as num?)?.toDouble() ?? 0.0,
      clockLocked: j['clockLocked'] as bool? ?? false,
      outputDevice: j['outputDevice'] as String? ?? 'Phone Speaker',
      outputCategory: j['outputCategory'] as String? ?? 'Speaker',
      earphoneDelayMs: (j['earphoneDelayMs'] as num?)?.toInt() ?? 0,
      isBluetooth: j['isBluetooth'] as bool? ?? false,
      transportLabel: j['transportLabel'] as String? ?? 'Offline',
      localIp: j['localIp'] as String?,
      staApSupported: j['staApSupported'] as bool? ?? false,
      nearbyAvailable: j['nearbyAvailable'] as bool? ?? false,
      queue: (j['queue'] as List<dynamic>? ?? const [])
          .map((e) => SessionTrack.fromJson(e as Map<String, dynamic>))
          .toList(),
      peers: (j['peers'] as List<dynamic>? ?? const [])
          .map((e) => SessionPeer.fromJson(e as Map<String, dynamic>))
          .toList(),
      nearbySessions: (j['nearbySessions'] as List<dynamic>? ?? const [])
          .map((e) => NearbySessionItem.fromJson(e as Map<String, dynamic>))
          .toList(),
      downloads: dlRaw.map((k, v) => MapEntry(k, (v as num).toInt())),
      logs: (j['logs'] as List<dynamic>? ?? const [])
          .map((e) => e.toString())
          .toList(),
    );
  }
}
