# SyncNada

**SyncNada** is a fully offline, multi-device synchronized music player for Android. It turns ordinary smartphones into a coordinated distributed speaker or synchronized personal-earphone listening system without internet access, accounts, or cloud servers.

## Key Capabilities

- **100% Offline Operation**: Works over Wi-Fi, mobile hotspot, or local LAN with `ConnectivityManager` socket binding (handling Android's "No Internet" Wi-Fi routing traps).
- **Native Kotlin Audio & Sync Engine**: Built directly on `MediaExtractor`, `MediaCodec`, `AudioTrack`, `AudioTimestamp`, and `SystemClock.elapsedRealtimeNanos()`.
- **NTP-Style Clock Sync & Drift Correction**: Collects >=8 ping/pong samples per batch, rejects RTT outliers, resyncs every 10 seconds, and uses pitch-preserved `PlaybackParams` resampling (`0.982x–1.018x`) with hard-seek fallback.
- **Per-Device Audio Output Calibration**: `AudioDeviceCallback` detects Speaker, Wired, Bluetooth, and USB routes and stores local-only latency profiles (`-300 ms` to `+500 ms` in `5 ms` steps) with a 1 kHz click-track generator.
- **Authenticated Local Distribution & Caching**: Content-addressed SHA-256 cache, HTTP `206 Partial Content` resumable transfers, next-track prefetching, cancellation on song change, and >50 MB warnings.
- **Roles, Majority Voting & Consent-Based Volume**: `Owner`, `Primary Host`, `Co-Host`, `DJ`, and `Listener` enforced server-side; 30s majority host voting; opt-in remote volume control (`Don't allow` / `Lower-only` / `Lower & raise`) with instant local override.
- **Tree Relay Mode**: Extends sessions up to 3 relay levels (max 6 children/relay) when hardware supports concurrency, with orphan recovery.
- **Cloud APK Builds via GitHub Actions**: No local Android/Gradle build required on your laptop — push to GitHub and download `syncnada-debug-apk` / `syncnada-release-apk` artifacts from Actions.

## Cloud Build (GitHub Actions)

1. Push this repository to `https://github.com/dinsaneguy7/syncNada.git`.
2. Open the **Actions** tab on GitHub and select **Build SyncNada Android APK & Run Tests**.
3. Once finished, download **syncnada-release-apk** or **syncnada-debug-apk** from the workflow artifacts.
4. Install `app-release.apk` or `app-debug.apk` on Android 8.0+ (API 26+) phones.
