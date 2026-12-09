# Roles, Voting & Volume Permissions (`PERMISSIONS.md`)

## Roles

| Role | Playback & Queue | Suggest/Upload | Assign Roles | Policy & Remove |
| :--- | :--- | :--- | :--- | :--- |
| `OWNER` | Yes | Yes | All roles | Yes |
| `PRIMARY_HOST` | Yes | Yes | `CO_HOST`, `DJ`, `LISTENER` | Remove non-Owner/Host |
| `CO_HOST` | Yes | Yes | No | No |
| `DJ` | Yes (reorder per policy) | Yes | No | No |
| `LISTENER` | No | Per `allowSuggestions` | No | No |

All permissions are enforced on the Coordinator inside `SyncNadaEngine` and `RoleManager` — never solely in the Flutter UI.

## Host Requests & Majority Voting (`HostVotingManager`)

- Any participant can press **Request to become Host** when `allowHostVoting` is enabled.
- Eligible voters are frozen at vote start (all connected devices except requester); 1 vote per device.
- **>50% Accept** promotes the requester to `PRIMARY_HOST` (previous host becomes `CO_HOST` per policy) **without restarting playback or changing the clock authority**.
- Majority Reject or **30-second timeout** rejects the request and applies a **60-second cooldown** to the requester.
- Additional requests while a vote is active are queued FIFO.
- In 2-device sessions, the existing host decides directly.

## Consent-Based Remote Volume Control (`VolumeConsentManager`)

- **Default is `NONE` (OFF)**.
- Options on join or anytime in Volume Permissions: `NONE`, `LOWER_ONLY`, `LOWER_AND_RAISE` (with user-defined max cap).
- Consent is bound strictly to `(sessionId, controllerDeviceId)` and clears automatically if the participant leaves, revokes consent, or the Primary Host changes.
- Receiving phones independently validate every `REMOTE_VOLUME_CMD` and apply smooth 300 ms gain ramps on `AudioTrack`.
- A visible **"Volume set by host"** banner with **"Take back control"** is shown whenever remote volume is active.
