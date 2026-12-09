import 'dart:convert';

class DeviceAudioItem {
  final String uri;
  final String title;
  final String artist;
  final int durationMs;
  final int sizeBytes;
  final String mimeType;
  final String displayName;

  const DeviceAudioItem({
    required this.uri,
    required this.title,
    required this.artist,
    required this.durationMs,
    required this.sizeBytes,
    required this.mimeType,
    required this.displayName,
  });

  bool get isLargeFile => sizeBytes > 50 * 1024 * 1024;

  factory DeviceAudioItem.fromJson(Map<String, dynamic> j) => DeviceAudioItem(
        uri: j['uri'] as String? ?? '',
        title: j['title'] as String? ?? 'Unknown Title',
        artist: j['artist'] as String? ?? 'Local Audio',
        durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
        sizeBytes: (j['sizeBytes'] as num?)?.toInt() ?? 0,
        mimeType: j['mimeType'] as String? ?? 'audio/mpeg',
        displayName: j['displayName'] as String? ?? '',
      );
}

class TrackModel {
  final String trackId;
  final String sha256;
  final String title;
  final String artist;
  final int durationMs;
  final int sizeBytes;
  final String mimeType;
  final String addedByDeviceId;
  final bool hasArtwork;

  const TrackModel({
    required this.trackId,
    required this.sha256,
    required this.title,
    required this.artist,
    required this.durationMs,
    required this.sizeBytes,
    required this.mimeType,
    required this.addedByDeviceId,
    required this.hasArtwork,
  });

  bool get isLargeFile => sizeBytes > 50 * 1024 * 1024;

  factory TrackModel.fromJson(Map<String, dynamic> j) => TrackModel(
        trackId: j['trackId'] as String? ?? '',
        sha256: j['sha256'] as String? ?? '',
        title: j['title'] as String? ?? 'Unknown Title',
        artist: j['artist'] as String? ?? 'Unknown Artist',
        durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
        sizeBytes: (j['sizeBytes'] as num?)?.toInt() ?? 0,
        mimeType: j['mimeType'] as String? ?? 'audio/mpeg',
        addedByDeviceId: j['addedByDeviceId'] as String? ?? '',
        hasArtwork: j['hasArtwork'] as bool? ?? false,
      );
}

class ParticipantModel {
  final String deviceId;
  final String deviceName;
  final String role;
  final bool connected;
  final double rttMs;
  final double clockOffsetMs;
  final double driftMs;
  final double uncertaintyMs;
  final int relayDepth;
  final String? parentDeviceId;
  final int childCount;
  final bool relayCapable;
  final String volumeConsentMode;
  final double maxPermittedVolume;
  final String outputRoute;

  const ParticipantModel({
    required this.deviceId,
    required this.deviceName,
    required this.role,
    required this.connected,
    required this.rttMs,
    required this.clockOffsetMs,
    required this.driftMs,
    required this.uncertaintyMs,
    required this.relayDepth,
    required this.parentDeviceId,
    required this.childCount,
    required this.relayCapable,
    required this.volumeConsentMode,
    required this.maxPermittedVolume,
    required this.outputRoute,
  });

  factory ParticipantModel.fromJson(Map<String, dynamic> j) => ParticipantModel(
        deviceId: j['deviceId'] as String? ?? '',
        deviceName: j['deviceName'] as String? ?? 'Device',
        role: j['role'] as String? ?? 'LISTENER',
        connected: j['connected'] as bool? ?? true,
        rttMs: (j['rttMs'] as num?)?.toDouble() ?? 0.0,
        clockOffsetMs: (j['clockOffsetMs'] as num?)?.toDouble() ?? 0.0,
        driftMs: (j['driftMs'] as num?)?.toDouble() ?? 0.0,
        uncertaintyMs: (j['uncertaintyMs'] as num?)?.toDouble() ?? 0.0,
        relayDepth: (j['relayDepth'] as num?)?.toInt() ?? 0,
        parentDeviceId: j['parentDeviceId'] as String?,
        childCount: (j['childCount'] as num?)?.toInt() ?? 0,
        relayCapable: j['relayCapable'] as bool? ?? false,
        volumeConsentMode: j['volumeConsentMode'] as String? ?? 'NONE',
        maxPermittedVolume: (j['maxPermittedVolume'] as num?)?.toDouble() ?? 1.0,
        outputRoute: j['outputRoute'] as String? ?? 'Speaker',
      );
}

