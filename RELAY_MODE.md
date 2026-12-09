# Relay Mode (`RELAY_MODE.md`)

## Tree Topology (`RelayTopologyManager`)

```text
Primary Host (Depth 0)
 ├── Relay A (Depth 1)
 │    ├── Participant 1 (Depth 2)
 │    └── Participant 2 (Depth 2)
 └── Relay B (Depth 1)
      └── Participant 3 (Depth 2)
```

- Default configurable limits: **max 6 children per relay**, **max 3 relay levels**.
- Relays forward playback commands, forward/proxy `SYNC_PING`/`SYNC_PONG` using their own synchronized host-time estimate, and serve cached tracks from `LocalHttpFileServer`.
- Accumulated synchronization uncertainty is tracked across hops (`parentUncertainty + linkUncertainty`).

## Hardware Capability Detection

- `NetworkBindingHelper` checks `WifiManager.isStaApConcurrencySupported()` (API 30+) and `PackageManager.FEATURE_WIFI_DIRECT`.
- Relay server mode is only activated when hardware/OS capabilities permit; SyncNada never simulates hardware concurrency that does not exist.

## Failure Recovery

- If a relay node disconnects, `RelayTopologyManager.handleRelayDisconnect()` detaches the node and selects fallback parents for orphaned children.
- Children continue local playback using their retained clock offset and reconnect via `SessionWebSocketClient` exponential backoff without restarting the song.
- If the Primary Host departs, `RoleManager.electReplacementHost()` deterministically promotes an eligible replacement while preserving the session timeline.
