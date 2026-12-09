import 'dart:async';
import 'package:flutter/material.dart';
import 'models/player_models.dart';
import 'screens/diagnostics_screen.dart';
import 'screens/join_list_screen.dart';
import 'screens/music_screen.dart';
import 'screens/people_screen.dart';
import 'screens/player_screen.dart';
import 'screens/settings_screen.dart';
import 'screens/songs_queue_screen.dart';
import 'screens/start_join_screen.dart';
import 'services/native_bridge.dart';
import 'theme/syncplay_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(SyncPlayApp(bridge: MethodChannelSyncPlayBridge()));
}

class SyncPlayApp extends StatefulWidget {
  final SyncPlayBridge bridge;

  const SyncPlayApp({super.key, required this.bridge});

  @override
  State<SyncPlayApp> createState() => _SyncPlayAppState();
}

class _SyncPlayAppState extends State<SyncPlayApp> {
  final _messengerKey = GlobalKey<ScaffoldMessengerState>();
  final _navKey = GlobalKey<NavigatorState>();
  final _stateNotifier = ValueNotifier<SyncPlayState>(const SyncPlayState());
  StreamSubscription<SyncPlayState>? _sub;
  String? _lastNotice;

  @override
  void initState() {
    super.initState();
    _init();
  }

  Future<void> _init() async {
    try {
      final initial = await widget.bridge.getState();
      if (mounted) _stateNotifier.value = initial;
    } catch (_) {}
    _sub = widget.bridge.stateStream.listen((next) {
      if (!mounted) return;
      final prev = _stateNotifier.value;
      final merged = (next.artworkBase64 == null &&
              next.currentTrackId != null &&
              next.currentTrackId == prev.currentTrackId &&
              prev.artworkBase64 != null)
          ? next.withArtwork(prev.artworkBase64)
          : next;
      _stateNotifier.value = merged;

      final notice = merged.notice;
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

  void _pushLive(Widget Function(SyncPlayState state) builder) {
    _navKey.currentState?.push(
      MaterialPageRoute<void>(
        builder: (_) => ValueListenableBuilder<SyncPlayState>(
          valueListenable: _stateNotifier,
          builder: (context, liveState, child) => builder(liveState),
        ),
      ),
    );
  }

  void _openPlayer() {
    _pushLive(
      (s) => PlayerScreen(
        state: s,
        bridge: widget.bridge,
        onOpenSongs: () => _pushLive(
          (qs) => SongsQueueScreen(state: qs, bridge: widget.bridge),
        ),
        onOpenPeople: () => _pushLive(
          (ps) => PeopleScreen(
            state: ps,
            bridge: widget.bridge,
            onEndedOrLeft: () =>
                _navKey.currentState?.popUntil((route) => route.isFirst),
          ),
        ),
        onOpenSettings: _openSettings,
      ),
    );
  }

  void _openSettings() {
    _pushLive(
      (s) => SettingsScreen(
        state: s,
        bridge: widget.bridge,
        onOpenDiagnostics: () => _pushLive(
          (ds) => DiagnosticsScreen(state: ds),
        ),
      ),
    );
  }

  void _openListenTogether(SyncPlayState current) {
    if (current.inSession) {
      _openPlayer();
      return;
    }
    _pushLive(
      (s) => StartJoinScreen(
        bridge: widget.bridge,
        onStarted: () {
          _navKey.currentState?.pop();
          _openPlayer();
        },
        onOpenJoinList: () {
          _pushLive(
            (js) => JoinListScreen(
              state: js,
              bridge: widget.bridge,
              onJoined: () {
                _navKey.currentState?.popUntil((r) => r.isFirst);
                _openPlayer();
              },
            ),
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'SyncPlay',
      scaffoldMessengerKey: _messengerKey,
      navigatorKey: _navKey,
      debugShowCheckedModeBanner: false,
      theme: buildSyncPlayTheme(),
      home: ValueListenableBuilder<SyncPlayState>(
        valueListenable: _stateNotifier,
        builder: (context, state, child) => MusicScreen(
          state: state,
          bridge: widget.bridge,
          onListenTogether: () => _openListenTogether(state),
          onOpenPlayer: _openPlayer,
          onOpenSettings: _openSettings,
        ),
      ),
    );
  }
}
