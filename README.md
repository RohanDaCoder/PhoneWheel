# ETS2 Gyro Wheel — full phone controller

Phone gyroscope steering wheel + touch pedals/buttons for ETS2.
Package: `me.rohandacoder.gyrowheel`. PC bridge runs on **Bun** (native APIs).

```
phone (Android 11) ──TCP 127.0.0.1:42424 via `adb reverse`──┐
                   ──UDP 0.0.0.0:42424 (Wi-Fi, PC LAN IP)──┤→ bridge/ (Bun) ─┬─ bun:ffi → vJoy (analog)
                                                              │               └─ bun:ffi → SendInput (keyboard)
                                                              └─ Bun.serve dashboard http://localhost:8787 (WebSocket live state)
```

## Phone app controls (landscape)

- **Wheel (center):** hold phone facing you like a wheel, rotate to steer. `CENTER` = zero point.
  `MODE: WHEEL` rotate-around-screen-axis · `MODE: TILT` tilt top/bottom.
- **Pedals (right):** BRAKE / THROTTLE vertical drag sliders (stay where set, multi-touch ok).
- **Left:** IND ◀ ▶, LIGHTS, WIPER, MAP (toggles), HORN (hold).
- **Right buttons:** GEAR−/+, CRZ−/+ (cruise), HANDBRAKE (hold), ENG BRK (toggle).
- **PC IP field:** `127.0.0.1` = USB/Wi-Fi-adb TCP tunnel (default). Enter PC LAN IP for direct Wi-Fi UDP.

Protocol v2 (60 Hz JSON lines/datagrams): `{v:2, steer:deg, thr:0..1, brk:0..1, btn:{hb,il,ir,horn,lights,gearUp,gearDn,cruiseUp,cruiseDn,eng,map,wiper}}`

## Run

```
.\run.ps1            # adb install + launch app + adb reverse + Bun bridge GUI-dashboard
```
Manual:
```
adb install -r ETS2GyroWheel.apk
adb reverse tcp:42424 tcp:42424
adb shell am start -n me.rohandacoder.gyrowheel/.MainActivity
bun run bridge\src\index.ts                 # auto: vJoy if available, else keyboard
bun run bridge\src\index.ts --mode keyboard # force keyboard
bun run bridge\src\index.ts --mode dry      # debug: print mapped state, no output device
```
Dashboard: http://localhost:8787 — live steering/pedals/buttons via WebSocket (`/ws`),
sliders for sensitivity/deadzone/max-steer (live, `POST /api/config`), CENTER button (`POST /api/center`).
Terminal: press Enter to re-center. Ctrl+C releases all controls.

## ETS2 setup

**Keyboard mode (works now, no driver):** bridge holds A/D steer, W/S pedals
(PWM-modulated for semi-analog throttle/brake), Space handbrake, plus config keys below.
Rebind matching functions in ETS2 → Options → Controls → Keyboard if desired.

**Analog vJoy mode (recommended):**
1. Install vJoy driver (admin; from vjoystick.org / vJoy GitHub releases, enable device 1 in vJoyConf).
2. ETS2 → Options → Controls: assign **Steering = X (48)**, **Throttle = Z (50)**, **Brake = Rz (53)** axes
   of the vJoy device; assign buttons per `bridge/config.json` `vjoy.buttons` (HB=1, IND L/R=2/3, horn=4,
   lights=5, gear+/−=6/7, cruise+/−=8/9, eng brk=10, map=11, wiper=12). Flip `vjoy.invert` if a pedal is backwards.
3. Bridge auto-detects vJoy; if missing it falls back to keyboard and logs why. No `pip`/pyvjoy needed — Bun FFI loads `vJoyInterface.dll` directly.

## Standalone bridge executable (Bun AOT compile)

```
bun compile bridge/src/index.ts --trim --outfile bridge/gyrowheel-bridge.exe
```
True AOT build (`bun compile` = `bun build --compile --aot`, type-checked, machine code, no JIT): ~57 MB single-file executable, no Bun install needed to run (config.json is bundled — rebuild after config changes if you want them baked in, or edit defaults in `bridge/src/index.ts` config import). `run.ps1` prefers the exe when present, else `bun run`. Args pass through (`--mode keyboard|vjoy|postmsg|dry`, `--port`, `--http-port`). Add `--no-aot` to fall back to the JIT bundle if AOT behavior differs on your codepaths (FFI/dlopen of user32 + vJoyInterface.dll works in both).

## Bridge config — `bridge/config.json`

ports, mode, steer `{maxDeg, sensitivity, deadzoneDeg, smoothing}`,
`vjoy` {deviceId, dll path override, axes HID usages, invert, buttons},
`keyboard` {key names per function (A,D,W,S,SPACE,L,H,Z,X,E,Q,R,F,C,M,V, arrows, NUM*, COMMA, DOT…), `pwmMs`}.

## Layout

```
android-app/  src/me/rohandacoder/gyrowheel/MainActivity.java · AndroidManifest.xml (package me.rohandacoder.gyrowheel)
bridge/       Bun app: package.json · config.json · src/index.ts (Bun.listen TCP, Bun.udpSocket, Bun.serve+WS dashboard)
              src/protocol.ts (JSON v2 parse) · src/vjoy.ts (bun:ffi vJoyInterface.dll) · src/keyboard.ts (bun:ffi user32 SendInput, PWM pedals, edge pulses)
pc/bridge.py  legacy Python fallback (steering+handbrake only) — used by run.ps1 only if bun missing
build_apk.ps1 SDK-only APK build (aapt2 + javac + d8 + zipalign + apksigner; SDK E:\AndroidSDK)
run.ps1       one-click: install/launch app, adb reverse, start Bun bridge
build/        intermediates + debug.keystore
```

Game path (this machine): `D:\ETS2\Bus Sim Network Base Game\game\bin\win_x64\eurotrucks2.exe`
Note: `adb reverse` is TCP-only — hence TCP default on loopback; UDP is the Wi-Fi path.
Failsafe: no packet for 2 s → steering centers, pedals/buttons release.
