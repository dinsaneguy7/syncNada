import 'clock_sync.dart';
import 'permissions.dart';
import 'protocol.dart';
import 'relay_tree.dart';
import 'scheduler.dart';
import 'session_state.dart';
import 'transfer_manager.dart';

class SyncEvent {
  final String kind;
  final String message;

  const SyncEvent(this.kind, this.message);
}

class SyncController {
  final String localDeviceId;
  final String localDeviceName;
  final ClockSync clockSync = ClockSync();
  final RelayTree relayTree = RelayTree();
  final TransferManager transferManager = TransferManager();

  SessionState? _state;
  CommandFence? _fence;
  int _seq = 0;

  SyncController({
    required this.localDeviceId,
    required this.localDeviceName,
  });

  SessionState? get state => _state;
  bool get isHost => _state?.hostDeviceId == localDeviceId;

  SessionState startHostSession({
    required String sessionId,
    required String sessionName,
    required int hostNowNanos,
    List<SessionTrack> initialTracks = const [],
  }) {
    _seq = 0;
    clockSync.reset();
    relayTree.registerRoot(localDeviceId);
    final hostPeer = SessionPeer(
      deviceId: localDeviceId,
      name: localDeviceName,
      role: SessionRole.host,
      treeDepth: 0,
    );
    _state = SessionState(
      sessionId: sessionId,
      sessionName: sessionName,
      hostDeviceId: localDeviceId,
      epoch: 1,
      sequenceNumber: 0,
      anchorHostTimeNanos: hostNowNanos,
      queue: initialTracks,
      currentTrackId:
          initialTracks.isNotEmpty ? initialTracks.first.trackId : null,
      peers: [hostPeer],
    );
    _fence = CommandFence(sessionId)..reset(epoch: 1, sequence: 0);
    return _state!;
  }

  void applyRemoteSnapshot(SessionState snapshot) {
    _state = snapshot;
    _fence = CommandFence(snapshot.sessionId)
      ..reset(epoch: snapshot.epoch, sequence: snapshot.sequenceNumber);
  }

