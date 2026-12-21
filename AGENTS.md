# AGENTS.md — PhoneWheel

## Project overview

PhoneWheel turns an Android phone into a steer/pedal/button controller for PC games (tested with Euro Truck Simulator 2):

- **Android app** (`android-app/`, Kotlin + Jetpack Compose, package `me.rohandacoder.phonewheel`): touch steering wheel, texture pedals/buttons, UDP client (`net/`), in-app profiler, GitHub-releases updater.
- **Windows bridge** (`bridge-c/`, modular C11 exe): receives GW3T UDP packets, writes them to vJoy Device 1 (axes X/Z/Rz + 11 buttons) via direct driver ioctl (`LOAD_POSITIONS` of `JOYSTICK_POSITION_V3`) — no `vJoyInterface.dll` at runtime. First run on a PC without vJoy installs the official signed driver (embedded installer, UAC prompt) and configures Device 1.
- **Protocol v3** (matched pair required): magic `GW3T`, 36-byte little-endian packet (`seq | ts_ms | steer thr brk | btnMask | rtt | flags | proto`), versioned beacon (`PHONEWHEEL_BRIDGE <port> VJOY 3 1.0`, UDP/42425) and HELLO/PONG replies on UDP/42424. Mismatches fail closed: phone shows `INCOMPATIBLE`, bridge drops packets with no vJoy output.

## Setup commands

```powershell
# Android: JDK 21 + Android SDK 36 (ANDROID_SDK_ROOT or untracked android-app/local.properties)
# Release signing: copy android-app/keystore.properties.example -> android-app/keystore.properties
#   (storeFile/keyAlias/passwords; keystore itself lives in gitignored signing/)

.\build_apk.ps1          # signed release APK -> PhoneWheel.apk (repo root)
.\build_bridge.ps1       # bridge exe -> bridge-c\phonewheel-bridge.exe (downloads pinned vJoy setup, SHA-256-verified, embeds it)
.\bridge-c\phonewheel-bridge.exe --console    # run bridge (live status line)
.\run.ps1                # one-click: install APK via adb + launch app + start bridge
```

Manual bridge build (no embedded installer; first-run driver install unavailable):

```powershell
& "C:\Program Files\mingw64\bin\gcc.exe" -O2 -std=c11 -Wall -Wextra -o bridge-c/phonewheel-bridge.exe bridge-c/*.c -lws2_32 -lm -lsetupapi -lhid -ladvapi32 -lshell32
```

## Development workflow

- **Android:** edit Kotlin under `android-app/app/src/main/kotlin/me/rohandacoder/phonewheel/` (`MainActivity.kt` = activity shell + hoisted state + wiring, `Steering.kt`/`BitPulses.kt` = steering math + button pulses, `ui/` = panels + Compose components, `net/` = transport + protocol, `update/` = in-app updater, `profiler/` = metrics + JSON). Rebuild with `.\build_apk.ps1`, install with `android install --apks=PhoneWheel.apk --device=<serial>` (resolve serial from `adb devices` at run time — ports/IPs change).
- **Bridge:** edit the modules under `bridge-c/` (one purpose per file: `main.c` = entry, `state.*` = shared link state, `protocol.*` = GW3T ingest, `udp.*`/`beacon.*` = transport threads, `vjoy.*` = device client + output engine, `vjoy_install.*` = first-run driver bootstrap, `telemetry.*` = ETS2 shared memory, `console.*` = log + status line, `timer.*` = 100 ms housekeeping), build as above, relaunch consoled. A second bridge instance exits with "busy" while Device 1 is owned — stop the old one first.
- **Paired changes:** any wire-format change must land in both `net/Protocol.kt` and `bridge-c/protocol.{h,c}` in the same commit, with `PROTOCOL_VERSION`/`PROTO_VER`, magic, and README updated together.

## Testing instructions

There are **no automated test suites** in this repo. Verification is build + on-device, and it is required before committing behavior changes:

- **Builds must be warning-free** (Kotlin `w:` lines and gcc warnings are treated as failures):
  - Android: `.\build_apk.ps1` (clean first if you edited `MainActivity.kt` — see Gotchas)
  - Bridge: `.\build_bridge.ps1` (or the manual gcc line)
