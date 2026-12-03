# KEEPER for Android: milestone M0

Native Android client (Kotlin, Jetpack Compose) for the KEEPER NVR v0.6. This repository is at **M0 (foundation)**:
- The NVR's REST API contract was extracted from its source code and checked against a running NVR.
- A platform-independent core is implemented and tested.
- The Android project skeleton is in place.

The app talks to the NVR over its REST API only. It needs no changes on the NVR side.

## Repository layout

| Path | Contents |
|---|---|
| `docs/api-contract.md` | **The contract with the NVR**: every endpoint, field and error code, plus 15 points where the code differs from the original spec (written in Bulgarian) |
| `docs/contract-samples/pinvr-0.6.0-lan.json` | Real responses of `pinvr 0.6.0`, secrets removed |
| `core/` | Pure Kotlin/JVM: `KeeperApi` (login, 2FA, CSRF, silent re-login rules, error mapping), QR/address parser, models, UTC↔local day mapping, 7×48 weekly schedule, 32 MiB range chunking, per-transport stream limits, export helpers |
| `core/src/contractTest` | Tests that run against a live NVR |
| `transport/` | OkHttp engine per transport (DIRECT now; Tor in M3, Yggdrasil in M4) |
| `app/` | Compose shell with bottom navigation, KEEPER theme, BG/EN strings, `allowBackup=false`, network security config |
| `scripts/contract-test.sh`, `scripts/nvr-fixture.py` | Start a throw-away `pinvr` + camera simulator and run the contract tests |
| `tools/probe.py` | The script used to verify the API contract |
| `tools/jvm-core-check.sh` | Compiles and tests `:core` without Gradle (for environments without Maven access) |
| `docs/architecture.md`, `docs/transports.md`, `docs/not-verified.md` | Design notes, Tor/Yggdrasil plan, honest list of what is not verified |

## Building

### GitHub Actions
Push the repository. `.github/workflows/main.yml` runs on every push and can also be started by hand (**Actions → main → Run workflow**). It does the following:
1. It runs the core unit tests (`:core:test`).
2. It builds the debug APK (`:app:assembleDebug`).
3. It uploads the per-ABI APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`) with their SHA-256 as the artifact **`keeper-debug-apk`**.

The test reports are uploaded as the artifact `test-reports`. Ktlint runs as a separate, non-blocking job.

### Locally
```bash
./gradlew :core:test                        # unit tests (wrapper → Gradle 9.4.1, JDK 17)
./gradlew :app:assembleDebug                # needs the Android SDK; AGP downloads platform 37
scripts/contract-test.sh /path/to/pinvr     # builds pinvr v0.6 from source and runs the contract tests (needs Rust, ffmpeg, python3)
```

### Contract tests in CI (optional)
The `contract` job runs only when the NVR source is available to the workflow. To enable it:
1. Set the repository variable `KEEPER_NVR_REPO` to `owner/repo` of the NVR source repository.
2. If that repository is private, also set the secret `KEEPER_NVR_TOKEN`.

The job expects `Cargo.toml` at the root of that repository. If the source lives in a `pinvr/` subfolder, change the last line of `main.yml` to `scripts/contract-test.sh nvr/pinvr`.

⚠️ The `dist/pinvr-x86_64` binary shipped in the NVR source archive is **v0.3.0**, not v0.6. `contract-test.sh` refuses it. Use a binary built from source.

## Toolchain

| Component | Version |
|---|---|
| Gradle | 9.4.1 |
| Android Gradle Plugin | 9.2.1 (built-in Kotlin) |
| Kotlin | 2.3.20 |
| Compose BOM | 2026.08.00 |
| Media3 | 1.9.0 |
| OkHttp | 5.4.0 |
| minSdk / targetSdk / compileSdk | 26 / 36 / 37 |

Versions marked `unverified` in `gradle/libs.versions.toml` were not looked up. If the first sync fails, update them to the current stable releases.

## Honest status
See `docs/not-verified.md`. In short:
- **Verified:** `:core` compiles and passes 49/49 tests, 6 of them against a live NVR. The API contract was verified over LAN with 74/74 checks.
- **Not verified yet:** the Android modules and the Gradle build have never been run. The first GitHub Actions run is their first real check.
- **Not started:** Tor and Yggdrasil have no code yet. They are planned for M3 and M4.

## Roadmap
- **M1:** device profiles, manual + QR pairing, login/2FA, Home, Live, Playback, snapshots.
- **M2:** full administration: cameras, storage, users, system.
- **M3:** embedded Tor.
- **M4:** embedded Yggdrasil without a VPN.
- **M5:** network settings with confirm/rollback, re-stream, identity backup.
- **M6:** release build.
