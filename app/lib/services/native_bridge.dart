import 'dart:async';
import 'dart:convert';
import 'package:flutter/services.dart';
import '../models/player_models.dart';

abstract class SyncPlayBridge {
  Stream<SyncPlayState> get stateStream;
  Future<SyncPlayState> getState();
  Future<void> requestPermissions();
  Future<bool> isBatteryOptimizationIgnored();
  Future<void> openBatteryOptimization();
  Future<bool> hasAudioPermission();
  Future<List<DeviceSong>> scanLibrary({bool promptPermission = false});
  Future<void> playTracks(List<DeviceSong> tracks, int startIndex);
  Future<void> addUris(List<String> uris);
  Future<void> startHostSession(String sessionName);
  Future<void> startDiscovery();
  Future<void> stopDiscovery();
  Future<void> joinSession(NearbySessionItem item);
  Future<void> leaveOrEndSession();
  Future<void> selectTrack(String trackId);
  Future<void> togglePlayPause();
  Future<void> nextTrack();
  Future<void> previousTrack();
  Future<void> seekTo(int positionMs);
  Future<void> setShuffle(bool enabled);
  Future<void> cycleRepeat();
  Future<void> reorderQueue(int oldIndex, int newIndex);
  Future<void> setMyVolume(double volume);
  Future<void> setSessionVolume(double volume);
  Future<void> setPoolMode(bool enabled);
  Future<void> setPeerDj(String targetId, bool isDj);
  Future<void> removePeer(String targetId);
  Future<void> setEarphoneDelayMs(int delayMs);
  Future<void> clearNotice();
}

class MethodChannelSyncPlayBridge implements SyncPlayBridge {
  static const _methods = MethodChannel('com.syncplay.app/methods');
  static const _events = EventChannel('com.syncplay.app/events');

  late final Stream<SyncPlayState> _stream = _events
      .receiveBroadcastStream()
      .map((e) => SyncPlayState.fromJsonString(e as String))
      .asBroadcastStream();

  @override
  Stream<SyncPlayState> get stateStream => _stream;

  @override
  Future<SyncPlayState> getState() async {
    final raw = await _methods.invokeMethod<String>('getState');
    if (raw == null || raw.isEmpty) return const SyncPlayState();
    return SyncPlayState.fromJsonString(raw);
  }

  @override
  Future<void> requestPermissions() =>
      _methods.invokeMethod('requestPermissions');

  @override
  Future<bool> isBatteryOptimizationIgnored() async =>
      (await _methods.invokeMethod<bool>('isBatteryOptimizationIgnored')) ??
      false;

  @override
  Future<void> openBatteryOptimization() =>
      _methods.invokeMethod('openBatteryOptimization');

  @override
  Future<bool> hasAudioPermission() async =>
      (await _methods.invokeMethod<bool>('hasAudioPermission')) ?? false;

  @override
  Future<List<DeviceSong>> scanLibrary({bool promptPermission = false}) async {
    final raw = await _methods.invokeMethod<String>(
      'scanLibrary',
      {'promptPermission': promptPermission},
    );
    if (raw == null || raw.isEmpty) return const [];
    final list = jsonDecode(raw) as List<dynamic>;
    return list
        .map((e) => DeviceSong.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  @override
  Future<void> playTracks(List<DeviceSong> tracks, int startIndex) =>
      _methods.invokeMethod('playTracks', {
        'tracks': tracks.map((t) => t.toNativeMap()).toList(),
        'startIndex': startIndex,
      });

  @override
  Future<void> addUris(List<String> uris) =>
      _methods.invokeMethod('addUris', {'uris': uris});

  @override
  Future<void> startHostSession(String sessionName) =>
      _methods.invokeMethod('startHostSession', {'sessionName': sessionName});

  @override
  Future<void> startDiscovery() => _methods.invokeMethod('startDiscovery');

  @override
  Future<void> stopDiscovery() => _methods.invokeMethod('stopDiscovery');

  @override
  Future<void> joinSession(NearbySessionItem item) =>
      _methods.invokeMethod('joinSession', {
        'hostIp': item.hostIp,
        'wsPort': item.wsPort,
        'httpPort': item.httpPort,
        if (item.hotspotSsid != null) 'hotspotSsid': item.hotspotSsid,
        if (item.hotspotPass != null) 'hotspotPass': item.hotspotPass,
      });

  @override
  Future<void> leaveOrEndSession() =>
      _methods.invokeMethod('leaveOrEndSession');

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
  Future<void> cycleRepeat() => _methods.invokeMethod('cycleRepeat');

  @override
  Future<void> reorderQueue(int oldIndex, int newIndex) => _methods
      .invokeMethod('reorderQueue', {'oldIndex': oldIndex, 'newIndex': newIndex});

  @override
  Future<void> setMyVolume(double volume) =>
      _methods.invokeMethod('setMyVolume', {'volume': volume});

  @override
  Future<void> setSessionVolume(double volume) =>
      _methods.invokeMethod('setSessionVolume', {'volume': volume});

  @override
  Future<void> setPoolMode(bool enabled) =>
      _methods.invokeMethod('setPoolMode', {'enabled': enabled});

  @override
  Future<void> setPeerDj(String targetId, bool isDj) =>
      _methods.invokeMethod('setPeerDj', {'targetId': targetId, 'isDj': isDj});

  @override
  Future<void> removePeer(String targetId) =>
      _methods.invokeMethod('removePeer', {'targetId': targetId});

  @override
  Future<void> setEarphoneDelayMs(int delayMs) =>
      _methods.invokeMethod('setEarphoneDelayMs', {'delayMs': delayMs});

  @override
  Future<void> clearNotice() => _methods.invokeMethod('clearNotice');
}