- **Android smoke test** on emulator/phone: install, cold launch (`am start -W`), assert pid alive and no `FATAL EXCEPTION` in logcat; drive UI via `android layout` bounds + `adb shell input tap/swipe` (per android-cli interact guidance). `android layout` can kill the AOSP emulator (observed) — uiautomator dumps are the fallback; MuMu screencaps read black/white regardless of app rendering, so prefer layout/dump evidence over screenshots there.
- **Bridge smoke test:** run consoled, send a crafted GW3T packet to `127.0.0.1:42424`, expect a `HELLO VJOY <speed> 3 1.0 ...` reply; a GW2T packet must produce no vJoy output.
- **CI is the gate:** `.github/workflows/android.yml` + `bridge.yml` on every push/PR; `release.yml` on version tags. Check annotations — warnings should be zero.

## Code style

- **Kotlin/Compose:** no `!!` (use `?.`/`?:`/smart casts); UI state hoisted in `MainActivity` (volatile `DriveControls` in `net/` is the only cross-layer mutable state); pure composables in `ui/` take plain values + callbacks. Network/thread code stays out of composables.
- **C (bridge):** C11, one purpose per module under `bridge-c/`, `-Wall -Wextra` clean. New parsing code must bounds-check shared-memory offsets.
- **Commits:** Conventional Commits already in use (`feat:`, `fix:`, `docs:`, `build:`, `ci:`, `chore:`), imperative subject, body explains the *why* for non-obvious changes. Direct-to-`main` is the established workflow; keep commits logically scoped.

## Build and deployment

- **CI (`.github/workflows/`)**: `android.yml` (ubuntu, JDK 21, setup-gradle caching; release signing from repo Secrets `KEYSTORE_BASE64`/`KEYSTORE_PASSWORD` on push, ephemeral throwaway key on PRs), `bridge.yml` (windows, MSYS2 UCRT64 gcc, embedded-installer extraction smoke check), `release.yml` (tags `v*.*.*` → builds both, generates `phonewheel_update.json`, publishes via `softprops/action-gh-release`).
- **Releases:** cut with `git tag v1.1.0 && git push origin v1.1.0` (bump `versionName`/`versionCode` in `app/build.gradle.kts` first so the in-app updater compares correctly). Assets: `PhoneWheel-<tag>.apk`, `PhoneWheel-bridge-<tag>.exe`, `phonewheel_update.json` (schema_version 1, channel/version/commit/assets with size+SHA-256 per platform).
- **Signing — read this:** production keystore is `signing/release.keystore` (gitignored, local master copy — back it up with its password outside the repo; losing either forces a reinstall for every user). CI holds a copy in Secrets. Never commit `signing/`, `*.keystore`, `*.jks`, `keystore.properties`, or `local.properties` (all gitignored — verify with `git status` before committing).

## Gotchas (hard-won, don't rediscover)

- **AGP 9.0.1 has built-in Kotlin.** Do *not* apply `org.jetbrains.kotlin.android` (fails: kotlin extension already registered). Only the Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`, 2.2.10) is applied; Kotlin version comes from AGP.
- **Kotlin incremental-compile corruption:** after editing `MainActivity.kt`, phantom "Unresolved reference" errors (e.g. `SettingsDialog`) can appear. Fix: `./gradlew clean` and rebuild. Configuration cache is enabled — after changing anything read at configuration time (e.g. `keystore.properties`), clear `android-app/.gradle/configuration-cache` or clean.
- **Compose `rotate()` defaults its pivot to the canvas center.** After translating to a wheel center, pass `pivot = Offset.Zero` explicitly or the drawing orbits a corner.
- **Telemetry (ETS2/ATS plugin, rev5):** bridge maps `Local\SimTelemetryETS2` (16 KB view). Anchors: revision @8 == 5, speed @24 (m/s). Subset used: fuel @88, capacity @92, avgConsumption @100, wipers @581, parkBrake @582, engineEnabled @585, blinkerLeftOn/RightOn @588/589, lightsParking/Low/High @590–592, routeDistance @872. `fuelRate` @96 is documented broken upstream — use `fuelAvgConsumption`.
- **Emulator networking** doesn't receive LAN beacons (NAT) and there's no manual-IP UI anymore — live link tests need the physical phone on the same LAN.
- **Changing `applicationId`** = new app identity: existing installs can't update in place; users reinstall and lose prefs.

## Pull request guidelines

- Keep the diff scoped; protocol changes touch phone + bridge + README together.
- Before pushing: clean builds green with **zero warnings**, emulator smoke test for UI changes, UDP probe for protocol/bridge changes.
- CI (Android + Bridge) must pass; release-workflow changes additionally need a manual dispatch run (`gh workflow run release.yml --ref main`) verified green.
