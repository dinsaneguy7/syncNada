# SyncNada — Complete User Guide & Project Overview

**SyncNada** is an offline multi-device synchronized music player for Android (Android 8.0+ / API 26+). It turns ordinary smartphones into one coordinated sound system so every connected phone plays the same locally stored music at the same moment through its built-in speaker or connected earphones—without internet access, accounts, or cloud servers.

---

## Table of Contents

1. [Downloading & Installing the APK](#1-downloading--installing-the-apk)
2. [Supported Audio Formats & Hardware Requirements](#2-supported-audio-formats--hardware-requirements)
3. [Connecting Phones Offline (No Internet Needed)](#3-connecting-phones-offline-no-internet-needed)
4. [Creating a Session (Host Guide)](#4-creating-a-session-host-guide)
5. [Joining a Session (Participant Guide)](#5-joining-a-session-participant-guide)
6. [Adding Music & Managing the Queue](#6-adding-music--managing-the-queue)
7. [Playback Controls & Late Joining](#7-playback-controls--late-joining)
8. [User Roles, Permissions & Host Voting](#8-user-roles-permissions--host-voting)
9. [Participant Volume Control & Privacy Consent](#9-participant-volume-control--privacy-consent)
10. [Bluetooth & Audio Output Calibration](#10-bluetooth-and-audio-output-calibration)
11. [Relay Mode (Extending to More Phones)](#11-relay-mode-extending-to-more-phones)
12. [Background Playback & Battery Settings](#12-background-playback--battery-settings)
13. [Network & Sync Diagnostics (Advanced)](#13-network--sync-diagnostics-advanced)
14. [Troubleshooting & Additional Documentation](#14-troubleshooting--additional-documentation)

---

## 1. Downloading & Installing the APK

SyncNada is built in the cloud via GitHub Actions—no local compiler setup is needed:

1. Open the repository on GitHub and go to the **Actions** tab.
2. Open the latest green **Build SyncNada Android APK & Run Tests** run.
3. Download the **`syncnada-release-apk`** artifact (recommended for real-device listening and timing accuracy; `syncnada-debug-apk` is only needed for developer debugging).
4. Or download via GitHub CLI:
   ```powershell
   gh run download -n syncnada-release-apk -D .\apk-release
   ```
5. Copy `app-release.apk` to each Android phone, tap it, and enable **Install unknown apps** when prompted.

---

## 2. Supported Audio Formats & Hardware Requirements

- **Minimum OS**: Android 8.0 (API 26) or newer.
- **Supported Audio Formats**: `MP3`, `AAC`, `M4A`, `WAV`, `FLAC`, `OGG` (stored locally on any host or authorized DJ phone).
- **Permissions Used**:
  - **Audio / Media (`READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE`)**: To scan and play your local songs.
  - **Nearby Wi-Fi / Location (`NEARBY_WIFI_DEVICES` / `ACCESS_FINE_LOCATION` on Android ≤12)**: Required by Android for local NSD session discovery.
  - **Notifications (`POST_NOTIFICATIONS`)**: Required on Android 13+ for background media controls and Host Voting action notifications.
  - **Bluetooth Connect (`BLUETOOTH_CONNECT`)**: To detect connected Bluetooth headphones/speakers for per-device latency calibration.
  - **Camera (`CAMERA`, optional)**: Only requested if you tap **Scan Session QR Code**.

---

## 3. Connecting Phones Offline (No Internet Needed)

SyncNada works completely offline using any local IP network:

### Option A: Phone Hotspot (Recommended Offline Setup)
1. On **one phone** (typically the Host, or any phone with good battery), turn on **Portable Wi-Fi Hotspot**. Mobile data does **not** need to be turned on.
2. Connect all other phones to that Wi-Fi hotspot.
3. If Android displays *"Connected without internet"* or asks *"Stay connected?"*, tap **Yes / Stay connected**. SyncNada binds its sockets directly to the local Wi-Fi network via `ConnectivityManager` so Android does not route traffic away over cellular data.

### Option B: Shared Local Wi-Fi Router
- Connect all phones to the same Wi-Fi router (even if the router has no internet uplink).

---

## 4. Creating a Session (Host Guide)

1. Open **SyncNada** on the coordinator phone.
2. Tap **Start Session (Host)**.
3. Enter a **Session Name** (for example, `Classroom Audio` or `Road Trip`).
4. Choose a **Session Template**:
   - **Classroom**: Only the Owner/Host controls playback; host voting and song suggestions are disabled by default.
   - **Party**: Participants can suggest/add songs, multiple DJs can manage the queue, and host voting is enabled.
   - **Trip**: Balanced continuous playback with voting and relay support enabled.
   - **Custom**: Customize individual toggles (**Allow Host Requests & Majority Voting**, **Allow Track Suggestions / DJ Uploads**, **Enable Relay Mode**).
5. Tap **Launch Session** and grant requested permissions when prompted.
6. Once inside the **Now Playing** screen, tap the **QR Code** icon in the top bar to display:
   - The scannable **QR Code** (contains IP, ports, PIN, and session token).
   - The **6-digit Session PIN** and **Host IP:Port** (for manual or nearby joining).

---

## 5. Joining a Session (Participant Guide)

1. On each joining phone, open **SyncNada** and tap **Join Session**.
2. First, choose your **remote volume permission** under **"Allow the host to control my volume?"** (off by default—see [Section 9](#9-participant-volume-control--privacy-consent)).
3. Connect using any of these 4 methods:
   - **QR Code (Fastest)**: Tap **Scan Session QR Code** and point the camera at the Host's QR sheet. No typing required.
   - **Nearby Sessions (mDNS/NSD)**: Wait a moment for **Nearby Sessions (Local Network)** to list active sessions, tap **Select**, enter the **6-digit Session PIN**, and tap **Connect**.
   - **Manual IP & PIN (Fallback)**: Enter the **6-digit Session PIN**, **Host IP** (e.g., `192.168.43.1`), and **Port** (default `8765`), then tap **Connect**.
   - **Recent Sessions**: On the Home screen under **Recent Sessions**, tap **Rejoin** if reconnecting to a previous host IP/PIN.

---

## 6. Adding Music & Managing the Queue

1. On **Now Playing**, tap **Add Music** (or open **Queue (N)** → **Add Songs**).
2. The **Device Music** sheet automatically scans all supported songs on your phone (`MediaStore`):
   - Use the **Search songs or artists...** bar to filter quickly.
   - Tap individual checkboxes, or tap **Select All (N)** to queue your entire filtered library at once.
   - Tap **Add (K)** to import and distribute them.
   - If a song is stored in a folder not indexed by Android's media library (e.g., an external drive or custom folder), tap **Browse Files** to open Android's system file picker (`ACTION_OPEN_DOCUMENT`).
3. **File Distribution & Caching**:
   - Tracks are hashed with **SHA-256** and cached locally—devices never re-download a song they already have cached.
   - Interrupted downloads automatically resume using HTTP `206 Partial Content` byte ranges.
   - Files larger than **50 MB** (such as long lossless FLAC/WAV tracks) trigger a large-file warning because they take longer to transfer over Wi-Fi.
   - If a **DJ** or authorized **Co-Host** adds a song stored on their own phone, SyncNada uploads it to the Coordinator and distributes it across the session.
4. **Reordering & Selecting**:
   - Open **Queue (N)**, drag the handle on the right of any song to reorder, or tap any song to jump to it immediately.

---

## 7. Playback Controls & Late Joining

- **Transport Controls**: Play/Pause, Next, Previous, Seek slider, Shuffle, and Repeat (`OFF` → `ALL` → `ONE`).
- **Continuous Gapless Transitions**: When a song ends, the Coordinator automatically schedules and starts the next queued song using a future host-time timestamp, while devices prefetch the upcoming track in the background.
- **Late Joining**: If a phone joins halfway through a track (or finishes downloading slightly after the host starts), it automatically calculates the live host timeline position and starts playing at the exact synchronized point without interrupting anyone else.
- **Disconnection Recovery**: If a participant temporarily loses Wi-Fi, it keeps playing locally using its last reliable clock offset and reconnects automatically with exponential backoff.

---

## 8. User Roles, Permissions & Host Voting

Open **Participants** (group icon in the top-right of **Now Playing**) to view connected devices, sync health, output routes, and roles.

### Role Capabilities (Enforced on the Coordinator)
| Role | Control Playback & Queue | Add / Suggest Songs | Promote / Demote Roles | Remove Devices & Policy |
| :--- | :--- | :--- | :--- | :--- |
| **OWNER** | Yes | Yes | All roles | Yes |
| **PRIMARY_HOST** | Yes | Yes | `CO_HOST`, `DJ`, `LISTENER` | Non-Owner/Host devices |
| **CO_HOST** | Yes | Yes | No | No |
| **DJ** | Yes (reorder if policy allows) | Yes | No | No |
| **LISTENER** | No | Only if suggestions enabled | No | No |

### Direct Role Management
- The **Owner** or **Primary Host** can tap **Change Role** on any participant to make them `PRIMARY_HOST`, `CO_HOST`, `DJ`, or `LISTENER`, or tap **Remove** to disconnect them.

### Requesting Host Privileges & Majority Voting
1. Any participant can tap **Request to become Host** on the **Now Playing** screen (when enabled by session policy).
2. All other eligible connected phones receive both an **in-app voting banner** and a **system notification with Accept / Reject buttons** showing live progress (e.g., *"Alex wants to become Host — 4 of 7 participants accepted."*).
3. **Voting Rules**:
   - Each eligible connected device gets **1 vote**; duplicate votes are rejected.
   - **> 50% Accept** passes immediately; **majority Reject** fails immediately.
   - Votes expire after **30 seconds** if no majority is reached; rejected requesters enter a **60-second cooldown**.
   - In **2-device** sessions, the existing host decides directly.
   - When a host change succeeds (or if the Primary Host disconnects and an automatic election promotes a replacement), **music continues playing without restarting**.

---

## 9. Participant Volume Control & Privacy Consent

Remote volume control is **strictly opt-in and OFF by default**. No host or DJ can ever change your volume without active permission, and the receiving phone independently enforces all rules:

1. Configure your preference on **Join Session** or anytime via **Options (⋮) → Volume Permissions**:
   - **Don't allow**: Rejects all remote volume commands.
   - **Allow lower-only control**: Authorized controllers can lower your app output volume, never raise it.
   - **Allow lower and raise control**: Set a **Maximum permitted volume** slider; any remote command above your cap is clamped.
2. When a controller adjusts your volume, SyncNada ramps your app gain smoothly over ~300 ms (never breaking audio sync) and displays a **"Volume set by host"** banner with a one-tap **"Take back control"** button.
3. Consent is bound strictly to the current Primary Host—it automatically clears if you leave, revoke permission, or a different Host takes over.

---

## 10. Bluetooth and Audio Output Calibration

Different speakers, wired earphones, and Bluetooth codecs introduce different hardware audio delays. Calibration is **100% local to your phone** and can never be modified remotely by a host or participant.

1. Open **Options (⋮) → Audio Calibration** (or the tune icon on the Home screen).
2. SyncNada automatically detects your active output route (**Phone Speaker**, **Wired**, **Bluetooth**, or **USB Audio**) via Android's `AudioDeviceCallback`.
3. Enable **Click-Track Alignment Test** to play a 1 kHz metronome click every 500 ms aligned to the host timeline.
4. Adjust the **Offset** (`-300 ms` to `+500 ms` in `5 ms` increments using the slider or `-5 ms` / `+5 ms` buttons):
   - **Positive (`+`) values** advance playback on this phone to compensate for Bluetooth delay so sound hits your ears at the same instant as phone speakers.
   - **Negative (`-`) values** delay playback if this device plays slightly early.
5. Each output device's calibration profile is saved independently and automatically re-applied whenever that Bluetooth headset or wired device reconnects.

> **Note**: Because Bluetooth codec buffering (SBC, AAC, aptX, LDAC) and headphone DSP latencies vary across hardware models, manual calibration helps align devices closely, though identical sample-exact sync across all Bluetooth headphones cannot be guaranteed by Android hardware.

---

## 11. Relay Mode (Extending to More Phones)

When a single hotspot cannot comfortably hold all phones, SyncNada supports a tree-based **Relay Mode** (configurable up to **3 relay levels** and **6 child devices per relay**):

1. Open **Options (⋮) → Settings & Debug** on a capable participant device and check **Relay Node Mode**.
2. SyncNada tests actual hardware/OS capabilities (`WifiManager.isStaApConcurrencySupported()` on Android 11+ and Wi-Fi Direct support) and **never simulates relay mode** when hardware does not support it.
3. If enabled, the relay node forwards sync messages, playback commands, and cached audio files to its children while tracking accumulated hop uncertainty. If a relay disconnects, children keep playing using their clock offset and reassign to another parent.

---

## 12. Background Playback & Battery Settings

SyncNada runs an Android **Media Playback Foreground Service** with `PARTIAL_WAKE_LOCK`, `WifiLock`, and `AudioFocus` management:

- Playback continues when the screen turns off, locks, or you switch apps.
- On incoming phone calls (`AUDIOFOCUS_LOSS_TRANSIENT`), local audio pauses cleanly without disrupting other phones, and automatically resyncs to the live host timeline when the call ends.
- **Recommended**: Open **Settings & Diagnostics → Background Playback Battery Optimization → Configure** and allow unrestricted battery usage—especially on Xiaomi, Oppo, Realme, Vivo, Huawei, or Samsung phones—so the OS does not kill sync in the background.

---

## 13. Network & Sync Diagnostics (Advanced)

Technical telemetry is hidden from normal screens by default. To inspect real-time engine metrics:

1. Open **Settings & Diagnostics** (from Home gear icon or **Options (⋮) → Settings & Debug**).
2. Toggle **Show Network & Sync Debug Telemetry** ON.
3. View live **Clock Offset**, **Best / Median RTT**, **Sync Uncertainty (±ms)**, **Measured Drift (ms)**, **Playback Speed**, **Hard Seeks**, **Buffer Health**, **Audio Output Route**, **STA/AP Concurrency**, and **Recent Engine Events**.

---

## 14. Troubleshooting & Additional Documentation

- **Phones say "No Internet" on Hotspot**: Normal for offline sessions—tap *Stay connected* if Android prompts.
- **Can't see songs in Device Music**: Grant Media/Audio permission when prompted, tap **Rescan Device**, or tap **Browse Files** to pick songs via Android's file picker.
- **Audio drifts slightly on Bluetooth**: Open **Audio Calibration**, turn on the **Click-Track Alignment Test**, and increase the `+ms` offset until clicks line up with the host phone speaker.

For technical specifications and test plans, see:
- [ARCHITECTURE.md](ARCHITECTURE.md)
- [PROTOCOL.md](PROTOCOL.md)
- [SYNC_ENGINE.md](SYNC_ENGINE.md)
- [PERMISSIONS.md](PERMISSIONS.md)
- [RELAY_MODE.md](RELAY_MODE.md)
- [TESTING.md](TESTING.md)
- [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md)