class SessionModel {
  final String sessionId;
  final String sessionName;
  final String sessionPin;
  final int sessionEpoch;
  final int sequenceNumber;
  final String ownerDeviceId;
  final String primaryHostDeviceId;
  final String clockAuthorityDeviceId;
  final String mode;
  final bool allowHostVoting;
  final bool allowSuggestions;
  final bool allowDjReorder;
  final bool relayEnabled;
  final String? currentTrackId;
  final String? nextTrackId;
  final String playbackState;
  final bool shuffle;
  final String repeatMode;
  final List<TrackModel> queue;
  final List<ParticipantModel> participants;

  const SessionModel({
    required this.sessionId,
    required this.sessionName,
    required this.sessionPin,
    required this.sessionEpoch,
    required this.sequenceNumber,
    required this.ownerDeviceId,
    required this.primaryHostDeviceId,
    required this.clockAuthorityDeviceId,
    required this.mode,
    required this.allowHostVoting,
    required this.allowSuggestions,
    required this.allowDjReorder,
    required this.relayEnabled,
    required this.currentTrackId,
    required this.nextTrackId,
    required this.playbackState,
    required this.shuffle,
    required this.repeatMode,
    required this.queue,
    required this.participants,
  });

  TrackModel? get currentTrack {
    if (currentTrackId == null) return null;
    for (final t in queue) {
      if (t.trackId == currentTrackId) return t;
    }
    return null;
  }

  factory SessionModel.fromJson(Map<String, dynamic> j) {
    final policy = (j['policy'] as Map<String, dynamic>?) ?? const {};
    final qList = (j['queue'] as List<dynamic>? ?? const [])
        .map((e) => TrackModel.fromJson(e as Map<String, dynamic>))
        .toList();
    final pList = (j['participants'] as List<dynamic>? ?? const [])
        .map((e) => ParticipantModel.fromJson(e as Map<String, dynamic>))
        .toList();
    return SessionModel(
      sessionId: j['sessionId'] as String? ?? '',
      sessionName: j['sessionName'] as String? ?? 'SyncNada Session',
      sessionPin: j['sessionPin'] as String? ?? '',
      sessionEpoch: (j['sessionEpoch'] as num?)?.toInt() ?? 1,
      sequenceNumber: (j['sequenceNumber'] as num?)?.toInt() ?? 0,
      ownerDeviceId: j['ownerDeviceId'] as String? ?? '',
      primaryHostDeviceId: j['primaryHostDeviceId'] as String? ?? '',
      clockAuthorityDeviceId: j['clockAuthorityDeviceId'] as String? ?? '',
      mode: policy['mode'] as String? ?? 'PARTY',
      allowHostVoting: policy['allowHostVoting'] as bool? ?? true,
      allowSuggestions: policy['allowSuggestions'] as bool? ?? true,
      allowDjReorder: policy['allowDjReorder'] as bool? ?? true,
      relayEnabled: policy['relayEnabled'] as bool? ?? false,
      currentTrackId: j['currentTrackId'] as String?,
      nextTrackId: j['nextTrackId'] as String?,
      playbackState: j['playbackState'] as String? ?? 'STOPPED',
      shuffle: j['shuffle'] as bool? ?? false,
      repeatMode: j['repeatMode'] as String? ?? 'OFF',
      queue: qList,
      participants: pList,
    );
  }
}

class ActiveVoteModel {
  final String requestId;
  final String requesterDeviceId;
  final String requesterName;
  final int acceptCount;
  final int rejectCount;
  final int totalEligible;
  final int expiresAtMs;
  final List<String> eligibleVoterIds;

  const ActiveVoteModel({
    required this.requestId,
    required this.requesterDeviceId,
    required this.requesterName,
    required this.acceptCount,
    required this.rejectCount,
    required this.totalEligible,
    required this.expiresAtMs,
    required this.eligibleVoterIds,
  });

