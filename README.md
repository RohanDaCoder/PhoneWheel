# PhoneWheel

Phone touch steering wheel for PC games (tested with Euro Truck Simulator 2): the Android app streams steer/throttle/brake/buttons over LAN UDP to a small C bridge, which drives a vJoy virtual joystick (Device 1: X/Z/Rz axes + buttons) that any DirectInput game can use — assign the axes in each game's controls menu. ETS2-specific bits (telemetry speed readout) degrade gracefully elsewhere.
Android app `me.rohandacoder.gyrowheel` → C bridge (`bridge-c/main.c`, native exe) → ETS2 via vJoy (preferred) or keyboard.

```
phone ──UDP/TCP (LAN auto-discovery or adb reverse)──> bridge ──LoadLibrary FFI──> vJoy (analog, focus-independent)
                                                                └─SendInput──> keyboard (fallback, needs ETS2 focused)
                        console live line in the bridge window (no HTTP server)
```

## Run

```powershell
.\run.ps1        # installs/opens phone app, sets adb reverse, starts C bridge
```

Manual:

```powershell
adb install -r ETS2GyroWheel.apk
adb reverse tcp:42424 tcp:42424          # USB/wireless-adb tunnel (optional if LAN discovery finds the PC)
adb shell am start -n me.rohandacoder.gyrowheel/.MainActivity
bridge-c\gyrowheel-bridge-c.exe          # C bridge (build: see Build section)
```

Bridge console shows a live single-line status (steer bar, throttle/brake bars, active buttons, RTT, packet count).

## Phone controls

| Area | Controls |
|---|---|
| Bottom-left wheel | Steering display; in **TOUCH** mode drag it around its center (springs back on release) |
| Center | Link status chip (`● LIVE <mode> <RTT>ms`), small F5 chip, big angle readout, CENTER / MODE / STREAM, PC IP + AUTO/MANUAL discovery label |
| Top-left | HANDBRAKE (red, press to toggle parking brake in game), LIGHT (momentary press) |
| Top-right | CAM 1/2/3 stack, DIP (flash) + HORN row |
| Middle-right | Indicators ◀ ⚠ ▶ (hazard = both) |
| Bottom-right | **BRAKE** (left, hold) · **THROTTLE** (right, hold) |

**Steering modes** (MODE button cycles, persisted): `WHEEL` gyro yaw · `TILT` gyro roll (invertible in Settings) · `TOUCH` drag the wheel.
**Settings (⚙):** 15-second gyro calibration (learns bias, drift guard re-zeroes while still), drift-guard toggle, tilt-invert toggle, stillness threshold, reset.

**Link status tiers:** `[paused]` · `● LIVE <mode> <rms>` (bridge heartbeat fresh) · `◌ TCP · NO HB` / `◌ SENT · NO REPLY` (amber) · `○ NO LINK`.
Heartbeat + RTT: bridge echoes `PONG <ts>`; phone measures RTT on its own clock (EMA) and reports it back in each packet.

**Stream off = flush:** turning STREAM off sends a `flush` control packet and closes sockets; bridge zeroes output immediately and drops any stale/queued packets (timestamp guard).

## LAN auto-discovery

