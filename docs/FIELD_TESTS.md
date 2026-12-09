# Field Tests Required (`FIELD_TESTS.md`)

All items below require physical Android hardware and cannot be verified in GitHub Actions CI or single-node emulators:

| Feature / Scenario | Status | Procedure |
| :--- | :--- | :--- |
| **Multi-Phone Speaker Sync (~10 ms typical, <20 ms worst case)** | Needs field test | Place 3+ physical Android phones on one Wi-Fi/Hotspot, play a percussive track, record speaker outputs simultaneously with an external mic, and run `.github/workflows/analyze-recording.yml` (`tools/analyze_recording.py`). |
| **Phone Hotspot + `ConnectivityManager.bindProcessToNetwork()`** | Needs field test | Enable Portable Hotspot (mobile data OFF or ON) on Host, join with 2+ phones, tap "Stay connected" on Android's "No internet" prompt, verify songs transfer and play in sync. |
| **mDNS (`_syncplay._tcp`) Discovery Across OEMs** | Needs field test | Verify Host appears in Join list within 2 seconds on Samsung, Xiaomi, Pixel, and Realme/Oppo devices without typing IP. |
| **Google Nearby Connections Discovery & Small Groups** | Needs field test | Test Nearby discovery and payload handoff on phones with Wi-Fi disconnected from any router. |
| **Layered Hotspot Relay Tree (`WifiNetworkSpecifier` + STA/AP Concurrency)** | Needs field test | Verify capable Android 11+ relay phones advertise hotspot credentials over Nearby and child phones join via `WifiNetworkSpecifier`, plus orphan re-attachment when a relay leaves. |
| **Bluetooth Earphone Delay Slider** | Needs field test | Pair Bluetooth earbuds (SBC/AAC/aptX/LDAC), adjust **Settings → Earphone delay**, disconnect/reconnect earbuds, and verify saved per-device delay auto-applies. |
| **Screen-Off / Lock-Screen / Phone Call Recovery** | Needs field test | Lock screens for 30 minutes, place an incoming call on one phone, and verify pause + live timeline resync after hangup, plus clean shutdown on swipe-from-recents. |