  factory ActiveVoteModel.fromJson(Map<String, dynamic> j) => ActiveVoteModel(
        requestId: j['requestId'] as String? ?? '',
        requesterDeviceId: j['requesterDeviceId'] as String? ?? '',
        requesterName: j['requesterName'] as String? ?? 'Participant',
        acceptCount: (j['acceptCount'] as num?)?.toInt() ?? 0,
        rejectCount: (j['rejectCount'] as num?)?.toInt() ?? 0,
        totalEligible: (j['totalEligible'] as num?)?.toInt() ?? 0,
        expiresAtMs: (j['expiresAtMs'] as num?)?.toInt() ?? 0,
        eligibleVoterIds: (j['eligibleVoterIds'] as List<dynamic>? ?? const [])
            .map((e) => e.toString())
            .toList(),
      );
}

class TelemetryModel {
  final bool isPlaying;
  final int positionMs;
  final int durationMs;
  final double driftMs;
  final double playbackSpeed;
  final int bufferHealthPercent;
  final int hardSeeksCount;

  const TelemetryModel({
    this.isPlaying = false,
    this.positionMs = 0,
    this.durationMs = 0,
    this.driftMs = 0.0,
    this.playbackSpeed = 1.0,
    this.bufferHealthPercent = 100,
    this.hardSeeksCount = 0,
  });

  factory TelemetryModel.fromJson(Map<String, dynamic> j) => TelemetryModel(
        isPlaying: j['isPlaying'] as bool? ?? false,
        positionMs: (j['positionMs'] as num?)?.toInt() ?? 0,
        durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
        driftMs: (j['driftMs'] as num?)?.toDouble() ?? 0.0,
        playbackSpeed: (j['playbackSpeed'] as num?)?.toDouble() ?? 1.0,
        bufferHealthPercent: (j['bufferHealthPercent'] as num?)?.toInt() ?? 100,
        hardSeeksCount: (j['hardSeeksCount'] as num?)?.toInt() ?? 0,
      );
}

class ClockModel {
  final double offsetMs;
  final double uncertaintyMs;
  final double bestRttMs;
  final double medianRttMs;
  final bool locked;

  const ClockModel({
    this.offsetMs = 0.0,
    this.uncertaintyMs = 50.0,
    this.bestRttMs = 0.0,
    this.medianRttMs = 0.0,
    this.locked = false,
  });

  factory ClockModel.fromJson(Map<String, dynamic> j) => ClockModel(
        offsetMs: (j['offsetMs'] as num?)?.toDouble() ?? 0.0,
        uncertaintyMs: (j['uncertaintyMs'] as num?)?.toDouble() ?? 50.0,
        bestRttMs: (j['bestRttMs'] as num?)?.toDouble() ?? 0.0,
        medianRttMs: (j['medianRttMs'] as num?)?.toDouble() ?? 0.0,
        locked: j['locked'] as bool? ?? false,
      );
}

class CalibrationModel {
  final String deviceKey;
  final String displayName;
  final String routeCategory;
  final int calibrationMs;
  final bool isBluetooth;
  final Map<String, int> savedProfiles;

  const CalibrationModel({
    this.deviceKey = 'speaker:default',
    this.displayName = 'Phone Speaker',
    this.routeCategory = 'Speaker',
    this.calibrationMs = 0,
    this.isBluetooth = false,
    this.savedProfiles = const {},
  });

  factory CalibrationModel.fromJson(Map<String, dynamic> j) {
    final rawProfiles = (j['savedProfiles'] as Map<String, dynamic>?) ?? const {};
    final profiles = rawProfiles.map((k, v) => MapEntry(k, (v as num).toInt()));
    return CalibrationModel(
      deviceKey: j['deviceKey'] as String? ?? 'speaker:default',
      displayName: j['displayName'] as String? ?? 'Phone Speaker',
      routeCategory: j['routeCategory'] as String? ?? 'Speaker',
      calibrationMs: (j['calibrationMs'] as num?)?.toInt() ?? 0,
      isBluetooth: j['isBluetooth'] as bool? ?? false,
      savedProfiles: profiles,
    );
  }
}

class VolumeModel {
  final double localVolume;
  final bool remoteControlActive;
  final String? activeControllerDeviceId;
  final String consentMode;
  final double maxPermittedVolume;

  const VolumeModel({
    this.localVolume = 1.0,
    this.remoteControlActive = false,
    this.activeControllerDeviceId,
    this.consentMode = 'NONE',
    this.maxPermittedVolume = 1.0,
  });

