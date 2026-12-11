import 'package:syncplay_core/syncplay_core.dart';
import 'package:test/test.dart';

void main() {
  group('Co-host, Host Transfer, Voting, Local Pause & Sync Logs', () {
    test('PermissionPolicy allows coHost management but only host can transfer/end', () {
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.coHost,
          action: PermissionAction.toggleDj,
          poolMode: false,
        ).allowed,
        isTrue,
      );
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.coHost,
          action: PermissionAction.transferHost,
          poolMode: false,
        ).allowed,
        isFalse,
      );
      expect(
        PermissionPolicy.evaluate(
          role: SessionRole.host,
          action: PermissionAction.transferHost,
          poolMode: false,
        ).allowed,
        isTrue,
      );
      expect(SessionRole.fromWire('co_host'), SessionRole.coHost);
    });

    test('SyncController local pause toggles without affecting session', () {
      final controller = SyncController(
        localDeviceId: 'listener-1',
        localDeviceName: 'Listener',
      );
      expect(controller.isLocalPaused, isFalse);
      controller.setLocalPaused(true);
      expect(controller.isLocalPaused, isTrue);
      controller.setLocalPaused(false);
      expect(controller.isLocalPaused, isFalse);
    });

    test('SyncController.transferHost promotes target and demotes old host to coHost', () {
      final host = SyncController(
        localDeviceId: 'host-1',
        localDeviceName: 'Host',
      );
      host.startHostSession(
        sessionId: 'sess-1',
        sessionName: 'Party',
        hostNowNanos: 1000,
      );
      host.applyRemoteSnapshot(
        host.state!.copyWith(
          peers: [
            ...host.state!.peers,
            const SessionPeer(
              deviceId: 'peer-2',
              name: 'Maya',
              role: SessionRole.dj,
            ),
          ],
        ),
      );

      final msg = host.transferHost(
        targetDeviceId: 'peer-2',
        hostNowNanos: 3000,
      );
      expect(msg, isNotNull);
      expect(msg!.type, MessageType.hostTransfer);
      expect(host.state!.hostDeviceId, 'peer-2');
      expect(host.state!.epoch, 2);
      expect(
        host.state!.peers.firstWhere((p) => p.deviceId == 'host-1').role,
        SessionRole.coHost,
      );
      expect(
        host.state!.peers.firstWhere((p) => p.deviceId == 'peer-2').role,
        SessionRole.host,
      );
    });

    test('SyncController.tallyHostVotes picks majority and breaks ties deterministically', () {
      final controller = SyncController(
        localDeviceId: 'host-1',
        localDeviceName: 'Host',
      );
      controller.startHostSession(
        sessionId: 'sess-1',
        sessionName: 'Party',
        hostNowNanos: 1000,
      );
      controller.applyRemoteSnapshot(
        controller.state!.copyWith(
          peers: [
            ...controller.state!.peers,
            const SessionPeer(
              deviceId: 'dj-1',
              name: 'DJ',
              role: SessionRole.dj,
            ),
            const SessionPeer(
              deviceId: 'cohost-1',
              name: 'CoHost',
              role: SessionRole.coHost,
            ),
          ],
        ),
      );

      // Tie: 1 vote for dj-1, 1 vote for cohost-1 -> coHost wins
      expect(
        controller.tallyHostVotes({'p1': 'dj-1', 'p2': 'cohost-1'}),
        'cohost-1',
      );
    });

    test('formatUserSyncStatus produces plain-English sync messages', () {
      expect(
        SyncController.formatUserSyncStatus(2.0, networkRttMs: 16.0),
        'In sync with host (±2 ms) (network delay ~8 ms)',
      );
      expect(
        SyncController.formatUserSyncStatus(14.0),
        'Your phone is 14 ms ahead of the host',
      );
      expect(
        SyncController.formatUserSyncStatus(-12.0, networkRttMs: 10.0),
        'Your phone is 12 ms behind the host (network delay ~5 ms)',
      );
    });
  });
}
