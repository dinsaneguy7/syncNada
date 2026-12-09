# Architectural Decisions (`DECISIONS.md`)

1. **Monorepo Structure (`app/`, `packages/syncplay_core/`, `tools/`, `docs/`)**:
   - Pure-Dart synchronization, protocol, role permissions, relay tree, scheduler, and transfer logic live in `packages/syncplay_core` so `dart test` runs fast with >=85% coverage in CI without needing an Android emulator.
   - Flutter UI lives in `app/` with a dark SHAREit + VLC + MX Player aesthetic (`#16161A` background, `#222228` cards, `#FF8800` accent, `#2A2A31` locked state).
   - Native Android audio, foreground service, MediaStore scan, Wi-Fi binding, mDNS, Nearby Connections, and Hotspot relay bridge live in `app/android/app/src/main/kotlin/com/syncplay/app/`.

2. **Package ID & App Identity**:
   - App Name: `SyncPlay`
   - Android Application ID / Namespace: `com.syncplay.app` (`minSdk = 26`, `targetSdk` from Flutter template).
   - No QR codes, no PINs, no accounts, no host voting, no calibration wizard.

3. **Pure-Kotlin RFC 6455 WebSocket + HTTP Range Server (`LanTransport.kt`)**:
   - Replaces third-party Java WebSocket server libraries with a dependency-free `ServerSocket` RFC 6455 WebSocket server + authenticated HTTP/1.1 Range server, eliminating R8/ProGuard ART verification issues in release APKs while pairing cleanly with `OkHttpClient` on clients.

4. **Sample-Level Drift Correction (`SampleDriftResampler.kt`)**:
   - Instead of relying on `AudioTrack.setPlaybackParams()` (whose Sonic resampler varies across OEM DSPs), `AudioEngine` uses `AudioTrack.getTimestamp()` and performs sample-level frame drop/insert (with 1-frame linear smoothing) for drifts between `4 ms` and `100 ms`, reserving hard seeks solely for drifts above `100 ms`.

5. **NTP Clock Synchronization (`ClockSync`)**:
   - Collects batches of at least 8 `ping`/`pong` samples, retains the lowest-RTT sample (`RTT = (t4 - t1) - (t3 - t2)`), repeats every 10 seconds, and applies monotonic `SystemClock.elapsedRealtimeNanos()` stamps.

6. **Role & Volume Enforcement**:
   - Roles (`Host`, `DJ`, `Listener`) and `Pool mode` are enforced authoritatively by the Host in both `syncplay_core` (`PermissionPolicy`) and `SyncPlayEngine`.
   - Every role renders the identical UI layout; restricted controls remain visible in a dimmed `#2A2A31` state with an explicit one-line reason.
   - `Session volume` acts only as an app output gain multiplier capped below the device's local `My volume` setting (`300 ms` smooth ramp).

7. **Foreground Service & Clean Exit (`MediaService.kt`)**:
   - Uses `foregroundServiceType="mediaPlayback"` only (avoids Android 14+ `connectedDevice` runtime-permission crash on session start).
   - `onTaskRemoved()` (swiping app from Recents) or tapping **Leave** in the notification immediately stops playback, leaves/ends the session, and stops the service.

8. **Capability-Checked Relay & Nearby Bridge**:
   - `HotspotBridge` checks `WifiManager.isStaApConcurrencySupported()` (API 30+) before allowing a device to act as a relay node (`maxDepth = 3`, `maxChildren = 6`).
   - `NearbyBridge` wraps `com.google.android.gms:play-services-nearby` cleanly behind `Transport` capability checks so devices without Play Services still operate normally over LAN/Hotspot.