  /// Host-side authoritative handling of incoming protocol messages.
  ProtocolMessage? handleIncomingAsHost(
    ProtocolMessage msg, {
    required int hostNowNanos,
  }) {
    final cur = _state;
    if (cur == null || msg.sessionId != cur.sessionId) return null;

    switch (msg.type) {
      case MessageType.ping:
        return ProtocolMessage(
          type: MessageType.pong,
          sessionId: cur.sessionId,
          sessionEpoch: cur.epoch,
          sequenceNumber: msg.sequenceNumber,
          senderId: localDeviceId,
          hostTimeNanos: hostNowNanos,
          payload: {
            't1': msg.payload['t1'],
            't2': hostNowNanos,
            't3': hostNowNanos,
          },
        );

      case MessageType.hello:
        final peerName = (msg.payload['name'] as String?) ?? 'Phone';
        final relayCapable = msg.payload['relayCapable'] as bool? ?? false;
        final node = relayTree.attachNode(
          deviceId: msg.senderId,
          relayCapable: relayCapable,
        );
        final joinedPeer = SessionPeer(
          deviceId: msg.senderId,
          name: peerName,
          role: msg.senderId == cur.hostDeviceId
              ? SessionRole.host
              : SessionRole.listener,
          connected: true,
          treeDepth: node?.depth ?? 1,
          parentId: node?.parentId ?? cur.hostDeviceId,
        );
        final nextPeers = [
          ...cur.peers.where((p) => p.deviceId != msg.senderId),
          joinedPeer,
        ];
        _state = cur.copyWith(
          sequenceNumber: ++_seq,
          peers: nextPeers,
        );
        return _buildStateMessage(_state!, hostNowNanos);

      case MessageType.command:
        final senderRole = cur.roleFor(msg.senderId);
        final cmdName = msg.payload['action'] as String?;
        final action = _mapCommandAction(cmdName);
        if (action == null) return null;
        final decision = PermissionPolicy.evaluate(
          role: senderRole,
          action: action,
          poolMode: cur.poolMode,
        );
        if (!decision.allowed) {
          return ProtocolMessage(
            type: MessageType.error,
            sessionId: cur.sessionId,
            sessionEpoch: cur.epoch,
            sequenceNumber: ++_seq,
            senderId: localDeviceId,
            hostTimeNanos: hostNowNanos,
            payload: {
              'targetId': msg.senderId,
              'reason': decision.lockReason,
            },
          );
        }
        return _applyAuthorizedCommand(
          cur,
          cmdName!,
          msg.payload,
          hostNowNanos: hostNowNanos,
        );

      case MessageType.roleUpdate:
        if (cur.roleFor(msg.senderId) != SessionRole.host) {
          return _denied(cur, msg.senderId, hostNowNanos, 'Only host can toggle DJ or Pool mode');
        }
        if (msg.payload.containsKey('poolMode')) {
          _state = cur.copyWith(
            sequenceNumber: ++_seq,
            poolMode: msg.payload['poolMode'] as bool? ?? cur.poolMode,
          );
          return _buildStateMessage(_state!, hostNowNanos);
        }
        final targetId = msg.payload['targetId'] as String?;
        final makeDj = msg.payload['isDj'] as bool?;
        if (targetId != null && targetId != cur.hostDeviceId && makeDj != null) {
          _state = cur.copyWith(
            sequenceNumber: ++_seq,
            peers: cur.peers
                .map(
                  (p) => p.deviceId == targetId
                      ? p.copyWith(
                          role: makeDj ? SessionRole.dj : SessionRole.listener,
                        )
                      : p,
                )
                .toList(),
          );
          return _buildStateMessage(_state!, hostNowNanos);
        }
        final removeId = msg.payload['removeId'] as String?;
        if (removeId != null && removeId != cur.hostDeviceId) {
          relayTree.detachAndReassign(removeId);
          _state = cur.copyWith(
            sequenceNumber: ++_seq,
            peers: cur.peers.where((p) => p.deviceId != removeId).toList(),
          );
          return _buildStateMessage(_state!, hostNowNanos);
        }
        return null;

      case MessageType.volume:
        final decision = PermissionPolicy.evaluate(
          role: cur.roleFor(msg.senderId),
          action: PermissionAction.setSessionVolume,
          poolMode: cur.poolMode,
        );
        if (!decision.allowed) {
          return _denied(cur, msg.senderId, hostNowNanos, decision.lockReason!);
        }
        final nextVol =
            ((msg.payload['sessionVolume'] as num?)?.toDouble() ?? 1.0)
                .clamp(0.0, 1.0);
        _state = cur.copyWith(
          sequenceNumber: ++_seq,
          sessionVolume: nextVol,
        );
        return _buildStateMessage(_state!, hostNowNanos);

      case MessageType.endSession:
        if (cur.roleFor(msg.senderId) != SessionRole.host) {
          return _denied(cur, msg.senderId, hostNowNanos, 'Only the host can end the session');
        }
        final ended = ProtocolMessage(
          type: MessageType.endSession,
          sessionId: cur.sessionId,
          sessionEpoch: cur.epoch,
          sequenceNumber: ++_seq,
          senderId: localDeviceId,
          hostTimeNanos: hostNowNanos,
          payload: const {'reason': 'Host ended the session'},
        );
        _state = null;
        return ended;

      default:
        return null;
    }
  }

  /// Client-side message handler with epoch/sequence fencing.
  SyncEvent? handleIncomingAsClient(ProtocolMessage msg) {
    final cur = _state;
    if (msg.type == MessageType.state) {
      final snapJson = msg.payload['state'];
      if (snapJson is Map<String, dynamic>) {
        final next = SessionState.fromJson(snapJson);
        if (_fence != null &&
            !_fence!.accept(
              msgSessionId: next.sessionId,
              epoch: next.epoch,
              sequenceNumber: next.sequenceNumber,
            )) {
          return const SyncEvent('ignored', 'Stale or out-of-order state ignored');
        }
        _state = next;
        _fence ??= CommandFence(next.sessionId)
          ..reset(epoch: next.epoch, sequence: next.sequenceNumber);
        return const SyncEvent('state', 'Session updated');
      }
      return null;
    }

    if (cur != null &&
        _fence != null &&
        msg.type != MessageType.pong &&
        !_fence!.accept(
          msgSessionId: msg.sessionId,
          epoch: msg.sessionEpoch,
          sequenceNumber: msg.sequenceNumber,
        )) {
      return const SyncEvent('ignored', 'Rejected stale or out-of-order command');
    }

    if (msg.type == MessageType.endSession) {
      _state = null;
      final reason =
          (msg.payload['reason'] as String?) ?? 'Host ended the session';
      return SyncEvent('ended', reason);
    }

    if (msg.type == MessageType.error) {
      return SyncEvent(
        'error',
        (msg.payload['reason'] as String?) ?? 'Command rejected',
      );
    }

    return null;
  }

