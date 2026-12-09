import 'dart:async';
import 'dart:convert';
import 'package:flutter/services.dart';
import '../models/sync_state.dart';

abstract class SyncBridge {
  Stream<SyncNadaAppState> get stateStream;
  Future<SyncNadaAppState> getState();
  Future<void> requestPermissions();
  Future<bool> isIgnoringBatteryOptimizations();
  Future<void> openBatteryOptimizationSettings();
  Future<void> setDeviceName(String name);
  Future<String?> createSession({
    required String sessionName,
    required String mode,
    bool? allowHostVoting,
    bool? allowSuggestions,
    bool? relayEnabled,
    bool? requirePinForNearby,
  });
  Future<void> joinSession({
    required String hostIp,
    required int wsPort,
    required int httpPort,
    required String pin,
    String? token,
    bool openJoin = false,
  });
  Future<void> leaveSession();
  Future<void> startDiscovery();
  Future<void> stopDiscovery();
  Future<List<DeviceAudioItem>> scanDeviceMusic();
  Future<String?> queueAudioUris(List<String> uris);
  Future<String?> pickAudioFiles();
  Future<String?> scanQrCode();
  Future<void> selectTrack(String trackId);
  Future<void> togglePlayPause();
  Future<void> nextTrack();
  Future<void> previousTrack();
  Future<void> seekTo(int positionMs);
  Future<void> setShuffle(bool enabled);
  Future<void> cycleRepeatMode();
  Future<void> reorderQueue(int oldIndex, int newIndex);
  Future<void> requestBecomeHost();
  Future<void> castHostVote(bool accept);
  Future<void> assignRole(String targetDeviceId, String role);
  Future<void> kickDevice(String targetDeviceId);
  Future<void> setVolumeConsent({
    required String mode,
    required double maxPermittedVolume,
    String? controllerDeviceId,
  });
  Future<void> takeBackVolumeControl();
  Future<void> setLocalOutputVolume(double volume);
  Future<void> sendRemoteVolume(String targetDeviceId, double volume);
  Future<void> setCalibrationOffset(int offsetMs);
  Future<void> setClickTrackEnabled(bool enabled);
  Future<bool> enableRelayMode();
  Future<void> clearNotice();
}

class MethodChannelSyncBridge implements SyncBridge {
  static const _methods = MethodChannel('com.syncnada.app/methods');
  static const _events = EventChannel('com.syncnada.app/events');

  late final Stream<SyncNadaAppState> _stream = _events
      .receiveBroadcastStream()
      .map((event) => SyncNadaAppState.fromJsonString(event as String))
      .asBroadcastStream();

  @override
  Stream<SyncNadaAppState> get stateStream => _stream;

  @override
  Future<SyncNadaAppState> getState() async {
    final raw = await _methods.invokeMethod<String>('getState');
    if (raw == null || raw.isEmpty) return const SyncNadaAppState();
    return SyncNadaAppState.fromJsonString(raw);
  }

  @override
  Future<void> requestPermissions() => _methods.invokeMethod('requestPermissions');

  @override
  Future<bool> isIgnoringBatteryOptimizations() async =>
      (await _methods.invokeMethod<bool>('isIgnoringBatteryOptimizations')) ?? false;

  @override
  Future<void> openBatteryOptimizationSettings() =>
      _methods.invokeMethod('openBatteryOptimizationSettings');

  @override
  Future<void> setDeviceName(String name) =>
      _methods.invokeMethod('setDeviceName', {'name': name});

  @override
  Future<String?> createSession({
    required String sessionName,
    required String mode,
    bool? allowHostVoting,
    bool? allowSuggestions,
    bool? relayEnabled,
    bool? requirePinForNearby,
  }) =>
      _methods.invokeMethod<String>('createSession', {
        'sessionName': sessionName,
        'mode': mode,
        if (allowHostVoting != null) 'allowHostVoting': allowHostVoting,
        if (allowSuggestions != null) 'allowSuggestions': allowSuggestions,
        if (relayEnabled != null) 'relayEnabled': relayEnabled,
        if (requirePinForNearby != null) 'requirePinForNearby': requirePinForNearby,
      });

