import 'package:syncplay_core/syncplay_core.dart';
import 'package:test/test.dart';

void main() {
  test('Full loopback session lifecycle: join, DJ, Pool mode, volume, and host end', () {
    final host = SyncController(localDeviceId: 'h1', localDeviceName: 'Host');
    final guest = SyncController(localDeviceId: 'g1', localDeviceName: 'Guest');

    const track = SessionTrack(
      trackId: 't1',
      sha256: 'hash1',
      title: 'Track 1',
      artist: 'Artist',
      durationMs: 120000,
      sizeBytes: 3000000,
      addedById: 'h1',
    );
    host.startHostSession(
      sessionId: 's1',
      sessionName: 'Party',
      hostNowNanos: 1000000000,
      initialTracks: const [track],
    );

    // Guest joins via hello
    final joinStateMsg = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.hello,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 1,
        senderId: 'g1',
        hostTimeNanos: 0,
        payload: {'name': 'Guest', 'relayCapable': false},
      ),
      hostNowNanos: 1100000000,
    )!;
    final decodedJoin = ProtocolMessage.tryDecode(joinStateMsg.encode())!;
    expect(guest.handleIncomingAsClient(decodedJoin)?.kind, equals('state'));
    expect(guest.state?.peers.length, equals(2));

    // Listener cannot skip
    final deniedSkip = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.command,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 2,
        senderId: 'g1',
        hostTimeNanos: 0,
        payload: {'action': 'skip', 'trackId': 't1'},
      ),
      hostNowNanos: 1200000000,
    )!;
    expect(deniedSkip.type, equals(MessageType.error));

    // Host enables Pool mode -> Listener can add song
    final poolMsg = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.roleUpdate,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 3,
        senderId: 'h1',
        hostTimeNanos: 0,
        payload: {'poolMode': true},
      ),
      hostNowNanos: 1300000000,
    )!;
    guest.handleIncomingAsClient(ProtocolMessage.tryDecode(poolMsg.encode())!);
    expect(guest.state?.poolMode, isTrue);

    final addMsg = host.handleIncomingAsHost(
      ProtocolMessage(
        type: MessageType.command,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 4,
        senderId: 'g1',
        hostTimeNanos: 0,
        payload: {
          'action': 'add_song',
          'track': const SessionTrack(
            trackId: 't2',
            sha256: 'hash2',
            title: 'Guest Song',
            artist: 'Guest',
            durationMs: 90000,
            sizeBytes: 2000000,
            addedById: 'g1',
          ).toJson(),
        },
      ),
      hostNowNanos: 1400000000,
    )!;
    expect(addMsg.type, equals(MessageType.state));
    expect(host.state?.queue.length, equals(2));

    // Host promotes Guest to DJ -> Guest can now skip & set session volume
    host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.roleUpdate,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 5,
        senderId: 'h1',
        hostTimeNanos: 0,
        payload: {'targetId': 'g1', 'isDj': true},
      ),
      hostNowNanos: 1500000000,
    );
    final djSkip = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.command,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 6,
        senderId: 'g1',
        hostTimeNanos: 0,
        payload: {'action': 'skip', 'trackId': 't2', 'prefetched': true},
      ),
      hostNowNanos: 1600000000,
    )!;
    expect(djSkip.type, equals(MessageType.state));
    guest.handleIncomingAsClient(ProtocolMessage.tryDecode(djSkip.encode())!);
    expect(guest.state?.currentTrackId, equals('t2'));

    final volMsg = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.volume,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 7,
        senderId: 'g1',
        hostTimeNanos: 0,
        payload: {'sessionVolume': 0.55},
      ),
      hostNowNanos: 1700000000,
    )!;
    guest.handleIncomingAsClient(ProtocolMessage.tryDecode(volMsg.encode())!);
    expect(guest.state?.sessionVolume, closeTo(0.55, 0.001));

    // Host ends session -> guest receives clear ended event
    final endMsg = host.handleIncomingAsHost(
      const ProtocolMessage(
        type: MessageType.endSession,
        sessionId: 's1',
        sessionEpoch: 1,
        sequenceNumber: 8,
        senderId: 'h1',
        hostTimeNanos: 0,
      ),
      hostNowNanos: 1800000000,
    )!;
    final event = guest.handleIncomingAsClient(ProtocolMessage.tryDecode(endMsg.encode())!);
    expect(event?.kind, equals('ended'));
    expect(guest.state, isNull);
  });
}