  ProtocolMessage _applyAuthorizedCommand(
    SessionState cur,
    String cmdName,
    Map<String, Object?> payload, {
    required int hostNowNanos,
  }) {
    switch (cmdName) {
      case 'add_song':
        final rawTrack = payload['track'];
        if (rawTrack is Map<String, dynamic>) {
          final track = SessionTrack.fromJson(rawTrack);
          final nextQueue = [...cur.queue, track];
          final autoPlay = cur.currentTrackId == null;
          final scheduled = autoPlay
              ? PlaybackScheduler.schedule(
                  trackId: track.trackId,
                  hostNowNanos: hostNowNanos,
                  positionMs: 0,
                  status: PlaybackStatus.playing,
                  prefetched: false,
                )
              : null;
          _state = cur.copyWith(
            sequenceNumber: ++_seq,
            queue: nextQueue,
            currentTrackId: autoPlay ? track.trackId : cur.currentTrackId,
            status: autoPlay ? PlaybackStatus.playing : cur.status,
            anchorHostTimeNanos:
                scheduled?.scheduledHostStartNanos ?? cur.anchorHostTimeNanos,
            anchorTrackPositionMs:
                scheduled != null ? 0 : cur.anchorTrackPositionMs,
          );
          return _buildStateMessage(_state!, hostNowNanos);
        }
        return _buildStateMessage(cur, hostNowNanos);

      case 'play':
      case 'pause':
      case 'skip':
      case 'seek':
        final trackId =
            (payload['trackId'] as String?) ?? cur.currentTrackId;
        if (trackId == null) return _buildStateMessage(cur, hostNowNanos);
        final status = cmdName == 'pause'
            ? PlaybackStatus.paused
            : PlaybackStatus.playing;
        final posMs = (payload['positionMs'] as num?)?.toInt() ??
            (cmdName == 'skip'
                ? 0
                : PlaybackScheduler.expectedPositionMs(
                    state: cur,
                    hostNowNanos: hostNowNanos,
                  ));
        final prefetched = payload['prefetched'] as bool? ?? false;
        final scheduled = PlaybackScheduler.schedule(
          trackId: trackId,
          hostNowNanos: hostNowNanos,
          positionMs: posMs,
          status: status,
          prefetched: prefetched,
        );
        _state = cur.copyWith(
          sequenceNumber: ++_seq,
          currentTrackId: trackId,
          status: status,
          anchorHostTimeNanos: scheduled.scheduledHostStartNanos,
          anchorTrackPositionMs: scheduled.startPositionMs,
        );
        return _buildStateMessage(_state!, hostNowNanos);

      case 'reorder':
        final oldIdx = (payload['oldIndex'] as num?)?.toInt() ?? -1;
        final newIdx = (payload['newIndex'] as num?)?.toInt() ?? -1;
        if (oldIdx >= 0 &&
            oldIdx < cur.queue.length &&
            newIdx >= 0 &&
            newIdx < cur.queue.length) {
          final q = List<SessionTrack>.from(cur.queue);
          final moved = q.removeAt(oldIdx);
          q.insert(newIdx, moved);
          _state = cur.copyWith(sequenceNumber: ++_seq, queue: q);
        }
        return _buildStateMessage(_state ?? cur, hostNowNanos);

      default:
        return _buildStateMessage(cur, hostNowNanos);
    }
  }

  PermissionAction? _mapCommandAction(String? cmd) => switch (cmd) {
        'add_song' => PermissionAction.addSong,
        'play' || 'pause' => PermissionAction.playPause,
        'skip' => PermissionAction.skipTrack,
        'seek' => PermissionAction.seek,
        'reorder' => PermissionAction.reorderQueue,
        _ => null,
      };

  ProtocolMessage _buildStateMessage(SessionState s, int hostNowNanos) =>
      ProtocolMessage(
        type: MessageType.state,
        sessionId: s.sessionId,
        sessionEpoch: s.epoch,
        sequenceNumber: s.sequenceNumber,
        senderId: localDeviceId,
        hostTimeNanos: hostNowNanos,
        payload: {'state': s.toJson()},
      );

