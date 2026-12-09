import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:syncplay/main.dart';
import 'package:syncplay/models/player_models.dart';
import 'package:syncplay/screens/diagnostics_screen.dart';
import 'package:syncplay/screens/join_list_screen.dart';
import 'package:syncplay/screens/people_screen.dart';
import 'package:syncplay/screens/player_screen.dart';
import 'package:syncplay/screens/settings_screen.dart';
import 'package:syncplay/screens/songs_queue_screen.dart';
import 'package:syncplay/screens/start_join_screen.dart';
import 'package:syncplay/services/native_bridge.dart';
import 'package:syncplay/theme/syncplay_theme.dart';
import 'package:syncplay_core/syncplay_core.dart';

class FakeBridge implements SyncPlayBridge {
  final _ctrl = StreamController<SyncPlayState>.broadcast();
  SyncPlayState current;

  FakeBridge(this.current);

  @override
  Stream<SyncPlayState> get stateStream => _ctrl.stream;

  @override
  Future<SyncPlayState> getState() async => current;

  @override
  Future<void> requestPermissions() async {}

  @override
  Future<bool> isBatteryOptimizationIgnored() async => true;

  @override
  Future<void> openBatteryOptimization() async {}

  @override
  Future<bool> hasAudioPermission() async => true;

  @override
  Future<List<DeviceSong>> scanLibrary({bool promptPermission = false}) async => const [
        DeviceSong(
          uri: 'content://media/external/audio/media/1',
          title: 'Morning Pulse',
          artist: 'SyncPlay Band',
          durationMs: 185000,
          sizeBytes: 4200000,
          mimeType: 'audio/mpeg',
          displayName: 'morning_pulse.mp3',
        ),
      ];

  @override
  Future<void> playTracks(List<DeviceSong> tracks, int startIndex) async {}

  @override
  Future<void> addUris(List<String> uris) async {}

  @override
  Future<void> startHostSession(String sessionName) async {}

  @override
  Future<void> startDiscovery() async {}

  @override
  Future<void> stopDiscovery() async {}

  @override
  Future<void> joinSession(NearbySessionItem item) async {}

  @override
  Future<void> leaveOrEndSession() async {}

  @override
  Future<void> selectTrack(String trackId) async {}

  @override
  Future<void> togglePlayPause() async {}

  @override
  Future<void> nextTrack() async {}

  @override
  Future<void> previousTrack() async {}

  @override
  Future<void> seekTo(int positionMs) async {}

  @override
  Future<void> setShuffle(bool enabled) async {}

  @override
  Future<void> cycleRepeat() async {}

  @override
  Future<void> reorderQueue(int oldIndex, int newIndex) async {}

  @override
  Future<void> setMyVolume(double volume) async {}

  @override
  Future<void> setSessionVolume(double volume) async {}

  @override
  Future<void> setPoolMode(bool enabled) async {}

  @override
  Future<void> setPeerDj(String targetId, bool isDj) async {}

  @override
  Future<void> removePeer(String targetId) async {}

  @override
  Future<void> setEarphoneDelayMs(int delayMs) async {}

  @override
  Future<void> clearNotice() async {}
}

SyncPlayState _sampleSessionState({required SessionRole role, bool pool = false}) =>
    SyncPlayState(
      deviceId: 'dev-me',
      deviceName: 'Pixel',
      inSession: true,
      isHost: role == SessionRole.host,
      sessionId: 's1',
      sessionName: 'Road Trip',
      myRole: role,
      poolMode: pool,
      sessionVolume: 0.8,
      myVolume: 0.9,
      playbackStatus: PlaybackStatus.playing,
      currentTrackId: 't1',
      positionMs: 30000,
      durationMs: 185000,
      driftMs: 3.2,
      clockOffsetMs: 14.5,
      bestRttMs: 4.1,
      outputDevice: 'Buds (Bluetooth)',
      outputCategory: 'Bluetooth',
      earphoneDelayMs: 120,
      isBluetooth: true,
      queue: const [
        SessionTrack(
          trackId: 't1',
          sha256: 'abc',
          title: 'Morning Pulse',
          artist: 'SyncPlay Band',
          durationMs: 185000,
          sizeBytes: 4200000,
          addedById: 'host',
        ),
      ],
      peers: [
        const SessionPeer(
          deviceId: 'host',
          name: 'Host Phone',
          role: SessionRole.host,
          treeDepth: 0,
        ),
        SessionPeer(
          deviceId: 'dev-me',
          name: 'Pixel',
          role: role,
          treeDepth: 1,
        ),
      ],
      nearbySessions: const [
        NearbySessionItem(
          source: 'lan',
          sessionName: 'Road Trip',
          hostName: 'Host Phone',
          hostIp: '192.168.43.1',
          wsPort: 8765,
          httpPort: 8766,
        ),
      ],
    );

void main() {
  testWidgets('MusicScreen renders song list, Listen together button, mini player, and passes a11y',
      (tester) async {
    final handle = tester.ensureSemantics();
    final state = _sampleSessionState(role: SessionRole.host);
    final bridge = FakeBridge(state);

    await tester.pumpWidget(SyncPlayApp(bridge: bridge));
    await tester.pumpAndSettle();

    expect(find.text('SyncPlay'), findsOneWidget);
    expect(find.text('Morning Pulse'), findsWidgets);
    expect(find.text('Session (2)'), findsOneWidget);

    await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
    await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
    await expectLater(tester, meetsGuideline(textContrastGuideline));
    handle.dispose();
  });

  testWidgets('PlayerScreen keeps identical layout for Listener with clear one-line lock reasons',
      (tester) async {
    final listenerState = _sampleSessionState(role: SessionRole.listener);
    final bridge = FakeBridge(listenerState);

    await tester.pumpWidget(
      MaterialApp(
        theme: buildSyncPlayTheme(),
        home: PlayerScreen(
          state: listenerState,
          bridge: bridge,
          onOpenSongs: () {},
          onOpenPeople: () {},
          onOpenSettings: () {},
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Everyone'), findsOneWidget);
    expect(find.text('My volume'), findsOneWidget);
    expect(
      find.text('Only the host and DJs can skip or control songs'),
      findsWidgets,
    );
    expect(
      find.text('Only the host and DJs can move Everyone volume'),
      findsOneWidget,
    );
  });

  testWidgets('All secondary screens render cleanly and meet tap target guidelines',
      (tester) async {
    final state = _sampleSessionState(role: SessionRole.host, pool: true);
    final bridge = FakeBridge(state);

    for (final screen in [
      StartJoinScreen(
        bridge: bridge,
        onStarted: () {},
        onOpenJoinList: () {},
      ),
      JoinListScreen(state: state, bridge: bridge, onJoined: () {}),
      SongsQueueScreen(state: state, bridge: bridge),
      PeopleScreen(state: state, bridge: bridge, onEndedOrLeft: () {}),
      SettingsScreen(state: state, bridge: bridge, onOpenDiagnostics: () {}),
      DiagnosticsScreen(state: state),
    ]) {
      await tester.pumpWidget(MaterialApp(theme: buildSyncPlayTheme(), home: screen));
      await tester.pump(const Duration(milliseconds: 200));
      await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
    }
  });
}