  @override
  Future<void> joinSession({
    required String hostIp,
    required int wsPort,
    required int httpPort,
    required String pin,
    String? token,
    bool openJoin = false,
  }) =>
      _methods.invokeMethod('joinSession', {
        'hostIp': hostIp,
        'wsPort': wsPort,
        'httpPort': httpPort,
        'pin': pin,
        if (token != null) 'token': token,
        'openJoin': openJoin,
      });

  @override
  Future<void> leaveSession() => _methods.invokeMethod('leaveSession');

  @override
  Future<void> startDiscovery() => _methods.invokeMethod('startDiscovery');

  @override
  Future<void> stopDiscovery() => _methods.invokeMethod('stopDiscovery');

  @override
  Future<List<DeviceAudioItem>> scanDeviceMusic() async {
    final raw = await _methods.invokeMethod<String>('scanDeviceMusic');
    if (raw == null || raw.isEmpty) return const [];
    final list = jsonDecode(raw) as List<dynamic>;
    return list.map((e) => DeviceAudioItem.fromJson(e as Map<String, dynamic>)).toList();
  }

  @override
  Future<String?> queueAudioUris(List<String> uris) =>
      _methods.invokeMethod<String>('queueAudioUris', {'uris': uris});

  @override
  Future<String?> pickAudioFiles() => _methods.invokeMethod<String>('pickAudioFiles');

  @override
  Future<String?> scanQrCode() => _methods.invokeMethod<String>('scanQrCode');

  @override
  Future<void> selectTrack(String trackId) =>
      _methods.invokeMethod('selectTrack', {'trackId': trackId});

  @override
  Future<void> togglePlayPause() => _methods.invokeMethod('togglePlayPause');

  @override
  Future<void> nextTrack() => _methods.invokeMethod('nextTrack');

  @override
  Future<void> previousTrack() => _methods.invokeMethod('previousTrack');

  @override
  Future<void> seekTo(int positionMs) =>
      _methods.invokeMethod('seekTo', {'positionMs': positionMs});

  @override
  Future<void> setShuffle(bool enabled) =>
      _methods.invokeMethod('setShuffle', {'enabled': enabled});

  @override
  Future<void> cycleRepeatMode() => _methods.invokeMethod('cycleRepeatMode');

  @override
  Future<void> reorderQueue(int oldIndex, int newIndex) =>
      _methods.invokeMethod('reorderQueue', {'oldIndex': oldIndex, 'newIndex': newIndex});

  @override
  Future<void> requestBecomeHost() => _methods.invokeMethod('requestBecomeHost');

  @override
  Future<void> castHostVote(bool accept) =>
      _methods.invokeMethod('castHostVote', {'accept': accept});

  @override
  Future<void> assignRole(String targetDeviceId, String role) =>
      _methods.invokeMethod('assignRole', {'targetDeviceId': targetDeviceId, 'role': role});

  @override
  Future<void> kickDevice(String targetDeviceId) =>
      _methods.invokeMethod('kickDevice', {'targetDeviceId': targetDeviceId});

  @override
  Future<void> setVolumeConsent({
    required String mode,
    required double maxPermittedVolume,
    String? controllerDeviceId,
  }) =>
      _methods.invokeMethod('setVolumeConsent', {
        'mode': mode,
        'maxPermittedVolume': maxPermittedVolume,
        if (controllerDeviceId != null) 'controllerDeviceId': controllerDeviceId,
      });

  @override
  Future<void> takeBackVolumeControl() => _methods.invokeMethod('takeBackVolumeControl');

  @override
  Future<void> setLocalOutputVolume(double volume) =>
      _methods.invokeMethod('setLocalOutputVolume', {'volume': volume});

  @override
  Future<void> sendRemoteVolume(String targetDeviceId, double volume) =>
      _methods.invokeMethod('sendRemoteVolume', {'targetDeviceId': targetDeviceId, 'volume': volume});

  @override
  Future<void> setCalibrationOffset(int offsetMs) =>
      _methods.invokeMethod('setCalibrationOffset', {'offsetMs': offsetMs});

  @override
  Future<void> setClickTrackEnabled(bool enabled) =>
      _methods.invokeMethod('setClickTrackEnabled', {'enabled': enabled});

  @override
  Future<bool> enableRelayMode() async =>
      (await _methods.invokeMethod<bool>('enableRelayMode')) ?? false;

  @override
  Future<void> clearNotice() => _methods.invokeMethod('clearNotice');
}
