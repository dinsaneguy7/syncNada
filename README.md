# SyncPlay — Offline Multi-Phone Music Player

**SyncPlay** is a simple, dark-themed offline Android music player (`MX Player` + `SHAREit` style) with **"Listen together"**: multiple phones play the same local song at the same time through their own speakers or earphones, with no internet, accounts, QR codes, or PINs.

---

## Installing the App

1. Download **`app-release.apk`** from the latest green **SyncPlay CI** workflow (`syncplay-release-apk` artifact) or GitHub Release.
2. Open `app-release.apk` on each Android 8.0+ phone, allow **Install unknown apps** if asked, and tap **Install**.

---

## How to Use SyncPlay

### 1. Offline Music Player (No Session Needed)
- Open **SyncPlay** → the **Music** screen scans all songs stored on your phone (`MP3`, `AAC`, `M4A`, `WAV`, `FLAC`, `OGG`).
- Search by song or artist, tap any track to play immediately, and control playback from the bottom mini player or lock-screen media notification.

### 2. Listen Together (Zero-Friction Host & Join)
1. **Connect phones offline**: Turn on **Portable Hotspot** on the Host phone (no mobile data required) and connect the other phones to it—or put all phones on the same Wi-Fi router. If Android says *"Connected without internet"*, tap **Stay connected**.
2. **Host**: Tap **Listen together** (orange button) → **Start (Host)**.
3. **Guests**: Tap **Listen together** → **Join** → tap the nearby session on screen. **No PIN or QR required.**
4. Clock sync (`>= 8` NTP samples every 10 s) and sample-level drift correction run automatically in the background with **no manual sync button**.

### 3. Player, Roles & Volume
- **Everyone** slider: Session master gain controlled by the Host and DJs (never raises your phone louder than your own **My volume** slider).
- **My volume** slider: Always unlocked for your own phone.
- **People** button: Host can toggle **Pool mode** (lets Listeners add songs), toggle **DJ** per person (lets them add/skip/seek/move Everyone volume), remove a person, or **End session** (cleanly stops everyone's session).
- Restricted controls stay visible in place, dimmed with a clear one-line explanation.

### 4. Earphone Delay & Diagnostics
- **Settings → Earphone delay**: One optional `0–500 ms` slider saved automatically per connected Bluetooth/wired device.
- **Settings → Diagnostics**: View live clock offset, RTT, drift, buffer health, tree depth, output device, and copy logs.

---

## Repository Layout

- `app/` — Flutter UI + Kotlin native engine (`AudioEngine`, `MediaService`, `RouteWatcher`, `LanTransport`, `WifiBinder`, `NearbyBridge`, `HotspotBridge`)
- `packages/syncplay_core/` — Pure Dart protocol, permissions, clock sync, relay tree, scheduler, and transfer core
- `tools/` — 100-phone simulation (`simulate_network.dart`) and WAV onset analyzer (`analyze_recording.py`)
- `docs/` — [DECISIONS.md](docs/DECISIONS.md), [FIELD_TESTS.md](docs/FIELD_TESTS.md), [KNOWN_ISSUES.md](docs/KNOWN_ISSUES.md), [SETUP.md](docs/SETUP.md)
