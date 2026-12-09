import 'dart:async';
import 'package:flutter/material.dart';
import 'models/sync_state.dart';
import 'screens/calibration_screen.dart';
import 'screens/create_session_screen.dart';
import 'screens/home_screen.dart';
import 'screens/join_session_screen.dart';
import 'screens/now_playing_screen.dart';
import 'screens/participants_screen.dart';
import 'screens/settings_and_debug_screen.dart';
import 'screens/volume_permissions_screen.dart';
import 'services/sync_bridge.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(SyncNadaApp(bridge: MethodChannelSyncBridge()));
}

class SyncNadaApp extends StatefulWidget {
  final SyncBridge bridge;

  const SyncNadaApp({super.key, required this.bridge});

  @override
  State<SyncNadaApp> createState() => _SyncNadaAppState();
}

class _SyncNadaAppState extends State<SyncNadaApp> {
  final GlobalKey<ScaffoldMessengerState> _messengerKey = GlobalKey<ScaffoldMessengerState>();
  final GlobalKey<NavigatorState> _navKey = GlobalKey<NavigatorState>();
  final ValueNotifier<SyncNadaAppState> _stateNotifier =
      ValueNotifier<SyncNadaAppState>(const SyncNadaAppState());

  StreamSubscription<SyncNadaAppState>? _sub;
  String? _lastNotice;

  @override
  void initState() {
    super.initState();
    _initBridge();
  }

  Future<void> _initBridge() async {
    try {
      final initial = await widget.bridge.getState();
      if (mounted) {
        _stateNotifier.value = initial;
      }
    } catch (_) {}

    _sub = widget.bridge.stateStream.listen((next) {
      if (!mounted) return;
      final prev = _stateNotifier.value;
      final prevTrackId = prev.session?.currentTrackId;
      final nextTrackId = next.session?.currentTrackId;
      final effectiveState = (next.artworkBase64 == null &&
              nextTrackId != null &&
              nextTrackId == prevTrackId &&
              prev.artworkBase64 != null)
          ? SyncNadaAppState(
              deviceId: next.deviceId,
              deviceName: next.deviceName,
              isCoordinator: next.isCoordinator,
              isRelayActive: next.isRelayActive,
              connectionStatus: next.connectionStatus,
              hostIp: next.hostIp,
              wsPort: next.wsPort,
              httpPort: next.httpPort,
              notice: next.notice,
              qrPayload: next.qrPayload,
              artworkBase64: prev.artworkBase64,
              session: next.session,
              activeVote: next.activeVote,
              telemetry: next.telemetry,
              clock: next.clock,
              calibration: next.calibration,
              volume: next.volume,
              network: next.network,
              discoveredSessions: next.discoveredSessions,
              downloads: next.downloads,
              recentSessions: next.recentSessions,
              eventLog: next.eventLog,
            )
          : next;
      _stateNotifier.value = effectiveState;
      final notice = next.notice;
      if (notice != null && notice.isNotEmpty && notice != _lastNotice) {
        _lastNotice = notice;
        _messengerKey.currentState?.showSnackBar(
          SnackBar(
            content: Text(notice),
            action: SnackBarAction(
              label: 'OK',
              onPressed: () => widget.bridge.clearNotice(),
            ),
          ),
        );
      }
    });
  }

  @override
  void dispose() {
    _sub?.cancel();
    _stateNotifier.dispose();
    super.dispose();
  }

  void _pushLive(Widget Function(SyncNadaAppState state) builder) {
    _navKey.currentState?.push(
      MaterialPageRoute<void>(
        builder: (_) => ValueListenableBuilder<SyncNadaAppState>(
          valueListenable: _stateNotifier,
          builder: (context, liveState, child) => builder(liveState),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'SyncNada',
      scaffoldMessengerKey: _messengerKey,
      navigatorKey: _navKey,
      debugShowCheckedModeBanner: false,
      themeMode: ThemeMode.system,
      theme: ThemeData(
        useMaterial3: true,
        colorSchemeSeed: const Color(0xFF006A6A),
        brightness: Brightness.light,
      ),
      darkTheme: ThemeData(
        useMaterial3: true,
        colorSchemeSeed: const Color(0xFF4DD0E1),
        brightness: Brightness.dark,
      ),
      home: ValueListenableBuilder<SyncNadaAppState>(
        valueListenable: _stateNotifier,
        builder: (context, state, child) {
          if (state.session != null) {
            return NowPlayingScreen(
              state: state,
              bridge: widget.bridge,
              onOpenParticipants: () =>
                  _pushLive((s) => ParticipantsScreen(state: s, bridge: widget.bridge)),
              onOpenCalibration: () =>
                  _pushLive((s) => CalibrationScreen(state: s, bridge: widget.bridge)),
              onOpenVolumePermissions: () =>
                  _pushLive((s) => VolumePermissionsScreen(state: s, bridge: widget.bridge)),
              onOpenSettings: () =>
                  _pushLive((s) => SettingsAndDebugScreen(state: s, bridge: widget.bridge)),
            );
          }
          return HomeScreen(
            state: state,
            bridge: widget.bridge,
            onOpenCreate: () =>
                _pushLive((s) => CreateSessionScreen(state: s, bridge: widget.bridge)),
            onOpenJoin: () =>
                _pushLive((s) => JoinSessionScreen(state: s, bridge: widget.bridge)),
            onOpenSettings: () =>
                _pushLive((s) => SettingsAndDebugScreen(state: s, bridge: widget.bridge)),
            onOpenCalibration: () =>
                _pushLive((s) => CalibrationScreen(state: s, bridge: widget.bridge)),
          );
        },
      ),
    );
  }
}
