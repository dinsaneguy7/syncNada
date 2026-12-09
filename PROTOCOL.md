# SyncNada Networking Protocol

## Transport

- **Control & Clock Sync**: WebSocket (`ws://<hostIp>:<wsPort>`, default `8765`).
- **Audio File Transfer**: HTTP/1.1 (`http://<hostIp>:<httpPort>`, default `8766`) with `Authorization: Bearer <sessionToken>`.
- **Local Discovery**: Android NSD (`_syncnada._tcp.`) with TXT attributes (`sname`, `http`, `mode`, `host`).

## Authentication

- Client sends `AUTH_JOIN`:
  ```json
  {
    "type": "AUTH_JOIN",
    "deviceId": "uuid",
    "deviceName": "Pixel 8",
    "pin": "123456",
    "token": "optional-qr-token",
    "relayCapable": false,
    "outputRoute": "Speaker"
  }
  ```
- Coordinator verifies `pin` or `token`, registers socket, and replies `AUTH_OK` with `sessionToken`, `httpPort`, and complete `SessionStateSnapshot`.

## Playback Command Envelope (`PLAYBACK_CMD`)

Every playback state mutation includes:
- `sessionId`
- `sessionEpoch`
- `sequenceNumber` (strictly monotonic)
- `senderDeviceId`
- `commandType` (`SELECT_TRACK`, `PLAY`, `PAUSE`, `SEEK`, `SET_MODE`, `STOP`)
- `trackId`
- `scheduledHostTimeNanos`
- `trackPositionMs`
- `playbackState`
- `shuffle`, `repeatMode`

Receivers enforce `CommandFence`, rejecting stale epochs, duplicate `(epoch, sequenceNumber)` pairs, and out-of-order commands.

## Clock Sync (`SYNC_PING` / `SYNC_PONG`)

- Client sends `{ "type": "SYNC_PING", "seq": 1, "t1": <elapsedRealtimeNanos> }`.
- Server immediately stamps `t2` on receipt and `t3` on reply: `{ "type": "SYNC_PONG", "seq": 1, "t1": ..., "t2": ..., "t3": ... }`.

## Audio File Transfer

- `GET /tracks/<sha256>` with optional `Range: bytes=<offset>-` returning `206 Partial Content`.
- `POST /tracks/upload` with `X-Track-Sha256` header for DJ/participant track submission to the coordinator.
- Requests without a valid `Bearer` session token receive `401 Unauthorized`.
