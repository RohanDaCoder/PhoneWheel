# PhoneWheel SCS plugin (`phonewheel-scs.dll`)

Native Euro Truck Simulator 2 / American Truck Simulator plugin for
PhoneWheel — and the **only** PC component: it hosts the entire GW3T link
(UDP listener, discovery beacon, HELLO/PONG, 300 ms failsafe) inside the
game process. It registers the phone as a **semantical input device** through
the official SCS Input SDK (no key binding needed) and subscribes to the
telemetry channels the phone displays **directly** (no shared-memory
plugin). Install = copy the DLL + install the Android app.

Design and API research: `docs/superpowers/specs/2026-12-23-scs-sdk-plugin-design.md`;
vJoy removal / merge / lock-free pull: `docs/superpowers/specs/2026-12-23-vjoy-removal-single-dll-design.md`.

## Install (ETS2)

1. Build (or download from the repo releases) `phonewheel-scs.dll` (x64).
2. Copy it into the game's plugin directory:
   `<ETS2 install>\bin\win_x64\plugins\phonewheel-scs.dll`
   (create the `plugins` folder if needed — this is the location the SDK
   readme documents; ATS is `bin/win_x64/plugins` as well).
   Alternatively register the path in the registry:
   `HKLM\SOFTWARE\SCS Software\Euro Truck Simulator 2\Plugins` — one string
   value (any name, e.g. `PhoneWheel`) whose data is the full DLL path.
3. Start the game. The game log shows `[phonewheel] registered semantical
   input device 'phonewheel' (14 inputs, zero config)` and the UDP listener
   binds ports 42424/42425. Use the phone app as usual — it auto-discovers
   the plugin (`HELLO SCS ...`).

Nothing else runs on the PC: no bridge executable, no vJoy driver, no
console window. (Only one game instance can own UDP 42424 at a time.)

## What the game gets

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

These map to the game's own semantical mixes (verified against
`controls.sii`), so no in-game binding is required.

Telemetry subscribed: `truck.speed` (→ km/h), `truck.brake.parking`,
`truck.lblinker`/`truck.rblinker` (indicator engaged),
`truck.light.lblinker`/`truck.light.rblinker` (lamp phase for blink sync),
`truck.light.parking`/`truck.light.beam.low`/`truck.light.beam.high`,
`truck.wipers`, `truck.engine.enabled`, `truck.fuel.amount`,
`truck.fuel.consumption.average` (converted L/km → L/100km),
`truck.navigation.distance` (remaining route meters), plus the
`fuel.capacity` attribute from the truck configuration event.

## Threading

- **Game main thread:** all SDK calls, the per-frame input pull (lock-free
  seqlock snapshot — never waits on the workers), telemetry callbacks.
- **UDP worker** (HIGHEST priority): GW3T ingest + HELLO/PONG; the only
  writer of the link state.
- **Beacon worker:** discovery broadcast/unicast.
- Background threads never call SDK functions; all game interaction happens
  inside the entry points and callbacks the game invokes on its main thread.

## Build

From the repository root (MinGW-w64 gcc + g++, e.g. MSYS2 UCRT64):

```powershell
.\build_plugin.ps1          # builds plugin-c\phonewheel-scs.dll + runs the mock smoke test
.\build_plugin.ps1 -SkipTest
```

Or with make: `make -f plugin-c/Makefile && make -f plugin-c/Makefile test`.

## Layout

```
plugin-c/
  plugin_main.cpp      SCS entry points + refcounted worker runtime (UDP/beacon threads)
  input_device.cpp     semantical input device + per-frame pull callback (lock-free snapshot)
  telemetry_sub.cpp    channel + configuration subscriptions (tel_* globals)
  bridge_glue.cpp      BRIDGE_MODE="SCS", logmsg → game log
  scs_logging.h        game-log function storage
  input_device.h telemetry_sub.h   internal interfaces
  phonewheel-scs.def   exported entry points
  test_mock.cpp        game-free smoke test (mock params + real GW3T/HELLO round trip)
  link/                GW3T link runtime (platform, state+seqlock, protocol,
                       udp, beacon, telemetry globals, logmsg, util)
  scs-sdk/             vendored SCS SDK 1.17 headers (see scs-sdk/README.md)
  Makefile
```