  factory VolumeModel.fromJson(Map<String, dynamic> j) => VolumeModel(
        localVolume: (j['localVolume'] as num?)?.toDouble() ?? 1.0,
        remoteControlActive: j['remoteControlActive'] as bool? ?? false,
        activeControllerDeviceId: j['activeControllerDeviceId'] as String?,
        consentMode: j['consentMode'] as String? ?? 'NONE',
        maxPermittedVolume: (j['maxPermittedVolume'] as num?)?.toDouble() ?? 1.0,
      );
}

class NetworkModel {
  final String activeTransport;
  final String? localIpAddress;
  final bool hasInternet;
  final bool wifiNoInternetWarning;
  final bool staApConcurrencySupported;
  final bool wifiDirectSupported;
  final String capabilitySummary;

  const NetworkModel({
    this.activeTransport = 'Unknown',
    this.localIpAddress,
    this.hasInternet = false,
    this.wifiNoInternetWarning = false,
    this.staApConcurrencySupported = false,
    this.wifiDirectSupported = false,
    this.capabilitySummary = '',
  });

  factory NetworkModel.fromJson(Map<String, dynamic> j) => NetworkModel(
        activeTransport: j['activeTransport'] as String? ?? 'Disconnected',
        localIpAddress: j['localIpAddress'] as String?,
        hasInternet: j['hasInternet'] as bool? ?? false,
        wifiNoInternetWarning: j['wifiNoInternetWarning'] as bool? ?? false,
        staApConcurrencySupported: j['staApConcurrencySupported'] as bool? ?? false,
        wifiDirectSupported: j['wifiDirectSupported'] as bool? ?? false,
        capabilitySummary: j['capabilitySummary'] as String? ?? '',
      );
}

class DiscoveredSessionModel {
  final String serviceName;
  final String sessionName;
  final String hostIp;
  final int wsPort;
  final int httpPort;
  final String mode;
  final String hostDeviceName;
  final String peerRole;
  final bool openJoin;

  const DiscoveredSessionModel({
    required this.serviceName,
    required this.sessionName,
    required this.hostIp,
    required this.wsPort,
    required this.httpPort,
    required this.mode,
    required this.hostDeviceName,
    this.peerRole = 'HOST',
    this.openJoin = true,
  });

  factory DiscoveredSessionModel.fromJson(Map<String, dynamic> j) => DiscoveredSessionModel(
        serviceName: j['serviceName'] as String? ?? '',
        sessionName: j['sessionName'] as String? ?? 'SyncNada',
        hostIp: j['hostIp'] as String? ?? '',
        wsPort: (j['wsPort'] as num?)?.toInt() ?? 8765,
        httpPort: (j['httpPort'] as num?)?.toInt() ?? 8766,
        mode: j['mode'] as String? ?? 'PARTY',
        hostDeviceName: j['hostDeviceName'] as String? ?? 'Host',
        peerRole: j['peerRole'] as String? ?? 'HOST',
        openJoin: j['openJoin'] as bool? ?? true,
      );
}

class RecentSessionModel {
  final String sessionName;
  final String hostIp;
  final int wsPort;
  final int httpPort;
  final String pin;

  const RecentSessionModel({
    required this.sessionName,
    required this.hostIp,
    required this.wsPort,
    required this.httpPort,
    required this.pin,
  });

  factory RecentSessionModel.fromJson(Map<String, dynamic> j) => RecentSessionModel(
        sessionName: j['sessionName'] as String? ?? 'Session',
        hostIp: j['hostIp'] as String? ?? '',
        wsPort: (j['wsPort'] as num?)?.toInt() ?? 8765,
        httpPort: (j['httpPort'] as num?)?.toInt() ?? 8766,
        pin: j['pin'] as String? ?? '',
      );
}

class DownloadProgressModel {
  final String sha256;
  final int percent;
  final bool completed;
  final String? error;

  const DownloadProgressModel({
    required this.sha256,
    required this.percent,
    required this.completed,
    this.error,
  });

  factory DownloadProgressModel.fromJson(Map<String, dynamic> j) => DownloadProgressModel(
        sha256: j['sha256'] as String? ?? '',
        percent: (j['percent'] as num?)?.toInt() ?? 0,
        completed: j['completed'] as bool? ?? false,
        error: j['error'] as String?,
      );
}

