<div align="center">

# PhoneWheel

Phone touch steering wheel for PC games — tested with Euro Truck Simulator 2

[![Android](https://img.shields.io/badge/Android-26%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202025.12.00-4285F4?style=for-the-badge)](https://developer.android.com/jetpack/compose)
[![Windows](https://img.shields.io/badge/Windows-10%20%2F%2011-0078D6?style=for-the-badge&logo=windows&logoColor=white)](https://www.microsoft.com/windows)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue?style=for-the-badge)](LICENSE)

</div>

## What is this?

PhoneWheel turns your Android phone into a steering wheel for PC games. The phone app streams steering, pedals, and buttons over your LAN (UDP) to a Windows backend, which can run in two modes:

- **ETS2/ATS native plugin** (`plugin-c/` → `phonewheel-scs.dll`): loaded by the game itself, registers the phone as a native SCS semantical input device (zero in-game binding) and subscribes to telemetry channels directly. Recommended for Euro Truck Simulator 2 and American Truck Simulator.
- **Standalone bridge** (`bridge-c/` → `phonewheel-bridge.exe`): drives a [vJoy](https://github.com/BrunnerInnovation/vJoy) virtual joystick (Device 1: X/Z/Rz axes + buttons) that any DirectInput game can use; assign the axes once in each game's controls menu. ETS2-specific extras (telemetry speed readout) degrade gracefully in other games.

## How it works

```mermaid
flowchart LR
    subgraph Phone["Android phone (Compose app)"]
        UI["Touch wheel, texture pedals,<br/>buttons, profiler"]
        NET["net/ — GW3T protocol v3<br/>discovery, sender, reader"]
        UI --> NET
    end
    subgraph PC["Windows PC"]
        B["UDP ingest + version gate<br/>failsafe, live console"]
        V["vJoy Device 1<br/>X / Z / Rz + 11 buttons"]
        P["SCS plugin (ETS2/ATS)<br/>phonewheel-scs.dll"]
        B --> V
        B --> P
        P -- "native semantical input +<br/>direct telemetry channels" --> G["ETS2 / ATS"]
    end
    NET -- "LAN UDP 42424<br/>beacon 42425" --> B
    B -- "HELLO / PONG" --> NET
    V --> G2["Any DirectInput game<br/>(ETS2 tested)"]
```

Phone and backend speak **protocol v3** and exchange versions in the beacon (`PHONEWHEEL_BRIDGE 42424 <VJOY|SCS> 3 1.0`), in HELLO replies, and in every packet. Only matching versions can play: mismatches show `INCOMPATIBLE` on the phone and are dropped with no output. The mode token (vJoy exe vs SCS plugin) is display-only.

## Quick Start

```powershell
# 1. Build both artifacts (from the repo root)
.\build_apk.ps1        # signed release APK -> PhoneWheel.apk
.\build_bridge.ps1     # bridge exe (embeds the official signed vJoy installer)

# 2. Start the bridge (first run on a PC without vJoy installs the driver:
#    accept the one UAC prompt; a reboot may be required)
.\bridge-c\phonewheel-bridge.exe --console

# 3. Install and open the app on your phone (same LAN as the PC)
adb install -r PhoneWheel.apk
# open "PhoneWheel", then press STREAM — the phone auto-discovers the bridge
```

Or use the one-click launcher (installs the APK, sets up adb, starts the bridge):

```powershell
.\run.ps1
```

## Phone controls

| Area | Controls |
|---|---|
| Bottom-left wheel | Drag to steer (springs back on release). Textured rim rotates around its center anchor. |
| Top-left | HANDBRAKE switch texture (tap pulses vJoy handbrake once; face mirrors actual parking-brake state when telemetry is present, else latches per tap), LIGHT (mirrors lights state) |
| Center top | Link status chip, ⚙ settings, F5, PROF (profiler) |
| Center | Big angle + speed readouts, GAIN (LOOSE/NORMAL/HEAVY steering sensitivity), STREAM toggle |
| Top-right | CAM 1/2/3, DIP + HORN |
| Middle-right | Indicators ◀ ⚠ ▶ (hazard = both) — tap to toggle (blinks orange while on; one click registers in game); or tap the phone's **volume rocker**: VOL+ = left, VOL− = right (keys consumed while driving; states mirror the game when telemetry is present) |
| Bottom-right | BRAKE / THROTTLE texture pedals (hold) |

**Settings (⚙):** speed-sensitive hardness toggle, full-lock angle (30–90°), wheel center-Y and wheel-size sliders, reset to defaults.

**Link status:** `[paused]` · `● LIVE <mode> <RTT>ms` · `INCOMPATIBLE v<n>≠v3` · `◌ SENT · NO REPLY` · `○ NO LINK`. The bridge answers with `HELLO` (mode + speed + versions) and `PONG <ts>` heartbeats; the phone measures RTT on its own clock (EMA) and reports it back in each packet. Turning STREAM off (or backgrounding the app) sends flush packets so the bridge zeroes output immediately and drops stale packets.

## Game setup

**Option A — ETS2/ATS (recommended, no binding needed):** copy `phonewheel-scs.dll` (built by `build_plugin.ps1` or from releases) into `<game install>\bin\win_x64\plugins\`, start the game, done. The plugin registers a semantical device — steering, pedals and every phone button map to the game's own controls (`steering`, `aforward`, `abackward`, `lblinker`, `rblinker`, `flasher4way`, `horn`, `light`, `hblight`, `cam1-3`, `parkingbrake`, `quicksave`), and telemetry comes straight from the game (no shared-memory plugin needed). Details: [plugin-c/README.md](plugin-c/README.md).

**Option B — any DirectInput game (vJoy bridge):**

1. **vJoy Device 1** — on first run the bridge installs the official signed vJoy 2.2.2 driver and configures Device 1 (axes X/Z/Rz, 16 buttons) for you. To set up manually instead, install [vJoy 2.2.2](https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe) and enable Device 1 in vJoyConf with at least 11 buttons (16 recommended), then restart the bridge.
2. **In your game's controls menu**, assign: Steering = vJoy **X**, Throttle = **Z**, Brake = **Rz**. Buttons (vJoy IDs): cam1=1, indicators L/R=2/3, horn=4, lights=5, dip=6, cam2=7, cam3=8, hazard=9, handbrake=10, F5=11.
3. **ETS2 specifics** (tested profile): engine start is **End**; parking brake is **Space** (toggle — watch the dash lamp). After changing vJoyConf button counts, restart the bridge and the game.

> Games that accept only XInput (Xbox controller API) cannot see vJoy devices; DirectInput support is required. Run only one backend at a time — the plugin and the bridge both use UDP 42424/42425.

## Bridge / plugin backends

The phone link (UDP 42424, GW3T v3, failsafe, HELLO/PONG, telemetry flags) is shared by both backends:

- **Standalone bridge** (`bridge-c/`): output via direct driver ioctl (`LOAD_POSITIONS` of a `JOYSTICK_POSITION_V3`) — no `vJoyInterface.dll` at runtime; telemetry via the legacy SimTelemetryETS2 shared-memory plugin when present (rev5 layout). If another feeder owns vJoy Device 1, the bridge exits with a "busy" message.
- **SCS plugin** (`plugin-c/`, `phonewheel-scs.dll`): output via the SCS Input SDK (semantical device, pulled once per game frame); telemetry via direct `register_for_channel` subscriptions — see [plugin-c/README.md](plugin-c/README.md).
- Both: UDP `0.0.0.0:42424` (GW3T packets, 36 bytes, little-endian) + beacon UDP/42425, no HTTP server; 300 ms failsafe (steering centers, pedals/buttons release); backend token in HELLO/beacon (`VJOY` / `SCS`) is display-only on the phone.
- Console (bridge exe only): `--console` shows a live single-line status (steer/throttle/brake bars, active buttons, speed, RTT, packet count) that adapts to narrow terminals without wrapping; `--extract-vjoy-setup <path>` writes out the embedded vJoy installer.

## Profiler

Tap **PROF** in the header to open the profiler: press **START**, drive as usual (you can close the dialog — sampling continues), reopen to **STOP**, then export. It captures frame-time percentiles/FPS/jank, packet/PONG counts with RTT min/avg/max/jitter, and CPU/memory deltas, and writes a versioned JSON report (`profiler-<timestamp>.json`) that you can save to a file, share, or copy to the clipboard.

## Build

**Android client (Kotlin + Jetpack Compose):** requires JDK 17+ and Android SDK 36. The SDK is located via `ANDROID_SDK_ROOT` or untracked `android-app/local.properties`. Release signing reads `android-app/keystore.properties` (copy `android-app/keystore.properties.example` and fill in local values; gitignored). Signing key lives in `signing/release.keystore` (gitignored - back it up with its password; losing either requires uninstalling before reinstalling with a new key).

```powershell
.\build_apk.ps1   # Gradle release build + copy to PhoneWheel.apk + signature check
```

Gradle wrapper 9.1.0, Android Gradle Plugin 9.0.1 (built-in Kotlin 2.2.10 + Compose compiler), compileSdk 36, minSdk 26, targetSdk 34.

**C bridge:** `build_bridge.ps1` downloads the pinned vJoy setup (SHA-256 verified), embeds it, and compiles with MinGW gcc. Manual build without the embedded installer:

```powershell
& "C:\Program Files\mingw64\bin\gcc.exe" -O2 -std=c11 -Wall -Wextra -o bridge-c/phonewheel-bridge.exe bridge-c/*.c -lws2_32 -lm -lsetupapi -lhid -ladvapi32 -lshell32
```

**SCS plugin:** `build_plugin.ps1` compiles the shared C modules plus the C++ plugin sources with MinGW g++ and runs the mock smoke test. Manual equivalent: `make -f plugin-c/Makefile && make -f plugin-c/Makefile test`.

## Project Structure

```
android-app/
  app/
    src/main/kotlin/me/rohandacoder/phonewheel/
      MainActivity.kt   activity shell + hoisted UI state + wiring
      Steering.kt       touch steering math (gains, speed-sensitive spring)
      BitPulses.kt      120 ms vJoy button pulses (indicators, handbrake)
      net/              Protocol.kt (wire format + button bits), PhoneWheelClient.kt,
                        DriveControls.kt, TelemetrySnapshot.kt, UpdateClient.kt
      update/           UpdateController.kt (in-app GitHub-releases updater)
      profiler/         ProfilerSession.kt (metrics + JSON report)
      ui/               TruckPanel, CenterPanel, RightPanel, SteeringWheel,
                        HoldButton, ChipButton, PedalButton, HandbrakeButton,
                        AppColors, Pressable, SettingsDialog, ProfilerDialog
    src/main/res/     drawable-nodpi/ (wheel + pedal + handbrake textures), drawable/, values/
    build.gradle.kts
  build.gradle.kts
  settings.gradle.kts
  gradle/wrapper/
bridge-c/
  main.c            entry point (CLI args, bootstrap, worker threads)
  platform.h        shared Win32 feature macros + system includes
  state.h state.c   shared link state + lock + pw_stop flag
  protocol.h protocol.c  GW3T wire format + ingest
  udp.h udp.c       packet listener thread (HELLO/PONG)
  beacon.h beacon.c discovery beacon thread
  vjoy.h vjoy.c     vJoy device client + output engine (BRIDGE_MODE="VJOY")
  vjoy_install.h vjoy_install.c  first-run driver bootstrap
  telemetry.h       tel_* declarations (shm impl below, SDK impl in plugin-c)
  telemetry.c       ETS2 shared-memory poll (bridge exe only)
  console.h console.c  log + live status line
  timer.h timer.c   100 ms housekeeping tick (bridge exe only)
  vjoy.rc           embedded installer resource
  vjoy-descriptor.h Device 1 HID descriptor
  vJoy-LICENSE.txt  vJoy MIT notice
plugin-c/
  plugin_main.cpp      SCS entry points + refcounted worker runtime
  input_device.cpp     semantical input device + per-frame pull callback
  telemetry_sub.cpp    SCS channel/config subscriptions (tel_* globals)
  bridge_glue.cpp      BRIDGE_MODE="SCS", no-op output hooks, game-log logmsg
  test_mock.cpp        game-free smoke test (mock params + GW3T/HELLO round trip)
  scs-sdk/             vendored SCS SDK 1.17 headers + license
  phonewheel-scs.def   exported entry points
  Makefile
docs/superpowers/   specs/ + plans/
signing/            debug.keystore (gitignored, local only)
build_apk.ps1       Android release build
build_bridge.ps1    Bridge build (pinned vJoy setup embed + gcc)
build_plugin.ps1    Plugin build (gcc + g++ + mock smoke test)
run.ps1             One-click: install/launch app + start bridge
PhoneWheel.apk   Prebuilt signed release APK
LICENSE             Apache License 2.0
NOTICE              Attribution notice
README.md
```

## Documentation

| Resource | Description |
|---|---|
| [SCS SDK plugin spec](docs/superpowers/specs/2026-12-23-scs-sdk-plugin-design.md) | Native input + direct telemetry plugin design (API research, channel mapping, architecture) |
| [Compose rewrite spec](docs/superpowers/specs/2026-12-20-android-kotlin-compose-design.md) | Kotlin/Compose migration design (incl. protocol v2) |
| [Profiler spec](docs/superpowers/specs/2026-12-20-android-profiler-design.md) | On-device profiler + JSON report design |
| [vJoy (BrunnerInnovation)](https://github.com/BrunnerInnovation/vJoy) | Virtual joystick driver + installer upstream |
| [SCS SDK](https://modding.scssoft.com/wiki/Documentation/Engine/SDK/Telemetry) | Official ETS2/ATS input + telemetry SDK |

## License

PhoneWheel is licensed under the Apache License 2.0 — see [LICENSE](LICENSE) and the attribution notice in [NOTICE](NOTICE): derivative works must preserve attribution notices, and no trademark rights are granted. The bundled vJoy components remain under the MIT License (Copyright (c) 2017 Shaul Eizikovich) — see `bridge-c/vJoy-LICENSE.txt`; the embedded installer is redistributed unchanged per that license. The vendored SCS SDK headers remain under their own MIT-style license (Copyright (C) 2016 SCS Software) — see `plugin-c/scs-sdk/LICENSE`.
