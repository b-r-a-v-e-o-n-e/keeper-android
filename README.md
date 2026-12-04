# KEEPER for Android: milestones M1–M4

Native Android client (Kotlin, Jetpack Compose) for the KEEPER NVR v0.6. It is a **client**: it talks to an existing NVR over its REST API and needs no changes on the NVR side.

## What the app does

| Area | Content |
|---|---|
| **Devices (M1)** | Several NVRs. Add one by QR scan (address only) or manually (IP/name, `.onion`, `[ygg]`), with a connection test that gives a concrete reason when it fails. The first-run admin wizard works over LAN only. "Remember password" is off by default; when on, the password is encrypted with the Android Keystore. |
| **Sign-in (M1)** | Password + 2FA (TOTP or recovery code). The session cookie lives in memory only. The CSRF token is refreshed automatically. There is never an automatic retry after a wrong password or a ban. |
| **Home (M1)** | CPU, memory, temperature, uptime, cameras online/recording, write target, SD warnings, recorder gaps, watchdog. |
| **Live (M1)** | Layouts 1/4/9/16/25/36 with pages. Media3 HLS through the transport. Stream limits per transport (Tor 1, Yggdrasil 4, LAN 16, configurable). Tiles show NO ACCESS / VIDEO LOST / DISABLED / connecting. H.265 is tried first; on a decoder error the tile offers H.264 transcoding (admin). Full screen with swipe, "save frame" to the gallery. |
| **Playback (M1)** | Local day ↔ UTC days, segments crossing midnight. Timeline (24/12/6/1 h, pan, tap to play) with coverage and motion activity. Speeds 0.5–8×, previous/next segment, automatic continuation. Recordings are read through a DataSource that follows the NVR's 32 MiB-per-answer limit. |
| **Export (M1)** | Start/end marks, plan with gaps and size, then a foreground download into Movies/KEEPER with progress and cancel. |
| **Administration (M2)** | Cameras: stream, test, ONVIF discover/probe, recording mode, weekly 7×48 schedule editor, motion sliders, zones drawn on a snapshot, live meter, transcoding profiles. Storage: all protocols, SFTP host-key confirmation, test, browse. Users: roles, camera access, 2FA reset, sessions. Intrusion: bans, policy, lists. Profile: password, theme/language, 2FA setup with QR and an "open in authenticator" button; recovery codes are shown once, with screenshots blocked. Time, watchdog/SD, audit, about. NVR network: Tor/Yggdrasil state, QR, share, rotation, peers, access policy, identity backup/restore. RTSP re-stream. Device IP settings with the 60 s confirm/rollback flow (confirm goes through the new address). |
| **Tor (M3)** | Embedded Guardian Project tor-android, no Orbot. SOCKS on 127.0.0.1 with a random port, `.onion` resolved by Tor, bootstrap %, "new identity". |
| **Yggdrasil (M4)** | Embedded node, no VpnService, no TUN, no root: yggdrasil-go + yggstack's gVisor netstack + SOCKS5 on loopback, built as an AAR with gomobile (`yggmobile/`). The phone's peers are managed in the app (add / import / TCP test / keep the 3 fastest). The key is stored in the Keystore box, which gives a stable address. |
| **App** | BG/EN (system language or manual), light / dark / system theme, biometric/PIN app lock, foreground services with a Stop action, no telemetry, backups disabled. |
| **UI (m4.7)** | Layout modelled on common NVR phone apps. Three tabs: **Devices** (QR scan and add in the top bar; one card per NVR with its last camera frame, edit, NVR settings and a status pill), **Files** (exports and saved frames on the phone: open, share, delete) and **Profile** (theme, language, lock, Tor/Yggdrasil, sign out). Opening an NVR shows the device screen: data-rate bar (KB/s), 1/4/9/16 camera grid with the selected camera framed red (tap = select, double-tap = 1 CH, swipe = next cameras), round actions (audio, snapshot, playback, full screen, camera settings) and a function grid (layouts, playback, cameras, status, NVR settings). Playback: video on top, round controls (export, play/pause, speed, audio, date), a ruler dragged under a fixed red needle with +/- zoom, and a month calendar that marks days with recordings. Palette: blue, white and dark grey. Icons: only symbols that appear in the reference apps chosen by the project owner, redrawn in code (no icon library, no copied artwork); settings lists use chevrons only. |

## Repository layout

| Path | Contents |
|---|---|
| `core/` | Pure Kotlin/JVM: API client, address/QR parser, models, playback/schedule/media logic, peers, device profiles. Unit tests plus contract tests against a live NVR |
| `transport/` | OkHttp client per transport (no cookie jar, no redirects, SOCKS for Tor/Ygg, no local DNS) |
| `app/` | Compose UI, embedded Tor/Yggdrasil stacks, foreground services |
| `yggmobile/` | Go package for the embedded Yggdrasil node (gomobile → `app/libs/yggmobile.aar`) |
| `docs/api-contract.md` | The NVR's REST contract as verified against pinvr 0.6.0 (Bulgarian) |
| `docs/not-verified.md` | What has and has not been verified (Bulgarian) |
| `scripts/` | `build-yggmobile.sh`, `contract-test.sh`, `nvr-fixture.py` |

## Building

### GitHub Actions
`.github/workflows/main.yml` runs these steps:
1. It builds `yggmobile.aar` (Go 1.26 + gomobile + the runner's NDK).
2. It runs the core tests.
3. It builds the debug APKs: one per ABI plus a universal one.

The APKs and their SHA-256 are uploaded as the artifact `keeper-debug-apk`.

### Locally
```bash
scripts/build-yggmobile.sh      # needs Go >= 1.26, Android SDK + NDK
./gradlew :core:test :app:assembleDebug
```
The app module refuses to configure without `app/libs/yggmobile.aar` and prints how to build it.

## Status
See `docs/not-verified.md`.
- **Verified here:** the core logic (Kotlin 2.0.21, 50 tests) and the NVR contract (LAN).
- **Not compiled here:** the Android and Go code. The CI build is its first compilation. Expect a few compile fixes in the first round.
- **Untested:** Tor and Yggdrasil against a real NVR. A manual test plan is in `docs/transports.md`.