class SyncNadaAppState {
  final String deviceId;
  final String deviceName;
  final bool isCoordinator;
  final bool isRelayActive;
  final String connectionStatus;
  final String hostIp;
  final int wsPort;
  final int httpPort;
  final String? notice;
  final String? qrPayload;
  final String? artworkBase64;
  final SessionModel? session;
  final ActiveVoteModel? activeVote;
  final TelemetryModel telemetry;
  final ClockModel clock;
  final CalibrationModel calibration;
  final VolumeModel volume;
  final NetworkModel network;
  final List<DiscoveredSessionModel> discoveredSessions;
  final List<DownloadProgressModel> downloads;
  final List<RecentSessionModel> recentSessions;
  final List<String> eventLog;

  const SyncNadaAppState({
    this.deviceId = '',
    this.deviceName = 'Android Phone',
    this.isCoordinator = false,
    this.isRelayActive = false,
    this.connectionStatus = 'Idle',
    this.hostIp = '',
    this.wsPort = 8765,
    this.httpPort = 8766,
    this.notice,
    this.qrPayload,
    this.artworkBase64,
    this.session,
    this.activeVote,
    this.telemetry = const TelemetryModel(),
    this.clock = const ClockModel(),
    this.calibration = const CalibrationModel(),
    this.volume = const VolumeModel(),
    this.network = const NetworkModel(),
    this.discoveredSessions = const [],
    this.downloads = const [],
    this.recentSessions = const [],
    this.eventLog = const [],
  });

  String get myRole {
    final s = session;
    if (s == null) return 'LISTENER';
    for (final p in s.participants) {
      if (p.deviceId == deviceId) return p.role;
    }
    return 'LISTENER';
  }

  bool get canControlPlayback => const {'OWNER', 'PRIMARY_HOST', 'CO_HOST', 'DJ'}.contains(myRole);

  factory SyncNadaAppState.fromJsonString(String raw) {
    final j = jsonDecode(raw) as Map<String, dynamic>;
    return SyncNadaAppState(
      deviceId: j['deviceId'] as String? ?? '',
      deviceName: j['deviceName'] as String? ?? 'Android Phone',
      isCoordinator: j['isCoordinator'] as bool? ?? false,
      isRelayActive: j['isRelayActive'] as bool? ?? false,
      connectionStatus: j['connectionStatus'] as String? ?? 'Idle',
      hostIp: j['hostIp'] as String? ?? '',
      wsPort: (j['wsPort'] as num?)?.toInt() ?? 8765,
      httpPort: (j['httpPort'] as num?)?.toInt() ?? 8766,
      notice: j['notice'] as String?,
      qrPayload: j['qrPayload'] as String?,
      artworkBase64: j['artworkBase64'] as String?,
      session: j['session'] != null ? SessionModel.fromJson(j['session'] as Map<String, dynamic>) : null,
      activeVote: j['activeVote'] != null ? ActiveVoteModel.fromJson(j['activeVote'] as Map<String, dynamic>) : null,
      telemetry: j['telemetry'] != null ? TelemetryModel.fromJson(j['telemetry'] as Map<String, dynamic>) : const TelemetryModel(),
      clock: j['clock'] != null ? ClockModel.fromJson(j['clock'] as Map<String, dynamic>) : const ClockModel(),
      calibration: j['calibration'] != null ? CalibrationModel.fromJson(j['calibration'] as Map<String, dynamic>) : const CalibrationModel(),
      volume: j['volume'] != null ? VolumeModel.fromJson(j['volume'] as Map<String, dynamic>) : const VolumeModel(),
      network: j['network'] != null ? NetworkModel.fromJson(j['network'] as Map<String, dynamic>) : const NetworkModel(),
      discoveredSessions: (j['discoveredSessions'] as List<dynamic>? ?? const [])
          .map((e) => DiscoveredSessionModel.fromJson(e as Map<String, dynamic>))
          .toList(),
      downloads: (j['downloads'] as List<dynamic>? ?? const [])
          .map((e) => DownloadProgressModel.fromJson(e as Map<String, dynamic>))
          .toList(),
      recentSessions: (j['recentSessions'] as List<dynamic>? ?? const [])
          .map((e) => RecentSessionModel.fromJson(e as Map<String, dynamic>))
          .toList(),
      eventLog: (j['eventLog'] as List<dynamic>? ?? const []).map((e) => e.toString()).toList(),
    );
  }
}
