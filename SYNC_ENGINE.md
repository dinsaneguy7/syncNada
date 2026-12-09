# Synchronization Engine (`SYNC_ENGINE.md`)

## Time Reference

- Every device uses `SystemClock.elapsedRealtimeNanos()` as its local monotonic clock (unaffected by wall-clock NTP/timezone shifts).
- All playback timelines anchor to the **Clock Authority's** monotonic nanoseconds (`anchorHostTimeNanos`, `anchorTrackPositionMs`).

## NTP-Style Clock Synchronization (`ClockSynchronizer`)

1. Participant sends a burst of 10 `SYNC_PING` messages (~35 ms spacing) on join and every 10 seconds thereafter.
2. For each sample `(t1, t2, t3, t4)`:
   - `RTT = (t4 - t1) - (t3 - t2)`
   - `Offset = ((t2 - t1) + (t3 - t4)) / 2`
3. Negative or >2s RTT samples are dropped; the lowest-RTT 40% (minimum 3 samples) are selected, and the median offset is computed.
4. Once locked, updates are EMA-smoothed (`alpha = 0.35`) unless a step >150 ms occurs.
5. Uncertainty is reported honestly as `(bestRtt / 2) + (offsetSpread / 2) + parentUncertainty`.

## Audio Output & Drift Correction (`SyncAudioPlayer` + `DriftCorrector`)

1. Track starts at `scheduledHostTimeNanos` using pre-decoded PCM buffers so playback starts cleanly when the target monotonic instant arrives.
2. Every ~150 ms, `AudioTrack.getTimestamp()` measures actual played frames -> `actualDeviceTrackPositionMs`.
3. Target position includes local per-device calibration: `targetMs = expectedHostTrackPositionMs + localCalibrationOffsetMs`.
4. `DriftCorrector` evaluates `driftMs = actual - target`:
   - `|driftMs| <= 4 ms`: deadband (`1.0x` speed).
   - `4 ms < |driftMs| <= 80 ms`: gradual pitch-preserved `PlaybackParams.setSpeed()` (`0.982x–1.018x`).
   - `|driftMs| > 80 ms`: hard seek (`MediaExtractor.seekTo` + `AudioTrack.flush()`).

## Calibration (`AudioOutputMonitor`)

- `AudioDeviceCallback` detects Speaker, Wired, Bluetooth, and USB devices and applies saved per-device offsets (`-300 ms` to `+500 ms` in `5 ms` steps).
- Calibration is strictly local and cannot be altered remotely.
