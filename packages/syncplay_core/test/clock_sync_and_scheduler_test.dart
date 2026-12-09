import 'package:syncplay_core/syncplay_core.dart';
import 'package:test/test.dart';

void main() {
  group('ClockSync', () {
    test('selects lowest-RTT sample from batch of 8 and recovers true offset', () {
      final sync = ClockSync(minBatchSize: 8);
      const trueOffsetNs = 80000000; // +80 ms

      for (var i = 0; i < 8; i++) {
        final t1 = 1000000000 + i * 20000000;
        final rtt = (i == 3) ? 3000000 : 40000000; // sample 3 has lowest RTT (3ms)
        final skew = (i == 3) ? 0 : 12000000;
        final t2 = t1 + trueOffsetNs + (rtt ~/ 2) + skew;
        final t3 = t2 + 100000;
        final t4 = t1 + rtt + 100000;
        final res = sync.addSample(
          ClockSample(
            t1ClientNanos: t1,
            t2HostNanos: t2,
            t3HostNanos: t3,
            t4ClientNanos: t4,
          ),
        );
        if (i < 7) {
          expect(res, isNull);
        } else {
          expect(res, isNotNull);
          expect(res!.locked, isTrue);
          expect((res.offsetNanos - trueOffsetNs).abs(), lessThan(500000));
          expect(res.bestRttMs, closeTo(3.0, 0.2));
        }
      }

      const local = 5000000000;
      final host = sync.hostTimeFromLocal(local);
      expect(sync.localTimeFromHost(host), equals(local));
    });

    test('ignores invalid negative RTT samples', () {
      final sync = ClockSync();
      expect(
        sync.addSample(
          const ClockSample(
            t1ClientNanos: 1000,
            t2HostNanos: 1000,
            t3HostNanos: 9000,
            t4ClientNanos: 2000,
          ),
        ),
        isNull,
      );
      sync.reset();
      expect(sync.estimate.locked, isFalse);
    });
  });

  group('PlaybackScheduler & CommandFence', () {
    test('schedules countdowns and advances expected playback position', () {
      final schedNew = PlaybackScheduler.schedule(
        trackId: 't1',
        hostNowNanos: 1000000000,
        positionMs: 0,
        status: PlaybackStatus.playing,
        prefetched: false,
      );
      expect(
        schedNew.scheduledHostStartNanos,
        equals(1000000000 + 2000 * 1000000),
      );

      final schedPre = PlaybackScheduler.schedule(
        trackId: 't2',
        hostNowNanos: 1000000000,
        positionMs: 5000,
        status: PlaybackStatus.playing,
        prefetched: true,
      );
      expect(
        schedPre.scheduledHostStartNanos,
        equals(1000000000 + 500 * 1000000),
      );

      final state = SessionState(
        sessionId: 's1',
        sessionName: 'Test',
        hostDeviceId: 'h',
        status: PlaybackStatus.playing,
        currentTrackId: 't1',
        anchorHostTimeNanos: 1000000000,
        anchorTrackPositionMs: 10000,
        repeatMode: RepeatMode.all,
        queue: const [
          SessionTrack(
            trackId: 't1',
            sha256: 'a',
            title: 'One',
            artist: 'A',
            durationMs: 60000,
            sizeBytes: 1000,
            addedById: 'h',
          ),
          SessionTrack(
            trackId: 't2',
            sha256: 'b',
            title: 'Two',
            artist: 'B',
            durationMs: 60000,
            sizeBytes: 1000,
            addedById: 'h',
          ),
        ],
      );
      expect(
        PlaybackScheduler.expectedPositionMs(
          state: state,
          hostNowNanos: 1500000000,
        ),
        equals(10500),
      );
      expect(PlaybackScheduler.nextTrackFor(state)?.trackId, equals('t2'));
      expect(
        PlaybackScheduler.nextTrackFor(state.copyWith(currentTrackId: 't2'))
            ?.trackId,
        equals('t1'),
      );
    });

    test('CommandFence blocks stale epochs, duplicates, and out-of-order seqs', () {
      final fence = CommandFence('s1');
      expect(
        fence.accept(msgSessionId: 's1', epoch: 1, sequenceNumber: 1),
        isTrue,
      );
      expect(
        fence.accept(msgSessionId: 's1', epoch: 1, sequenceNumber: 1),
        isFalse,
      );
      expect(
        fence.accept(msgSessionId: 's1', epoch: 1, sequenceNumber: 0),
        isFalse,
      );
      expect(
        fence.accept(msgSessionId: 'other', epoch: 2, sequenceNumber: 1),
        isFalse,
      );
      expect(
        fence.accept(msgSessionId: 's1', epoch: 2, sequenceNumber: 1),
        isTrue,
      );
      expect(
        fence.accept(msgSessionId: 's1', epoch: 1, sequenceNumber: 99),
        isFalse,
      );
    });
  });
}
