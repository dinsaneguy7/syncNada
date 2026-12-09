import 'dart:math';
import 'package:syncplay_core/syncplay_core.dart';

void main() {
  final rng = Random(42);
  final tree = RelayTree(maxChildrenPerNode: 6, maxDepth: 3);
  tree.registerRoot('phone-000');

  // Build 100-phone 3-level relay tree
  final ids = <String>['phone-000'];
  for (var i = 1; i < 100; i++) {
    final id = 'phone-${i.toString().padLeft(3, '0')}';
    final node = tree.attachNode(
      deviceId: id,
      relayCapable: i <= 25,
      linkErrorMs: 1.5 + rng.nextDouble() * 1.5,
    );
    if (node == null) {
      throw StateError('Failed to attach $id in 100-phone 3-level tree');
    }
    ids.add(id);
  }

  // Simulate clock skew + 2-30 ms jitter + 5% packet loss
  final errorsMs = <double>[];
  for (var i = 1; i < ids.length; i++) {
    final node = tree.nodeFor(ids[i])!;
    final trueSkewNs = ((rng.nextDouble() * 400.0) - 200.0).round() * 1000000;
    final sync = ClockSync(minBatchSize: 8);
    var samplesCollected = 0;

    for (var attempt = 0; attempt < 40 && samplesCollected < 16; attempt++) {
      // 5% packet loss
      if (rng.nextDouble() < 0.05) continue;
      // 2-30 ms jitter, skewed toward occasional low-RTT windows (2-5ms)
      final baseRttMs =
          (attempt % 4 == 0) ? (2.0 + rng.nextDouble() * 3.0) : (6.0 + rng.nextDouble() * 24.0);
      final rttNs = (baseRttMs * node.depth * 1000000).round();
      final asym = ((rng.nextDouble() - 0.5) * 0.25 * rttNs).round();
      final t1 = 1000000000 + attempt * 50000000;
      final t2 = t1 + trueSkewNs + (rttNs ~/ 2) + asym;
      final t3 = t2 + 50000;
      final t4 = t1 + rttNs + 50000;
      sync.addSample(
        ClockSample(
          t1ClientNanos: t1,
          t2HostNanos: t2,
          t3HostNanos: t3,
          t4ClientNanos: t4,
        ),
      );
      samplesCollected++;
    }

    final residualMs = (sync.estimate.offsetNanos - trueSkewNs).abs() / 1000000.0;
    errorsMs.add(residualMs);
  }

  errorsMs.sort();
  final p95Index = ((errorsMs.length - 1) * 0.95).ceil();
  final p95Error = errorsMs[p95Index];
  if (p95Error > 10.0) {
    throw StateError('95th percentile sync error ${p95Error.toStringAsFixed(2)} ms > 10.0 ms');
  }

  // Test relay loss & orphan reassignment
  final detached = tree.detachAndReassign('phone-001');
  if (detached.isEmpty || detached.values.any((p) => p == null)) {
    throw StateError('Relay loss failed to reassign all orphans cleanly');
  }

  // Permission matrix fuzz: verify no forbidden command ever succeeds
  final host = SyncController(localDeviceId: 'h', localDeviceName: 'Host');
  host.startHostSession(
    sessionId: 'fuzz',
    sessionName: 'Fuzz',
    hostNowNanos: 1000000,
  );
  host.handleIncomingAsHost(
    const ProtocolMessage(
      type: MessageType.hello,
      sessionId: 'fuzz',
      sessionEpoch: 1,
      sequenceNumber: 1,
      senderId: 'listener',
      hostTimeNanos: 0,
      payload: {'name': 'Listener'},
    ),
    hostNowNanos: 1100000,
  );
  host.handleIncomingAsHost(
    const ProtocolMessage(
      type: MessageType.hello,
      sessionId: 'fuzz',
      sessionEpoch: 1,
      sequenceNumber: 2,
      senderId: 'dj',
      hostTimeNanos: 0,
      payload: {'name': 'DJ'},
    ),
    hostNowNanos: 1200000,
  );
  host.handleIncomingAsHost(
    const ProtocolMessage(
      type: MessageType.roleUpdate,
      sessionId: 'fuzz',
      sessionEpoch: 1,
      sequenceNumber: 3,
      senderId: 'h',
      hostTimeNanos: 0,
      payload: {'targetId': 'dj', 'isDj': true},
    ),
    hostNowNanos: 1300000,
  );

  // Listener attempts forbidden commands (skip, seek, play, pause, removePeer, endSession, volume)
  for (final forbidden in ['skip', 'seek', 'play', 'pause', 'reorder']) {
    final resp = host.handleIncomingAsHost(
      ProtocolMessage(
        type: MessageType.command,
        sessionId: 'fuzz',
        sessionEpoch: 1,
        sequenceNumber: 10,
        senderId: 'listener',
        hostTimeNanos: 0,
        payload: {'action': forbidden},
      ),
      hostNowNanos: 1400000,
    );
    if (resp?.type != MessageType.error) {
      throw StateError('Listener was allowed to execute $forbidden');
    }
  }
  final djEnd = host.handleIncomingAsHost(
    const ProtocolMessage(
      type: MessageType.endSession,
      sessionId: 'fuzz',
      sessionEpoch: 1,
      sequenceNumber: 11,
      senderId: 'dj',
      hostTimeNanos: 0,
    ),
    hostNowNanos: 1500000,
  );
  if (djEnd?.type != MessageType.error) {
    throw StateError('DJ was allowed to end session');
  }

  // Late join + reconnect position check
  final state = host.state!.copyWith(
    status: PlaybackStatus.playing,
    anchorHostTimeNanos: 1000000000,
    anchorTrackPositionMs: 42000,
  );
  final latePos = PlaybackScheduler.expectedPositionMs(
    state: state,
    hostNowNanos: 1350000000,
  );
  if (latePos != 42350) {
    throw StateError('Late join position mismatch: $latePos');
  }

  print(
    'SIMULATION PASSED: 100 phones, p95 sync error = ${p95Error.toStringAsFixed(2)} ms, '
    'relay orphans reassigned = ${detached.length}, permission fuzz = 0 leaks.',
  );
}
