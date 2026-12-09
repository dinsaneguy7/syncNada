import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:syncnada/main.dart';
import 'package:syncnada/models/sync_state.dart';
import 'package:syncnada/screens/calibration_screen.dart';
import 'package:syncnada/screens/create_session_screen.dart';
import 'package:syncnada/screens/join_session_screen.dart';
import 'package:syncnada/screens/library_picker_sheet.dart';
import 'package:syncnada/screens/now_playing_screen.dart';
import 'package:syncnada/screens/participants_screen.dart';
import 'package:syncnada/screens/settings_and_debug_screen.dart';
import 'package:syncnada/screens/volume_permissions_screen.dart';
import 'package:syncnada/services/sync_bridge.dart';

class FakeSyncBridge implements SyncBridge {
  final StreamController<SyncNadaAppState> _controller =
      StreamController<SyncNadaAppState>.broadcast();
  SyncNadaAppState current;

  FakeSyncBridge(this.current);

  void emit(SyncNadaAppState next) {
    current = next;
    _controller.add(next);
  }

  @override
  Stream<SyncNadaAppState> get stateStream => _controller.stream;

  @override
  Future<SyncNadaAppState> getState() async => current;

  @override
  Future<void> requestPermissions() async {}

  @override
  Future<bool> isIgnoringBatteryOptimizations() async => true;

  @override
  Future<void> openBatteryOptimizationSettings() async {}

  @override
  Future<void> setDeviceName(String name) async {}

  @override
  Future<String?> createSession({
    required String sessionName,
    required String mode,
    bool? allowHostVoting,
    bool? allowSuggestions,
    bool? relayEnabled,
    bool? requirePinForNearby,
  }) async =>
      '{"sessionId":"s1"}';

  @override
  Future<void> joinSession({
    required String hostIp,
    required int wsPort,
    required int httpPort,
    required String pin,
    String? token,
    bool openJoin = false,
  }) async {}

  @override
  Future<void> leaveSession() async {}

  @override
  Future<void> startDiscovery() async {}

  @override
  Future<void> stopDiscovery() async {}

  @override
  Future<List<DeviceAudioItem>> scanDeviceMusic() async => const [
        DeviceAudioItem(
          uri: 'content://media/external/audio/media/1',
          title: 'Solar Echo',
          artist: 'Test Band',
          durationMs: 210000,
          sizeBytes: 5000000,
          mimeType: 'audio/mpeg',
          displayName: 'solar_echo.mp3',
        ),
      ];

  @override
  Future<String?> queueAudioUris(List<String> uris) async => '{"queuedCount":0}';

  @override
  Future<String?> pickAudioFiles() async => '{"queuedCount":1}';

  @override
  Future<String?> scanQrCode() async => null;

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
  Future<void> cycleRepeatMode() async {}

  @override
  Future<void> reorderQueue(int oldIndex, int newIndex) async {}

  @override
  Future<void> requestBecomeHost() async {}

  @override
  Future<void> castHostVote(bool accept) async {}

  @override
  Future<void> assignRole(String targetDeviceId, String role) async {}

  @override
  Future<void> kickDevice(String targetDeviceId) async {}

  @override
  Future<void> setVolumeConsent({
    required String mode,
    required double maxPermittedVolume,
    String? controllerDeviceId,
  }) async {}

  @override
  Future<void> takeBackVolumeControl() async {}

  @override
  Future<void> setLocalOutputVolume(double volume) async {}

  @override
  Future<void> sendRemoteVolume(String targetDeviceId, double volume) async {}

  @override
  Future<void> setCalibrationOffset(int offsetMs) async {
    emit(SyncNadaAppState(
      deviceId: current.deviceId,
      deviceName: current.deviceName,
      calibration: CalibrationModel(
        deviceKey: current.calibration.deviceKey,
        displayName: current.calibration.displayName,
        routeCategory: current.calibration.routeCategory,
        calibrationMs: offsetMs,
        isBluetooth: current.calibration.isBluetooth,
      ),
    ));
  }

  @override
  Future<void> setClickTrackEnabled(bool enabled) async {}

  @override
  Future<bool> enableRelayMode() async => false;

  @override
  Future<void> clearNotice() async {}
}

