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

PhoneWheel turns your Android phone into a steering wheel for Euro Truck Simulator 2 and American Truck Simulator. The phone app streams steering, pedals, and buttons over your LAN (UDP) to a **native game plugin** (`phonewheel-scs.dll`) that the game itself loads: the phone appears as a **semantical SCS input device** (zero in-game binding — steering, pedals and buttons map to the game's own controls) and telemetry comes straight from the game.

No extra program, no window, no driver, no key binding: **copy one DLL into the game's plugins folder, install the app on your phone, play.**

## How it works

```mermaid
flowchart LR
    subgraph Phone["Android phone (Compose app)"]
        UI["Touch wheel, texture pedals,<br/>buttons, profiler"]
        NET["net/ — GW3T protocol v3<br/>discovery, sender, reader"]
        UI --> NET
    end
    subgraph PC["Windows PC — inside the game process"]
        L["GW3T link (UDP 42424)<br/>beacon 42425, HELLO / PONG<br/>300 ms failsafe"]
        D["SCS input device<br/>steering + pedals + 11 buttons"]
        T["Telemetry subscriptions<br/>14 channels + fuel capacity"]
        L --> D
        L --> T
    end
    NET -- "LAN UDP" --> L
    D --> G["ETS2 / ATS"]
    T --> G
    G -. "speed, lights, fuel,<br/>route, indicators" .-> T
    T -. "HELLO" .-> NET
```

Phone and plugin speak **protocol v3** and exchange versions in the beacon (`PHONEWHEEL_BRIDGE 42424 SCS 3 1.0`), in HELLO replies, and in every packet. Only matching versions can play: mismatches show `INCOMPATIBLE` on the phone and are dropped with no output. The plugin runs entirely inside the game: two background threads (UDP listener + discovery beacon) and a per-frame input pull that never blocks the game.

## Quick Start

1. **Install the plugin** — copy `phonewheel-scs.dll` (from [releases](https://github.com/RohanDaCoder/PhoneWheel/releases)) into
   `<game install>\bin\win_x64\plugins\` (create the `plugins` folder if needed), then start the game.
2. **Install the app** on your phone (same LAN as the PC), open PhoneWheel, press **STREAM** — the phone auto-discovers the game.

That's everything. The game log shows `[phonewheel] registered semantical input device 'phonewheel' (14 inputs, zero config)`.

## Phone controls

| Area | Controls |
|---|---|
| Bottom-left wheel | Drag to steer (springs back on release). Textured rim rotates around its center anchor. |
| Top-left | HANDBRAKE switch texture (tap pulses the in-game parking brake once; face mirrors actual parking-brake state), LIGHT (mirrors lights state) |
| Center top | Link status chip, ⚙ settings, F5, PROF (profiler) |
| Center | Big angle + speed readouts, GAIN (LOOSE/NORMAL/HEAVY steering sensitivity), STREAM toggle |
| Top-right | CAM 1/2/3, DIP + HORN |
| Middle-right | Indicators ◀ ⚠ ▶ (hazard = both) — tap to toggle (blinks orange while on; one click registers in game); or tap the phone's **volume rocker**: VOL+ = left, VOL− = right (keys consumed while driving; states mirror the game) |
| Bottom-right | BRAKE / THROTTLE texture pedals (hold) |

**Settings (⚙):** speed-sensitive hardness toggle, full-lock angle (30–90°), wheel center-Y and wheel-size sliders, reset to defaults.

**Link status:** `[paused]` · `● LIVE SCS <RTT>ms` · `INCOMPATIBLE v<n>≠v3` · `◌ SENT · NO REPLY` · `○ NO LINK`. The plugin answers with `HELLO` (speed + versions + telemetry) and `PONG <ts>` heartbeats; the phone measures RTT on its own clock (EMA) and reports it back in each packet. Turning STREAM off (or backgrounding the app) sends flush packets so output zeroes immediately and stale packets are dropped.

## Game setup

1. Copy `phonewheel-scs.dll` into `<game install>\bin\win_x64\plugins\` — this is the location the SCS SDK documents (ATS is `bin/win_x64/plugins` as well). Alternatively register the path in the registry: `HKLM\SOFTWARE\SCS Software\Euro Truck Simulator 2\Plugins` — one string value (any name, e.g. `PhoneWheel`) whose data is the full DLL path.
2. Start the game. Done — the phone is a native semantical device, and every control already maps:

| Phone input | Game mix | Type |
| --- | --- | --- |
| Steering | `steering` | float −1..1 |
| Throttle | `aforward` | float 0..1 |
| Brake | `abackward` | float 0..1 |
| Indicators L/R | `lblinker` / `rblinker` | bool |
| Hazard | `flasher4way` | bool |
| Horn | `horn` | bool |
| Lights | `light` | bool |
| High beam | `hblight` | bool |
| Cameras 1/2/3 | `cam1` / `cam2` / `cam3` | bool |
| Handbrake | `parkingbrake` | bool |
| F5 | `quicksave` | bool |

Details, telemetry channels and the architecture: [plugin/README.md](plugin/README.md).

## Profiler

Tap **PROF** in the header to open the profiler: press **START**, drive as usual (you can close the dialog — sampling continues), reopen to **STOP**, then export. It captures frame-time percentiles/FPS/jank, packet/PONG counts with RTT min/avg/max/jitter, and CPU/memory deltas, and writes a versioned JSON report (`profiler-<timestamp>.json`) that you can save to a file, share, or copy to the clipboard.

## HUD editor

Tap **HUD** in the header to open the drag-and-drop HUD editor. Every readout the app shows — steering angle, speed, fuel bar/level/consumption, route distance, throttle/brake bars, parking brake, indicators, hazard, engine, lights, high beam, wipers — is an element you can add any number of, drag to position, resize (0.4x–3x), recolor, fade, hide, reorder or delete. The preview canvas matches the real screen shape and shows demo values; while driving the same elements render live telemetry in an overlay that never blocks the buttons underneath.

Layouts are stored as versioned JSON (`hudVersion: 1`):

- the active layout is saved automatically on every edit and restored on launch;
- named presets live on the device (`PRESETS` sheet: save/load/delete);
- **EXPORT JSON / IMPORT JSON** write and read `.json` files through the system file picker, so layouts can be shared between phones. Import is tolerant: unknown element types are skipped and reported, out-of-range values are clamped, duplicate ids are regenerated.

Toggle the overlay off with the *Custom HUD overlay* switch in Settings to get the classic fixed strip back.

## Build

**Android client (Kotlin + Jetpack Compose):** requires JDK 17+ and Android SDK 36. The SDK is located via `ANDROID_SDK_ROOT` or untracked `android-app/local.properties`. Release signing reads `android-app/keystore.properties` (copy `android-app/keystore.properties.example` and fill in local values; gitignored). Signing key lives in `signing/release.keystore` (gitignored - back it up with its password; losing either requires uninstalling before reinstalling with a new key).

```powershell
.\build_apk.ps1   # Gradle release build + signature check (output stays in android-app, APKs are gitignored)
```

Gradle wrapper 9.1.0, Android Gradle Plugin 9.0.1 (built-in Kotlin 2.2.10 + Compose compiler), compileSdk 36, minSdk 26, targetSdk 34.

**SCS plugin:** `build_plugin.ps1` compiles the C++17 plugin sources with MinGW g++ and runs the mock smoke test (game-free: mocks both `scs_*_init` registration tables, feeds channel/config values, sends real GW3T packets and checks the HELLO reply, the input event callback behavior and a full re-init cycle). Manual equivalent: `make -f plugin/Makefile && make -f plugin/Makefile test`.

## Project Structure

```
android-app/
  app/
    src/main/kotlin/me/rohandacoder/phonewheel/
      MainActivity.kt   activity shell + hoisted UI state + wiring
      Steering.kt       touch steering math (gains, speed-sensitive spring)
      BitPulses.kt      120 ms button pulses (indicators, handbrake)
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
plugin/
  plugin_main.cpp      SCS entry points + refcounted worker runtime (UDP/beacon threads)
  input_device.cpp     semantical input device + per-frame pull callback (lock-free snapshot)
  telemetry_sub.cpp    SCS channel/config subscriptions (tel_* globals)
  bridge_glue.cpp      BRIDGE_MODE="SCS", logmsg → game log
  scs_logging.h        game-log function storage
  input_device.h telemetry_sub.h   internal interfaces
  test_mock.cpp        game-free smoke test (mock params + GW3T/HELLO round trip)
  link/                the GW3T link runtime shared by the whole DLL (all C++17):
    platform.h           system includes + Win32 macros
    state.h state.cpp    link snapshot + seqlock publication
    protocol.h protocol.cpp  GW3T wire format + ingest
    udp.h udp.cpp        packet listener thread (HELLO/PONG)
    beacon.h beacon.cpp  discovery beacon thread
    telemetry.h          tel_* global declarations
    log.h                logmsg hook (→ game log)
    util.h               clamp helpers
  scs-sdk/             vendored SCS SDK 1.17 headers + license
  phonewheel-scs.def   exported entry points
  Makefile
docs/superpowers/   specs/ + plans/
signing/            debug.keystore (gitignored, local only)
build_apk.ps1       Android release build
build_plugin.ps1    Plugin build (gcc + g++ + mock smoke test)
run.ps1             Dev helper: install/launch app, then you start the game
LICENSE             Apache License 2.0
NOTICE              Attribution notice
README.md
```

## Documentation

| Resource | Description |
|---|---|
| [SCS SDK plugin spec](docs/superpowers/specs/2026-12-23-scs-sdk-plugin-design.md) | Native input + direct telemetry plugin design (API research, channel mapping, architecture) |
| [Single-DLL migration spec](docs/superpowers/specs/2026-12-23-vjoy-removal-single-dll-design.md) | vJoy removal, bridge→plugin merge, lock-free pull |
| [Compose rewrite spec](docs/superpowers/specs/2026-12-20-android-kotlin-compose-design.md) | Kotlin/Compose migration design (incl. protocol v2) |
| [Profiler spec](docs/superpowers/specs/2026-12-20-android-profiler-design.md) | On-device profiler + JSON report design |
| [SCS SDK](https://modding.scssoft.com/wiki/Documentation/Engine/SDK/Telemetry) | Official ETS2/ATS input + telemetry SDK |

## License

PhoneWheel is licensed under the Apache License 2.0 — see [LICENSE](LICENSE) and the attribution notice in [NOTICE](NOTICE): derivative works must preserve attribution notices, and no trademark rights are granted. The vendored SCS SDK headers remain under their own MIT-style license (Copyright (C) 2016 SCS Software) — see `plugin/scs-sdk/LICENSE`.
