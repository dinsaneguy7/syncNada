import 'package:syncplay_core/syncplay_core.dart';
import 'package:test/test.dart';

void main() {
  group('ProtocolMessage', () {
    test('encodes and decodes valid v1 messages across all types', () {
      for (final type in MessageType.values) {
        final msg = ProtocolMessage(
          type: type,
          sessionId: 'sess-1',
          sessionEpoch: 2,
          sequenceNumber: 15,
          senderId: 'dev-a',
          hostTimeNanos: 123456789,
          payload: const {'key': 'value'},
        );
        final decoded = ProtocolMessage.tryDecode(msg.encode());
        expect(decoded, isNotNull);
        expect(decoded!.type, equals(type));
        expect(decoded.sessionId, equals('sess-1'));
        expect(decoded.sessionEpoch, equals(2));
        expect(decoded.sequenceNumber, equals(15));
        expect(decoded.senderId, equals('dev-a'));
        expect(decoded.payload['key'], equals('value'));
      }
    });

    test('rejects malformed, wrong version, or unknown type messages', () {
      expect(ProtocolMessage.tryDecode('not-json'), isNull);
      expect(ProtocolMessage.tryDecode('[]'), isNull);
      expect(
        ProtocolMessage.tryDecode('{"v":99,"type":"hello","sessionId":"s","senderId":"d"}'),
        isNull,
      );
      expect(
        ProtocolMessage.tryDecode('{"v":1,"type":"unknown","sessionId":"s","senderId":"d"}'),
        isNull,
      );
      expect(
        ProtocolMessage.tryDecode('{"v":1,"type":"hello"}'),
        isNull,
      );
    });
  });

  group('PermissionPolicy', () {
    test('enforces Host, DJ, Listener, and Pool mode rules', () {
      // Listener without Pool mode cannot add or skip
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.listener,
          action: PermissionAction.addSong,
          poolMode: false,
        ).allowed,
        isFalse,
      );
      // Listener WITH Pool mode can add songs, still cannot skip or pause
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.listener,
          action: PermissionAction.addSong,
          poolMode: true,
        ).allowed,
        isTrue,
      );
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.listener,
          action: PermissionAction.skipTrack,
          poolMode: true,
        ).allowed,
        isFalse,
      );

      // DJ can play, skip, seek, reorder, addSong, move session volume, but cannot toggle DJ/Pool/remove/end
      for (final allowedAction in [
        PermissionAction.addSong,
        PermissionAction.playPause,
        PermissionAction.skipTrack,
        PermissionAction.seek,
        PermissionAction.reorderQueue,
        PermissionAction.setSessionVolume,
      ]) {
        expect(
          PermissionPolicy.evaluate(
            role: SessionRole.dj,
            action: allowedAction,
            poolMode: false,
          ).allowed,
          isTrue,
        );
      }
      for (final hostOnly in [
        PermissionAction.toggleDj,
        PermissionAction.togglePoolMode,
        PermissionAction.removePeer,
        PermissionAction.endSession,
      ]) {
        expect(
          PermissionPolicy.evaluate(
            role: SessionRole.dj,
            action: hostOnly,
            poolMode: true,
          ).allowed,
          isFalse,
        );
        expect(
          PermissionPolicy.evaluate(
            role: SessionRole.host,
            action: hostOnly,
            poolMode: false,
          ).allowed,
          isTrue,
        );
      }
    });

    test('effectiveAppGain caps session volume to local phone volume', () {
      expect(
        PermissionPolicy.effectiveAppGain(
          sessionVolume: 0.9,
          deviceLocalVolume: 0.4,
        ),
        closeTo(0.4, 0.0001),
      );
      expect(
        PermissionPolicy.effectiveAppGain(
          sessionVolume: 0.3,
          deviceLocalVolume: 0.8,
        ),
        closeTo(0.3, 0.0001),
      );
    });
  });
}