SyncNadaAppState _activeSessionState() => const SyncNadaAppState(
      deviceId: 'dev-me',
      deviceName: 'Pixel 8',
      isCoordinator: false,
      hostIp: '192.168.43.1',
      wsPort: 8765,
      httpPort: 8766,
      qrPayload: '{"app":"syncnada","sessionId":"s1"}',
      session: SessionModel(
        sessionId: 's1',
        sessionName: 'Road Trip',
        sessionPin: '123456',
        sessionEpoch: 1,
        sequenceNumber: 4,
        ownerDeviceId: 'dev-host',
        primaryHostDeviceId: 'dev-host',
        clockAuthorityDeviceId: 'dev-host',
        mode: 'TRIP',
        allowHostVoting: true,
        allowSuggestions: true,
        allowDjReorder: true,
        relayEnabled: true,
        currentTrackId: 't1',
        nextTrackId: null,
        playbackState: 'PLAYING',
        shuffle: false,
        repeatMode: 'OFF',
        queue: [
          TrackModel(
            trackId: 't1',
            sha256: 'abc',
            title: 'Midnight Drive',
            artist: 'SyncNada Artists',
            durationMs: 180000,
            sizeBytes: 4000000,
            mimeType: 'audio/mpeg',
            addedByDeviceId: 'dev-host',
            hasArtwork: false,
          ),
        ],
        participants: [
          ParticipantModel(
            deviceId: 'dev-host',
            deviceName: 'Host Phone',
            role: 'PRIMARY_HOST',
            connected: true,
            rttMs: 4.2,
            clockOffsetMs: 0.0,
            driftMs: 0.0,
            uncertaintyMs: 2.1,
            relayDepth: 0,
            parentDeviceId: null,
            childCount: 1,
            relayCapable: true,
            volumeConsentMode: 'NONE',
            maxPermittedVolume: 1.0,
            outputRoute: 'Speaker',
          ),
          ParticipantModel(
            deviceId: 'dev-me',
            deviceName: 'Pixel 8',
            role: 'LISTENER',
            connected: true,
            rttMs: 5.0,
            clockOffsetMs: 12.3,
            driftMs: 1.8,
            uncertaintyMs: 3.4,
            relayDepth: 1,
            parentDeviceId: 'dev-host',
            childCount: 0,
            relayCapable: false,
            volumeConsentMode: 'LOWER_ONLY',
            maxPermittedVolume: 1.0,
            outputRoute: 'Bluetooth',
          ),
        ],
      ),
      activeVote: ActiveVoteModel(
        requestId: 'v1',
        requesterDeviceId: 'dev-alex',
        requesterName: 'Alex',
        acceptCount: 4,
        rejectCount: 1,
        totalEligible: 7,
        expiresAtMs: 9999999999999,
        eligibleVoterIds: ['dev-me', 'dev-host'],
      ),
      telemetry: TelemetryModel(
        isPlaying: true,
        positionMs: 45000,
        durationMs: 180000,
        driftMs: 1.8,
        playbackSpeed: 1.0,
        bufferHealthPercent: 100,
      ),
      volume: VolumeModel(
        localVolume: 0.7,
        remoteControlActive: true,
        activeControllerDeviceId: 'dev-host',
        consentMode: 'LOWER_ONLY',
        maxPermittedVolume: 1.0,
      ),
      calibration: CalibrationModel(
        deviceKey: 'bluetooth:buds',
        displayName: 'Pixel Buds (Bluetooth)',
        routeCategory: 'Bluetooth',
        calibrationMs: 120,
        isBluetooth: true,
      ),
      network: NetworkModel(
        activeTransport: 'Wi-Fi',
        localIpAddress: '192.168.43.22',
        hasInternet: false,
        wifiNoInternetWarning: true,
        staApConcurrencySupported: false,
        wifiDirectSupported: true,
        capabilitySummary: 'LAN relay supported',
      ),
    );

void main() {
  testWidgets('HomeScreen renders offline warning, actions, and passes a11y guidelines',
      (WidgetTester tester) async {
    final handle = tester.ensureSemantics();
    final bridge = FakeSyncBridge(const SyncNadaAppState(
      network: NetworkModel(
        activeTransport: 'Wi-Fi',
        localIpAddress: '192.168.43.1',
        hasInternet: false,
        wifiNoInternetWarning: true,
      ),
    ));

    await tester.pumpWidget(SyncNadaApp(bridge: bridge));
    await tester.pumpAndSettle();

    expect(find.text('SyncNada'), findsOneWidget);
    expect(find.text('Start Session (Host)'), findsOneWidget);
    expect(find.text('Join Session'), findsOneWidget);

    await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
    await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
    await expectLater(tester, meetsGuideline(textContrastGuideline));
    handle.dispose();
  });

  testWidgets('NowPlayingScreen shows vote banner, host volume indicator, and passes a11y',
      (WidgetTester tester) async {
    final handle = tester.ensureSemantics();
    final state = _activeSessionState();
    final bridge = FakeSyncBridge(state);

    await tester.pumpWidget(MaterialApp(
      home: NowPlayingScreen(
        state: state,
        bridge: bridge,
        onOpenParticipants: () {},
        onOpenCalibration: () {},
        onOpenVolumePermissions: () {},
        onOpenSettings: () {},
      ),
    ));
    await tester.pumpAndSettle();

    expect(find.text('Midnight Drive'), findsOneWidget);
    expect(find.text('Alex wants to become Host.'), findsOneWidget);
    expect(find.text('4 of 7 participants accepted.'), findsOneWidget);
    expect(find.text('Volume set by host'), findsOneWidget);
    expect(find.text('Take back control'), findsOneWidget);
    expect(find.text('Request to become Host'), findsOneWidget);

    await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
    await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
    await expectLater(tester, meetsGuideline(textContrastGuideline));
    handle.dispose();
  });

  testWidgets('Create, Join, Calibration, Participants, Volume, Debug screens render cleanly',
      (WidgetTester tester) async {
    final state = _activeSessionState();
    final bridge = FakeSyncBridge(state);

    for (final screen in [
      CreateSessionScreen(state: state, bridge: bridge),
      JoinSessionScreen(state: state, bridge: bridge),
      CalibrationScreen(state: state, bridge: bridge),
      ParticipantsScreen(state: state, bridge: bridge),
      VolumePermissionsScreen(state: state, bridge: bridge),
      SettingsAndDebugScreen(state: state, bridge: bridge),
    ]) {
      await tester.pumpWidget(MaterialApp(home: screen));
      await tester.pump(const Duration(milliseconds: 200));
      await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
    }

    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: LibraryPickerSheet(bridge: bridge)),
    ));
    await tester.pumpAndSettle();
    expect(find.text('Solar Echo'), findsOneWidget);
    expect(find.text('Select All (1)'), findsOneWidget);
    await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
  });
}
