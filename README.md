# ETS2 Gyro Wheel

Phone gyroscope / touch steering wheel + full truck controls for Euro Truck Simulator 2.
Android app `me.rohandacoder.gyrowheel` → Bun bridge (standalone exe) → ETS2 via vJoy (preferred) or keyboard.

```
phone ──UDP/TCP (LAN auto-discovery or adb reverse)──> bridge ──bun:ffi──> vJoy (analog, focus-independent)
                                                                └─bun:ffi──> SendInput/PostMessage (keyboard fallback)
                        bridge dashboard http://localhost:8787 (Bun.serve + WebSocket)
```

## Run

```powershell
.\run.ps1        # installs/opens phone app, sets adb reverse, starts bridge (exe if built, else bun run)
```

Manual:

```powershell
adb install -r ETS2GyroWheel.apk
adb reverse tcp:42424 tcp:42424          # USB/wireless-adb tunnel (optional if LAN discovery finds the PC)
adb shell am start -n me.rohandacoder.gyrowheel/.MainActivity
bun run bridge/src/index.ts              # or bridge\gyrowheel-bridge.exe
```

Bridge console shows a live single-line status (steer bar, throttle/brake bars, active buttons, RTT, packet count).
Dashboard: http://localhost:8787 — live state over WebSocket, sensitivity/deadzone/max-steer sliders, CENTER button.

## Phone controls

| Area | Controls |
|---|---|
| Bottom-left wheel | Steering display; in **TOUCH** mode drag it around its center (springs back on release) |
| Center | Link status chip (`● LIVE <mode> <RTT>ms`), big angle readout, CENTER / MODE / STREAM, PC IP + AUTO/MANUAL discovery label |
| Top-left grid | Indicators ◀ ⚠ ▶ (hazard = both), LIGHT, DIP (flash), HORN (hold), WIPER, MAP |
| Top-right | HANDBRAKE (hold), ENGINE BRAKE (toggle) |
| Middle-right | GEAR −/+ (hold), CRZ − / **CRZ** (cruise on/off toggle) / CRZ + |
| Bottom-right | **BRAKE** (left, hold) · **THROTTLE** (right, hold) |

**Steering modes** (MODE button cycles, persisted): `WHEEL` gyro yaw · `TILT` gyro roll (invertible in Settings) · `TOUCH` drag the wheel.
**Settings (⚙):** 15-second gyro calibration (learns bias, drift guard re-zeroes while still), drift-guard toggle, tilt-invert toggle, stillness threshold, reset.

**Link status tiers:** `[paused]` · `● LIVE <mode> <rms>` (bridge heartbeat fresh) · `◌ TCP · NO HB` / `◌ SENT · NO REPLY` (amber) · `○ NO LINK`.
Heartbeat + RTT: bridge echoes `PONG <ts>`; phone measures RTT on its own clock (EMA) and reports it back in each packet.

**Stream off = flush:** turning STREAM off sends a `flush` control packet and closes sockets; bridge zeroes output immediately and drops any stale/queued packets (timestamp guard).

## LAN auto-discovery

Bridge broadcasts `GYROWHEEL_BRIDGE` beacons on UDP/42425 every second (and answers `DISCOVER`).
Phone listens, auto-fills the PC IP from the beacon source, and streams over UDP — no manual IP, no `adb reverse` needed.
Typing an IP manually switches to **MANUAL** (discovery won't override). Bridge logs/logs the phone IP and shows it on the dashboard.

## ETS2 setup

**vJoy mode (recommended, analog + focus-independent):**
1. Install vJoy 2.2.2: https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe (admin; reboot if prompted)
2. Enable Device 1 in vJoyConf (axes X/Y/Z/Rx…), then restart the bridge — it auto-detects vJoy
3. In ETS2 **Options → Controls**, assign once: Steering = vJoy **X**, Throttle = **Z**, Brake = **Rz**, Parking Brake = phone HANDBRAKE button; optional buttons per `bridge/config.json` `vjoy.buttons` (hb=1, il=2, ir=3, horn=4, lights=5, gearUp=6, gearDn=7, cruiseUp=8, cruiseDn=9, eng=10, map=11, wiper=12, hz=13, dip=14, cruise=15). Flip `vjoy.invert` per-axis if a pedal is backwards.
4. Engine start in this profile is **End**; parking brake is **Space** (toggle — watch the dash lamp).

**Keyboard mode (fallback, needs ETS2 focused):** bridge holds A/D steer, W/S pedals (PWM), Space handbrake + configured keys. PostMessage mode also exists (`--mode postmsg`) but ETS2/SDL ignores posted keys — SendInput-keyboard and vJoy are the working backends.

Profile backup made before any config experiments: `Documents\Euro Truck Simulator 2\profile-backup-gyrowheel-20261215` (restore by copying back over the profile folder with the game closed).

## Bridge

- Listeners: TCP `127.0.0.1:42424` (`adb reverse`) + UDP `0.0.0.0:42424` (LAN), beacon UDP/42425, dashboard HTTP/WS `:8787`
- Backends (`bun:ffi`): `vjoy` (`vJoyInterface.dll`, `SetAxis(Value, DeviceID, Axis)` per vJoy 2.2.2 header) → `postmsg` → `keyboard` (SendInput); `--mode dry` prints mapped state
- Failsafe: no packet for 2s → steering centers, pedals/buttons release. Enter in console = re-center.
- Config: `bridge/config.json` (ports, mode, steer sensitivity/deadzone/range, vJoy axes/buttons/invert, keyboard binds, PWM period)

## Build

```powershell
.\build_apk.ps1   # APK via SDK tools only (aapt2 + javac + d8 + zipalign + apksigner; SDK at E:\AndroidSDK)
bun compile bridge/src/index.ts --trim --outfile bridge/gyrowheel-bridge.exe   # ~57MB AOT exe, config bundled
```

**C bridge (`bridge-c/main.c`, single file, ~86 KB exe):** same UDP/TCP ingest, beacon, vJoy FFI and keyboard fallback as the Bun bridge, but **no HTTP dashboard** (console live line only). `run.ps1` prefers `bridge-c\gyrowheel-bridge-c.exe`, then the Bun exe, then `bun run`, then the Python fallback.

```powershell
& "C:\Program Files\mingw64\bin\gcc.exe" -O2 -std=c11 -Wall -Wextra -o bridge-c/gyrowheel-bridge-c.exe bridge-c/main.c -lws2_32 -lm
.\bridge-c\gyrowheel-bridge-c.exe [--mode vjoy|keyboard|dry]   # default: vjoy with keyboard fallback
```

Signing key lives in `signing/debug.keystore` (gitignored — back it up; losing it requires uninstall before reinstall).

## Layout

```
android-app/   app/src/main/ (AndroidManifest.xml, res/: layout, drawables/vector icons, themes) · java/me/rohandacoder/gyrowheel/ (MainActivity, ui/SteeringView, steering/SteeringMath)
bridge/        src/index.ts (listeners, dashboard, live console line) · protocol.ts · vjoy.ts · keyboard.ts · config.json
bridge-c/      main.c (single-file C bridge, Winsock + vJoy FFI, no HTTP server)
pc/            bridge.py (legacy Python fallback: steering + handbrake only)
signing/       debug.keystore (gitignored)
build/         intermediates (gitignored, regenerable)
run.ps1        one-click: install/launch app + adb reverse + bridge (exe preferred)
build_apk.ps1  APK build
```

Game (this machine): `D:\ETS2\Bus Sim Network Base Game\game\bin\win_x64\eurotrucks2.exe`
Note: `adb reverse` is TCP-only — hence TCP default on loopback; UDP is the LAN path.