  ProtocolMessage _denied(
    SessionState cur,
    String targetId,
    int hostNowNanos,
    String reason,
  ) =>
      ProtocolMessage(
        type: MessageType.error,
        sessionId: cur.sessionId,
        sessionEpoch: cur.epoch,
        sequenceNumber: ++_seq,
        senderId: localDeviceId,
        hostTimeNanos: hostNowNanos,
        payload: {'targetId': targetId, 'reason': reason},
      );

  bool _localPaused = false;
  bool get isLocalPaused => _localPaused;

  /// Pauses or resumes playback locally on this device without affecting
  /// the shared session state.
  void setLocalPaused(bool paused) {
    _localPaused = paused;
  }

  /// Transfers host ownership directly to [targetDeviceId] without voting.
  ProtocolMessage? transferHost({
    required String targetDeviceId,
    required int hostNowNanos,
  }) {
    final cur = _state;
    if (cur == null || cur.hostDeviceId != localDeviceId) return null;
    if (!cur.members.containsKey(targetDeviceId)) return null;

    final updatedMembers = Map<String, SessionMember>.from(cur.members);
    final oldHost = updatedMembers[localDeviceId];
    if (oldHost != null) {
      updatedMembers[localDeviceId] = oldHost.copyWith(role: SessionRole.coHost);
    }
    final newHost = updatedMembers[targetDeviceId]!;
    updatedMembers[targetDeviceId] = newHost.copyWith(role: SessionRole.host);

    final nextEpoch = cur.epoch + 1;
    _seq = 1;
    _state = cur.copyWith(
      epoch: nextEpoch,
      sequenceNumber: _seq,
      hostDeviceId: targetDeviceId,
      members: updatedMembers,
    );
    _fence.reset(epoch: nextEpoch, sequence: _seq);

    return ProtocolMessage(
      type: MessageType.hostTransfer,
      sessionId: cur.sessionId,
      sessionEpoch: cur.epoch,
      sequenceNumber: cur.sequenceNumber + 1,
      senderId: localDeviceId,
      hostTimeNanos: hostNowNanos,
      payload: {
        'newHostId': targetDeviceId,
        'newEpoch': nextEpoch,
        'state': _state!.toJson(),
      },
    );
  }

  /// Deterministically tallies [votes] (voterId -> candidateId) when the host
  /// leaves suddenly. Tie-breaker: coHost > dj > listener, then deviceId.
  String? tallyHostVotes(Map<String, String> votes) {
    final cur = _state;
    if (cur == null || votes.isEmpty) return null;

    final counts = <String, int>{};
    for (final candidateId in votes.values) {
      if (cur.members.containsKey(candidateId)) {
        counts[candidateId] = (counts[candidateId] ?? 0) + 1;
      }
    }
    if (counts.isEmpty) return null;

    int roleRank(SessionRole role) => switch (role) {
          SessionRole.host => 4,
          SessionRole.coHost => 3,
          SessionRole.dj => 2,
          SessionRole.listener => 1,
        };

    final sorted = counts.keys.toList()
      ..sort((a, b) {
        final countCmp = counts[b]!.compareTo(counts[a]!);
        if (countCmp != 0) return countCmp;
        final rankA = roleRank(cur.members[a]!.role);
        final rankB = roleRank(cur.members[b]!.role);
        final rankCmp = rankB.compareTo(rankA);
        if (rankCmp != 0) return rankCmp;
        return a.compareTo(b);
      });
    return sorted.first;
  }

  /// Plain-English sync status so normal users understand their phone's
  /// delay or drift relative to the host's phone.
  static String formatUserSyncStatus(double driftMs, {double? networkRttMs}) {
    final absDrift = driftMs.abs().round();
    final rttNote = networkRttMs != null
        ? ' (network delay ~${(networkRttMs / 2).round()} ms)'
        : '';
    if (absDrift <= 5) {
      return 'In sync with host (±$absDrift ms)$rttNote';
    } else if (driftMs > 0) {
      return 'Your phone is $absDrift ms ahead of the host$rttNote';
    } else {
      return 'Your phone is $absDrift ms behind the host$rttNote';
    }
  }
}
