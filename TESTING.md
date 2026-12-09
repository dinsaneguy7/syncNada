# Testing & Verification (`TESTING.md`)

## Automated Tests (Run on GitHub Actions)

### Native Kotlin Unit Tests (`android/app/src/test/kotlin/com/syncnada/app/`)
- `ClockSynchronizerTest`: Verifies >=8-sample batch filtering, negative RTT rejection, and accurate offset/uncertainty estimation under jitter.
- `DriftCorrectorTest`: Verifies deadband, smooth speed adjustment (`0.982x–1.018x`), and hard-seek threshold with Bluetooth calibration offset.
- `CommandFenceTest`: Verifies epoch/sequence fencing, duplicate/stale command rejection, and rapid 50-skip convergence.
- `RoleAndVotingTest`: Verifies protocol role checks, deterministic host election, majority accept/reject, 30s timeout, 60s cooldown, duplicate vote blocking, request queuing, and 2-device rule.
- `VolumeConsentAndRelayTest`: Verifies default-off volume consent, lower-only enforcement, max cap clamping, host-change reset, and relay depth/child limits + disconnect reassignment.

### Flutter Widget & Accessibility Tests (`test/widget_test.dart`)
- Verifies all primary and secondary screens render cleanly with `FakeSyncBridge`.
- Enforces `androidTapTargetGuideline`, `labeledTapTargetGuideline`, and `textContrastGuideline`.

## Physical-Device Acceptance Test Checklist

1. **Multi-Phone Speaker Sync (<30 ms target)**: Place 3+ Android phones side by side on a local hotspot/Wi-Fi, play a percussive track, record speaker onset with an external mic/DAW, and verify <30 ms onset spread.
2. **Bluetooth Calibration**: Connect Bluetooth earbuds to 1 phone, enable the 1 kHz Click-Track test, adjust offset (`-300..+500 ms` in `5 ms` steps), verify persistence on disconnect/reconnect.
3. **Strict Song-Change Latency**: Switch between already-prefetched tracks (<2s start) and newly selected tracks (<5s start); rapidly tap Next 50 times and verify convergence.
4. **Late Joining & Reconnection**: Join mid-song, verify automatic live offset seek; toggle Wi-Fi off/on and verify local playback continues and reconnects cleanly.
5. **Background & Phone Call Interruption**: Lock screens on all phones for 30+ minutes; trigger an incoming phone call on one phone and confirm pause + automatic resync on hangup.
6. **Consent & Voting**: Attempt unauthorized remote volume command (must reject); test host voting and handoff without music restart.