Bridge broadcasts `GYROWHEEL_BRIDGE` beacons on UDP/42425 every second (and answers `DISCOVER`).
Phone listens, auto-fills the PC IP from the beacon source, and streams over UDP — no manual IP, no `adb reverse` needed.
Typing an IP manually switches to **MANUAL** (discovery won't override). Bridge logs the detected phone IP in its console.

## ETS2 setup

**vJoy mode (recommended, analog + focus-independent):**
1. Install vJoy 2.2.2: https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe (admin; reboot if prompted)
2. Enable Device 1 in vJoyConf (axes X/Y/Z/Rx…), then restart the bridge — it auto-detects vJoy
3. In ETS2 **Options → Controls**, assign once: Steering = vJoy **X**, Throttle = **Z**, Brake = **Rz**; optional buttons per the `BTN_VJOY` table in `bridge-c/main.c` (cam1=1, il=2, ir=3, horn=4, lights=5, dip=6, cam2=7, cam3=8, hz=9, hb=10, f5=11). Device 1 must be configured with ≥10 buttons (vJoyConf slider, e.g. 16+) or hz/hb silently do nothing; restart bridge + ETS2 after changing it. CAMs are pure vJoy buttons (no keyboard 1/2/3 emission in vJoy mode).
4. Engine start in this profile is **End**; parking brake is **Space** (toggle — watch the dash lamp).

**Keyboard mode (fallback, needs ETS2 focused):** bridge holds A/D steer, W/S pedals (PWM), Space handbrake + configured keys via SendInput (ETS2/SDL ignores posted messages, so no PostMessage backend).

Profile backup made before any config experiments: `Documents\Euro Truck Simulator 2\profile-backup-gyrowheel-20261215` (restore by copying back over the profile folder with the game closed).

## Bridge

- Listeners: TCP `127.0.0.1:42424` (`adb reverse`) + UDP `0.0.0.0:42424` (LAN), beacon UDP/42425. No HTTP server.
- Backends: `vjoy` (`LoadLibrary` + `GetProcAddress` on `vJoyInterface.dll`, `SetAxis(Value, DeviceID, Axis)` per vJoy 2.2.2 header) with automatic `keyboard` (SendInput) fallback; `--mode dry` drives nothing and only updates the console line
- Failsafe: no packet for 2s → steering centers, pedals/buttons release. Enter in console = re-center.
- Config: constants at the top of `bridge-c/main.c` (ports, steer sensitivity/deadzone/range, vJoy axes/buttons, keyboard scancodes, PWM period) — rebuild after editing

## Build

**Android client (Gradle):** requires JDK 17+ and Android SDK 36. The SDK is found through `ANDROID_SDK_ROOT` (`E:\AndroidSDK` on this machine) or untracked `android-app/local.properties`. Release signing reads `android-app/keystore.properties` (copy `android-app/keystore.properties.example` and fill in local values; it is gitignored).

```powershell
cd android-app
.\gradlew.bat :app:assembleRelease   # -> app\build\outputs\apk\release\app-release.apk
cd ..
.\build_apk.ps1                      # Gradle release build + copy to ETS2GyroWheel.apk + apksigner verify
```

Gradle wrapper 9.1.0, Android Gradle Plugin 9.0.1, compileSdk 36, minSdk 26, targetSdk 34. Signing key lives in `signing/debug.keystore` (gitignored - back it up; losing it requires uninstall before reinstall).

**C bridge (`bridge-c/main.c`):** the only bridge - UDP ingest, LAN beacon, vJoy driver ioctl (no DLL, no HTTP server). The build embeds the official signed vJoy 2.2.2.0 installer (MIT, see `bridge-c/vJoy-LICENSE.txt`): on a PC without the vJoy driver (or without Device 1 configured), first run installs it (one UAC prompt, possible reboot) and configures Device 1 (axes X/Z/Rz, 16 buttons), then starts normally. If vJoy device 1 is already owned by another feeder, it exits with a "busy" message. ETS2's one-time Controls assignment (see ETS2 setup) is still manual. **Protocol v2 (GW2T):** phone and bridge must both be protocol 2 — mismatches show INCOMPATIBLE on the phone and are dropped by the bridge (no vJoy output).

```powershell
.\build_bridge.ps1                   # download+verify pinned vJoy setup, embed, gcc -> bridge-c\gyrowheel-bridge-c.exe
.\bridge-c\gyrowheel-bridge-c.exe [--console] [--extract-vjoy-setup <path>]
```

## Layout

```
android-app/   Gradle root (settings.gradle.kts, build.gradle.kts, gradlew, gradle/wrapper, keystore.properties.example)
               app/src/main/ (AndroidManifest.xml, res/: drawables incl. nodpi textures, values)
               app/src/main/kotlin/me/rohandacoder/gyrowheel/ (MainActivity + Compose UI in ui/, isolated net/ protocol+client)
bridge-c/      main.c (single-file C bridge: UDP ingest, LAN beacon, direct vJoy-driver ioctl, first-run installer bootstrap, console live line)
               vjoy.rc + vjoy-descriptor.h + vJoy-LICENSE.txt (embedded setup, Device 1 config, MIT notice)
signing/       debug.keystore (gitignored)
run.ps1        one-click: install/launch app + adb reverse + bridge (exe preferred)
build_apk.ps1  Gradle release APK build + root copy + signature check
build_bridge.ps1 bridge build (pinned vJoy setup embed + gcc)
```

Game (this machine): `D:\ETS2\Bus Sim Network Base Game\game\bin\win_x64\eurotrucks2.exe`
Note: `adb reverse` is TCP-only — hence TCP default on loopback; UDP is the LAN path.
