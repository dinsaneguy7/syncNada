# SyncNada — User Guide & Feature Manual

**SyncNada** turns multiple Android smartphones (Android 8.0+) into one synchronized sound system—completely offline, with zero internet connection, accounts, or external speakers required.

---

## 1. Installing the App (After Download)

Once you have downloaded **`app-release.apk`** onto your Android phones:

1. Tap **`app-release.apk`** in your phone's **Files** or **Downloads** app.
2. If Android prompts *"For your security, your phone isn't allowed to install unknown apps from this source"*, tap **Settings** → enable **Allow from this source** → go back and tap **Install**.
3. Open **SyncNada** on every phone that will join the session.
4. *(Recommended)* On each phone, open **Settings (gear icon, top-right)** → **Device Display Name**, enter a recognizable name (e.g., `Teacher Phone`, `Alex Pixel`, `Car Dash`), and tap the checkmark (`✓`) to save.
5. *(Recommended for long playback)* In **Settings → Background Playback Battery Optimization**, tap **Configure** and choose **Unrestricted** / **Don't optimize** so Android does not pause playback when the screen locks.

---

## 2. Offline Network Setup (Do This Before Starting)

SyncNada works 100% offline over any local Wi-Fi network. Pick **one** of these two setups:

### Setup A: Phone Hotspot (Works Anywhere — Classrooms, Trips, Outdoors)
1. On **one phone** (usually the Host), open Android **Settings → Hotspot & Tethering → Portable Wi-Fi Hotspot** and turn it **ON**. Mobile data does **not** need to be enabled.
2. On **all other phones**, open Android **Wi-Fi** settings and connect to that hotspot.
3. If Android shows *"Connected without internet"* or pops up *"Wi-Fi has no internet access — stay connected?"*, tap **Yes / Stay connected**. SyncNada binds directly to the Wi-Fi interface so Android does not route session traffic away over cellular data.

### Setup B: Shared Wi-Fi Router (With or Without Internet)
- Connect all phones to the same local Wi-Fi network.

---

## 3. Quick Start: How to Use SyncNada

### For the Person Hosting (Playing Music)
1. Open **SyncNada** and tap **Start Session (Host)**.
2. Enter a **Session Name** and pick a **Session Template** (`Classroom`, `Party`, `Trip`, or `Custom`).
3. Tap **Launch Session** and allow the requested permissions.
4. Tap the **QR Code** icon in the top-right bar so others can scan and join, or read out the **6-digit PIN**.
5. Tap **Add Music** to pick songs from your phone. Playback starts automatically in sync across all connected phones.

