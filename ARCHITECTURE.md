# SyncNada Architecture

## High-Level Layers

1. **Flutter UI (`lib/`)**:
   - Material 3 light/dark interface (`HomeScreen`, `CreateSessionScreen`, `JoinSessionScreen`, `NowPlayingScreen`, `ParticipantsScreen`, `CalibrationScreen`, `VolumePermissionsScreen`, `SettingsAndDebugScreen`).
   - Communicates via `SyncBridge` (`MethodChannel` `com.syncnada.app/methods` + `EventChannel` `com.syncnada.app/events`).
2. **Native Engine Coordinator (`SyncNadaEngine.kt`)**:
   - Owns session lifecycle, role/command authorization, state snapshots, prefetch scheduling, and event emission.
3. **Audio & Synchronization (`audio/`, `sync/`)**:
   - `AudioDecoder`: `MediaExtractor` + `MediaCodec` PCM decoding for MP3, AAC, M4A, WAV, FLAC, OGG + `MediaMetadataRetriever`.
   - `SyncAudioPlayer`: `AudioTrack` (`MODE_STREAM`), `AudioTimestamp` playhead measurement, scheduled future `hostTimeNanos` playback start, 300 ms gain ramp, click-track generator.
   - `ClockSynchronizer`: NTP ping/pong batch filter and offset/uncertainty estimator.
   - `DriftCorrector`: Deadband (`±4 ms`), smooth speed resampling, and hard-seek threshold (`80 ms`).
   - `AudioOutputMonitor`: `AudioDeviceCallback` + `SharedPrefsCalibrationStore`.
4. **Networking & Caching (`network/`, `cache/`, `relay/`)**:
   - `NetworkBindingHelper`: `ConnectivityManager` local socket binding & `WifiManager.isStaApConcurrencySupported()` check.
   - `NsdDiscoveryManager`: `_syncnada._tcp.` mDNS broadcast and discovery.
   - `LocalHttpFileServer`: Authenticated HTTP/1.1 `Range` server & DJ upload receiver.
   - `SessionWebSocketServer` & `SessionWebSocketClient`: Low-latency control + fast-path `SYNC_PING`/`SYNC_PONG` + exponential backoff reconnect.
   - `RelayTopologyManager`: Tree topology (depth <= 3, children <= 6) and failover reassignment.
5. **Android Background Integration (`service/`)**:
   - `SyncNadaService`: `ForegroundService` (`mediaPlayback|connectedDevice`), `PARTIAL_WAKE_LOCK`, `WifiLock`, `AudioFocusRequest` phone-call recovery, MediaStyle + Vote notifications.
