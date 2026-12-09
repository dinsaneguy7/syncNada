import 'package:syncplay_core/syncplay_core.dart';
import 'package:test/test.dart';

void main() {
  group('RelayTree', () {
    test('enforces max depth 3, max children, and reassigns orphans', () {
      final tree = RelayTree(maxChildrenPerNode: 2, maxDepth: 3);
      tree.registerRoot('host');

      final r1 = tree.attachNode(
        deviceId: 'r1',
        relayCapable: true,
        hotspotSsid: 'SP-r1',
        linkErrorMs: 2.0,
      );
      final r2 = tree.attachNode(
        deviceId: 'r2',
        relayCapable: true,
        hotspotSsid: 'SP-r2',
        linkErrorMs: 3.0,
      );
      expect(r1?.depth, equals(1));
      expect(r2?.depth, equals(1));

      // Host is full (2/2); next attaches under r1 (depth 2)
      final c1 = tree.attachNode(
        deviceId: 'c1',
        relayCapable: true,
        preferredParentId: 'r1',
        linkErrorMs: 2.5,
      );
      expect(c1?.parentId, equals('r1'));
      expect(c1?.depth, equals(2));
      expect(c1?.accumulatedErrorMs, closeTo(4.5, 0.01));

      // Depth 3 under c1
      final g1 = tree.attachNode(
        deviceId: 'g1',
        relayCapable: true,
        preferredParentId: 'c1',
        linkErrorMs: 2.0,
      );
      expect(g1?.depth, equals(3));
      expect(g1?.maxChildren, equals(0)); // depth 3 cannot accept children

      // Detach r1 -> host frees a slot so c1 promotes to host (depth 1) and g1 moves to depth 2
      final reassigned = tree.detachAndReassign('r1');
      expect(reassigned['c1']?.deviceId, equals('host'));
      expect(tree.nodeFor('c1')?.depth, equals(1));
      expect(tree.nodeFor('g1')?.depth, equals(2));
    });
  });

  group('TransferManager', () {
    test('deduplicates SHA-256, tracks chunks, warns >50MB, and cancels obsolete', () {
      final tm = TransferManager();
      final hash = TransferManager.computeSha256String('song-bytes');
      expect(tm.hasCached(hash), isFalse);

      tm.beginOrResume(hash, 1000);
      final mid = tm.recordChunk(hash, 400);
      expect(mid.progress, closeTo(0.4, 0.01));
      expect(mid.completed, isFalse);

      final done = tm.recordChunk(hash, 600);
      expect(done.completed, isTrue);
      expect(tm.hasCached(hash), isTrue);

      // Pending transfer cancelled when switching songs
      tm.beginOrResume('other', 2000);
      tm.cancelExcept({hash});
      expect(tm.stateFor('other')?.cancelled, isTrue);

      const bigTrack = SessionTrack(
        trackId: 'big',
        sha256: 'x',
        title: 'Symphony FLAC',
        artist: 'Orchestra',
        durationMs: 300000,
        sizeBytes: 60 * 1024 * 1024,
        addedById: 'h',
      );
      expect(tm.largeFileWarnings([bigTrack]).length, equals(1));
    });
  });
}
