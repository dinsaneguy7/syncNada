# Known Issues & Hardware Limits (`KNOWN_ISSUES.md`)

1. **Android Hotspot + Wi-Fi Client Concurrency (STA/AP)**: Many budget or older Android phones (and Android <11) do not support staying connected to an upstream Wi-Fi network while hosting a hotspot. `HotspotBridge` detects `isStaApConcurrencySupported()` at runtime and disables relay advertisement on unsupported devices.
2. **Bluetooth Codec Latency Variance**: Android does not expose accurate real-time Bluetooth A2DP/LE Audio DSP delay across all earbuds. The **Settings → Earphone delay** slider lets each listener tune and save a per-device offset locally.
3. **OEM Background Process Restrictions**: Aggressive battery savers (MIUI/HyperOS, ColorOS, EMUI, One UI) can throttle background audio or Wi-Fi unless the user disables battery optimization via the prompt in Settings.
4. **Large (>50 MB) Lossless Files**: Transferring >50 MB FLAC/WAV files to multiple phones over a crowded 2.4 GHz hotspot may exceed 5 seconds; SyncPlay warns before/during transfer and lets slower phones join at the live position once ready.
5. **Nearby Connections Availability**: Google Play Services Nearby Connections requires Play Services and runtime `NEARBY_WIFI_DEVICES` / `BLUETOOTH_*` permissions; on AOSP/microG devices without Play Services, `NearbyBridge` safely falls back to LAN (`_syncplay._tcp`).