### For Everyone Joining
1. Open **SyncNada** and tap **Join Session**.
2. Choose whether to allow the Host to adjust your volume under **"Allow the host to control my volume?"** (set to **Don't allow** by default).
3. Tap **Scan Session QR Code** and scan the Host's screen—or select the session under **Nearby Sessions**, enter the **6-digit PIN**, and tap **Connect**.
4. Put your phone on a table for distributed speaker audio, or plug in / pair your earphones to listen privately in sync.

---

## 4. Complete Feature Guide (Description, Purpose & Setup)

### 4.1 Session Templates (`Classroom`, `Party`, `Trip`, `Custom`)
- **Description**: Pre-configured rule presets that define who can control music, add songs, vote for Host, or act as a relay.
- **Purpose**: Lets you launch the right session rules in one tap without configuring individual permissions manually.
  - **Classroom**: Only the Owner/Teacher controls playback; Host voting and listener song suggestions are turned off.
  - **Party**: Listeners can suggest/upload songs, DJs can reorder the queue, and participants can vote on Host changes.
  - **Trip**: Designed for road trips with continuous playback priority, voting, and relay support enabled.
  - **Custom**: Lets you toggle **Allow Host Requests & Majority Voting**, **Allow Track Suggestions / DJ Uploads**, and **Enable Relay Mode** individually.
- **Setup**: On the Home screen, tap **Start Session (Host)** → select one of the four **Session Template** tabs → adjust switches if needed → tap **Launch Session**.

---

### 4.2 Multi-Method Session Joining (QR Code, Nearby Hosts & Peers, PIN, Manual IP, Rejoin)
- **Description**: Automatically discovers both **Hosts** and connected **Peers** on the local Wi-Fi network, alongside QR scanning, manual IP fallback, and one-tap rejoining from history. All clock synchronization runs automatically in the background with **no manual sync button**.
- **Purpose**: Lets guests join in one tap without typing IPs or PINs in Party/Trip sessions, while still supporting PIN protection in Classroom/Custom sessions.
- **Setup**:
  - **QR Code**: Host taps **Show QR** (or the QR icon on **Now Playing**); Guest taps **Join Session → Scan Session QR Code** and joins immediately.
  - **Nearby Hosts & Peers (1-Tap Join)**: Both the Host and connected Peers advertise over mDNS (`_syncnada._tcp`) with **`HOST`** or **`PEER`** badges. Guest opens **Join Session**, sees nearby Hosts and Peers under **Nearby Hosts & Peers**, and taps **Join** (connects immediately in Party/Trip, or asks for the 6-digit PIN if **Require PIN for Nearby Devices** is enabled).
  - **Manual IP & PIN**: On **Join Session**, expand **Manual IP & PIN Fallback**, enter the Host's IP, Port (`8765`), and optional PIN, then tap **Connect**.
  - **Recent Sessions**: On the **Home** screen under **Recent Sessions**, tap **Rejoin**.

---

### 4.3 Device Music Library, Batch Import & File Picker
- **Description**: Built-in audio scanner (`MP3`, `AAC`, `M4A`, `WAV`, `FLAC`, `OGG`) with search, **Select All**, and system file browser fallback.
- **Purpose**: Lets you queue your entire phone library in seconds or pick individual tracks stored in custom folders or SD cards.
- **Setup**:
  1. On **Now Playing**, tap **Add Music** (or open **Queue → Add Songs**).
  2. Grant the Audio/Media permission when prompted. All indexed songs appear under **Device Music (N)**.
  3. Type in **Search songs or artists...** to filter, tap individual checkboxes or **Select All (N)**, then tap **Add (K)**.
  4. If a file isn't listed (for example in a hidden/Downloads/OTG folder), tap **Browse Files** to open Android's system file picker and multi-select files manually.

---

### 4.4 Synchronized Music Player, Continuous Queue & Song Distribution
- **Description**: Native low-level audio playback (`MediaCodec` + `AudioTrack`) synchronized across all phones using NTP-style clock alignment and scheduled future timestamps.
- **Purpose**: Keeps speakers and earphones aligned without audible echoes, automatically transitions gaplessly from song to song, and avoids re-downloading tracks already on a phone.
- **Setup & Behavior**:
  - **Play / Pause / Next / Previous / Seek**: Available on **Now Playing** for `OWNER`, `PRIMARY_HOST`, `CO_HOST`, and `DJ` roles.
  - **Shuffle & Repeat**: Tap the Shuffle icon or Repeat icon (`OFF` → `ALL` → `ONE`) on **Now Playing**.
  - **Reorder or Jump in Queue**: Tap **Queue (N)** → drag the handle (`=`) beside any track to reorder, or tap any track to play it immediately.
  - **Smart Caching & >50 MB Warning**: Songs are verified with **SHA-256** and cached locally so repeat plays or rejoins skip downloading. Files over **50 MB** show a warning notice since large lossless files take longer over Wi-Fi.
  - **DJ Uploads**: When an authorized DJ or participant adds a song stored on their own phone, SyncNada automatically uploads it to the Host and shares it with everyone else.

---

### 4.5 Late Joining & Automatic Reconnection
- **Description**: New or temporarily disconnected phones automatically sync to the exact live timestamp of the currently playing song.
- **Purpose**: Allows latecomers to join halfway through a song—or recover from brief Wi-Fi drops—without restarting or interrupting music for anyone else.
- **Setup**: Fully automatic. When you join mid-song, SyncNada syncs your clock, downloads or loads the cached track, seeks to the live host position, and starts playing in sync. If Wi-Fi drops temporarily, the phone continues playing locally and resyncs upon reconnection.

---

### 4.6 User Roles & Participant Management
- **Description**: Server-enforced permission tiers (**OWNER**, **PRIMARY_HOST**, **CO_HOST**, **DJ**, **LISTENER**) visible and manageable from the **Participants** screen.
- **Purpose**: Prevents unauthorized listeners from skipping songs or hijacking a classroom/party playlist while letting trusted friends co-DJ.
- **Role Abilities**:
  - **OWNER**: Full control—manage playback/queue, assign or revoke any role, remove devices, and enforce policies.
  - **PRIMARY_HOST**: Controls playback/queue, promotes or demotes `CO_HOST`/`DJ`/`LISTENER`, and removes non-Owner devices.
  - **CO_HOST**: Controls playback/queue and participates in management.
  - **DJ**: Adds songs, skips, pauses/resumes, seeks, and reorders the queue (if enabled by session policy).
  - **LISTENER**: Listens, adjusts own local volume and Bluetooth calibration, suggests songs (if enabled), and can request Host privileges (if enabled).
- **Setup**: Tap the **Participants** group icon (top-right of **Now Playing**). As Owner or Primary Host, tap **Change Role** on any device to promote/demote it, or tap **Remove** to disconnect it.

---

### 4.7 Host Requests, Majority Voting & Automatic Host Takeover
- **Description**: Democratic in-session voting system for participants to request Host control, plus automatic fallback election if the Primary Host disconnects.
- **Purpose**: Lets groups hand off DJ/Host control smoothly without restarting the current song or tearing down the session.
- **Setup & Rules**:
  1. Tap **Request to become Host** near the bottom of **Now Playing** (when voting is enabled).
  2. Other eligible connected phones receive both an **in-app voting card** and a **system notification with Accept / Reject buttons** showing live votes (e.g., *"4 of 7 participants accepted."*).
  3. **>50% Accept** promotes the requester to Primary Host (previous Host becomes Co-Host); **majority Reject** or **30-second timeout** rejects the request and places the requester on a **60-second cooldown**.
  4. In **2-device** sessions, the existing Host approves or rejects directly.
  5. If the Primary Host disconnects unexpectedly, SyncNada automatically elects an eligible replacement (`OWNER` → `CO_HOST` → `DJ` → `LISTENER`) while keeping music playing.

---

### 4.8 Consent-Based Remote Volume Control
- **Description**: Opt-in remote volume control enforced independently by each receiving phone.
- **Purpose**: Useful in classrooms or group speakers when listeners want the Host to balance loudness, while strictly protecting everyone's privacy and hearing safety.
- **Setup**:
  1. Choose your consent level on **Join Session**, or anytime via **Options (⋮) → Volume Permissions**:
     - **Don't allow** *(default)*: Blocks all remote volume commands.
     - **Allow lower-only control**: Host can reduce your app volume, never raise it.
     - **Allow lower and raise control**: Set a **Maximum permitted volume** slider; commands above your limit are clamped.
  2. When a controller adjusts your volume, SyncNada smoothly ramps gain over ~300 ms and shows a **"Volume set by host"** banner with a one-tap **"Take back control"** button.
  3. Permission clears automatically if you revoke it, leave the session, or a new Host takes over.
  4. For controllers: open **Participants** and drag the **Remote Vol** slider on any device that has granted consent.

---

### 4.9 Bluetooth & Audio Output Calibration
- **Description**: Local per-device latency offset (`-300 ms` to `+500 ms` in `5 ms` steps) paired with an audible **1 kHz Click-Track Alignment Test**.
- **Purpose**: Compensates for Bluetooth headphone/speaker hardware delays so wireless audio lines up with phone speakers or wired earphones. Calibration is strictly private/local and cannot be changed remotely.
- **Setup**:
  1. Connect your wired earphones, Bluetooth earbuds, or Bluetooth speaker (or use the phone speaker).
  2. Open **Options (⋮) → Audio Calibration** (or the tune icon on **Home**). Verify your detected device name at the top.
  3. Turn **Click-Track Alignment Test** **ON** on both the Host phone (speaker) and your phone (earphones/Bluetooth).
  4. Use the slider or **-5 ms / +5 ms** buttons until the clicks align:
     - Move **positive (`+`)** if your Bluetooth audio sounds late/behind the Host speaker.
     - Move **negative (`-`)** if your device sounds early/ahead.
  5. Turn **Click-Track Alignment Test** **OFF**. Your offset saves automatically under **Saved Output Profiles** and re-applies whenever that same output device reconnects.

---

### 4.10 Relay Mode (Extending Beyond One Hotspot)
- **Description**: Tree-based forwarding mode (up to **3 levels** deep, **6 child devices per relay**) that forwards sync timing, playback commands, and cached songs to child phones.
- **Purpose**: Allows large gatherings or classrooms to scale beyond a single phone hotspot's Wi-Fi client limit when hardware supports it.
- **Setup**:
  1. Ensure **Enable Relay Mode** is turned ON when creating the session.
  2. On a connected participant phone, open **Options (⋮) → Settings & Debug** and tap **Enable** on **Relay Node Mode**.
  3. SyncNada checks real Android hardware/OS support (`STA/AP concurrency` and `Wi-Fi Direct`) and only activates relay mode if the device supports it.
  4. View each device's **Relay Depth** on the **Participants** screen. If a relay disconnects, children keep playing using their clock estimate and attempt to reconnect to another parent.

---

### 4.11 Background Playback, Phone Call Handling & Battery Settings
- **Description**: Android Media Foreground Service with wake lock, Wi-Fi lock, lock-screen media notification controls (**Previous / Play-Pause / Next**), and Audio Focus interruption recovery.
- **Purpose**: Keeps music synchronized when screens turn off, phones go into pockets, or an incoming phone call arrives.
- **Setup**:
  - Starts automatically whenever you host or join a session.
  - On an incoming phone call, your phone pauses locally without interrupting other phones, then automatically resyncs to the live host track position when the call ends.
  - Tap **Settings & Diagnostics → Background Playback Battery Optimization → Configure** and allow unrestricted background usage on aggressive battery-saving phones (Xiaomi, Oppo, Realme, Vivo, Huawei, Samsung).

---

### 4.12 Network & Sync Diagnostics (Hidden Advanced Telemetry)
- **Description**: Live technical readouts for clock offset, RTT, measured playback drift, playback speed correction, hard seeks, buffer health, relay capability, and recent engine events.
- **Purpose**: Kept hidden from everyday listeners to keep the player simple, while giving hosts or testers exact synchronization measurements.
- **Setup**: Open **Settings & Diagnostics** (Home gear icon or **Options (⋮) → Settings & Debug**) and toggle **Show Network & Sync Debug Telemetry** **ON**.

---

## 5. Quick Troubleshooting

| Issue | Fix |
| :--- | :--- |
| **Android warns "Hotspot has no internet"** | Tap **Stay connected**. SyncNada binds sockets to the local Wi-Fi network automatically. |
| **No songs appear in Device Music** | Grant **Music and audio** permission, tap **Rescan Device**, or tap **Browse Files** to pick tracks from any folder. |
| **Bluetooth earbuds sound slightly behind speakers** | Open **Audio Calibration**, enable **Click-Track Alignment Test**, and increase `+ms` (typically `+100 ms` to `+250 ms` depending on codec). |
| **Music stops when screen locks after a few minutes** | Open **Settings → Background Playback Battery Optimization → Configure** and set SyncNada to **Unrestricted**. |
| **Phone cannot join via Nearby Sessions** | Verify all phones are on the same hotspot/Wi-Fi, enter the **Host IP + 6-digit PIN** manually, or scan the Host's **QR Code**. |
