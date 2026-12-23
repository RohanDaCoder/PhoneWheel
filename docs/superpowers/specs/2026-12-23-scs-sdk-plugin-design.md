# SCS SDK Plugin (Native Input + Direct Telemetry) Design

Date: 2026-12-23
Status: Approved design

## Goal

Replace the two external dependencies of the PhoneWheel Windows bridge when
running inside Euro Truck Simulator 2 / American Truck Simulator:

- **vJoy virtual joystick** (input path) with a **native SCS input device**
  registered through the official SCS Input SDK.
- **`Local\SimTelemetryETS2` shared-memory polling** (telemetry path) with
  **direct SCS telemetry channel subscriptions** inside the same DLL.

The result is a single ETS2/ATS plugin DLL (`phonewheel-scs.dll`) that hosts
the existing GW3T UDP link: the phone keeps working without any app change
(protocol v3, UDP 42424, discovery 42425, HELLO/PONG, same telemetry flag
meanings), while ETS2 gets the steering/pedal/button data as a first-class
semantical input device and the telemetry comes straight from the game
instead of a third-party shared-memory plugin.

## Sources of truth (all APIs verified against these)

| Source | What it proved |
| --- | --- |
| SCS SDK 1.17 (`scs_sdk_1_17.zip`, SHA-256 `9bf8e893...e8a35c0`, from <https://modding.scssoft.com/wiki/Documentation/Engine/SDK/Telemetry>, latest stable) | Input + telemetry headers, examples, readme, license |
| `nlhans/ets2-sdk-plugin` (legacy reference) | Which channels fed the rev5 shared-memory fields PhoneWheel reads today |
| `ETS2LA/scs-sdk-controller` (modern input reference) | Semantical device pattern; the mix names PhoneWheel needs, generated from the game's `controls.sii` |
| `ETS2LA/telemetry`, `ETS2LA/controller` (modern references) | Channel + configuration-event registration patterns, worker-thread discipline |

## Part 1: Native input SDK (verified)

Files: `sdk/include/scssdk_input.h`, `scssdk_input_device.h`,
`scssdk_input_event.h`, `scssdk_value.h`, `sdk/readme.txt`,
`sdk/examples/input/`, `sdk/examples/input_semantical/`.

### Entry points and versioning

- The DLL exports `scs_input_init` / `scs_input_shutdown`
  (`scssdk_input.h`, lines 70 / 78). Signature:
  `SCSAPI_RESULT scs_input_init(const scs_u32_t version, const scs_input_init_params_t *const params)`.
- The game tries its newest API version first and walks down while the plugin
  returns `SCS_RESULT_unsupported`. Current API version:
  `SCS_INPUT_VERSION_1_00` (`scssdk_input.h:22-23`).
- Params struct: `scs_input_init_params_v100_t` (`scssdk_input.h:40-52`) =
  `common` (`scs_sdk_init_params_v100_t` from `scssdk.h:152-206`: `game_name`,
  `game_id`, `game_version`, `log`) + `register_device` function pointer.
- `scs_input_shutdown(void)` is called only after a successful init
  (`scssdk_input.h:72-79`). Readme.txt lines 12: init/de-init cycles may
  repeat several times per load, and there may be several load/unload cycles
  per game process.

### Device registration

- `register_device(const scs_input_device_t *const device_info)` — **only
  callable from `scs_input_init`** (`scssdk_input_device.h:176-182`).
  Devices are automatically unregistered before `scs_input_shutdown` is
  called.
- `scs_input_device_t` (`scssdk_input_device.h:107-171`): `name` (config-file
  name, lowercase/digits/underscore, unique among all input plugins),
  `display_name` (user-visible, letters/digits/underscore/space/dot), `type`,
  `input_count`, `inputs`, `callback_context`, optional
  `input_active_callback`, required `input_event_callback`.
- Device types (`scssdk_input_device.h:20-42`):
  - `SCS_INPUT_DEVICE_TYPE_generic` (1): bindable in the game UI like a
    joystick; user must assign axes/buttons manually.
  - `SCS_INPUT_DEVICE_TYPE_semantical` (2): inputs map **directly to game
    mixes with the same name** ("the same way the Steam Input works"). No
    binding UI; works with zero user configuration, but the mapping is fixed
    and needs a plugin update if the game mixes change. The header states a
    mix is likely supported when a fresh `controls.sii` references
    `semantical.<mixname>?0`.
- Per-input description `scs_input_device_input_t` (`scssdk_input_device.h:54-94`):
  `name` (mix name), `display_name`, `value_type` — **only `SCS_VALUE_TYPE_bool`
  (1) and `SCS_VALUE_TYPE_float` (5) are supported** (`scssdk_value.h:14-19`).
- `SCS_INPUT_MAX_INPUT_COUNT = 400` (`scssdk_input_device.h:49`).

### Event delivery model (pull)

`scssdk_input_event.h`:

- The **game calls** the registered `input_event_callback` repeatedly at the
  start of each rendering frame (readme.txt line 63: "processing of inputs
  happens at start of each rendering frame") **while the device is active**,
  until the callback returns `SCS_RESULT_not_found` (`scssdk_input_event.h:51-62`).
- Each call fills one `scs_input_event_t` (`scssdk_input_event.h:18-36`):
  `input_index` + value in `value_bool`/`value_float` (must match the type
  the input was registered with).
- Callback flags (`scssdk_input_event.h:41-43`):
  `SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame` (0x1) — first call in this
  frame; `..._first_after_activation` (0x2) — first call after the device
  became active (implies first_in_frame).
- Any return value other than `SCS_RESULT_ok` / `SCS_RESULT_not_found`
  **disconnects the device** (`scssdk_input_event.h:60-61`).
- "This function is called on the main thread and must be quick"
  (`scssdk_input_event.h:53`).
- Because the game *pulls*, the plugin does not push: it keeps the latest
  input state and reports changed inputs each frame. The official generic
  example notes that with few inputs it is fine to emit events even when
  unchanged (`examples/input/input.cpp:172-174`); PhoneWheel emits only
  changes (plus a full resync after (re)activation) since axes change at
  phone packet rate anyway.

### Device activation / deactivation

- Optional `input_active_callback(const scs_u8_t active, const scs_context_t context)`
  (`scssdk_input_device.h:97-102`) fires when the device activity state
  changes; the event callback is only invoked while active
  (`scssdk_input_device.h:163-169`). On the first event call after
  activation, `first_after_activation` is set — a full resync point. There is
  no dynamic add/remove of devices (readme.txt line 55).

### Thread safety and callback restrictions

- readme.txt lines 25-31: the APIs are **not thread safe**. The game calls
  all plugin functions from a single (main) thread, and all calls *back into
  the game* (e.g. `register_device`, `register_for_channel`) must happen only
  on that thread and only while the plugin runs as a result of a direct call
  from the game. Background worker threads therefore **never** call SDK
  functions; they only exchange data through the lock-protected `InState` and
  plain volatile telemetry globals, which the game-thread callbacks read.
- If one plugin provides more than one API, "the order in which their
  initialization, shutdown or other callbacks happen is undefined"
  (readme.txt line 31) — the DLL must work regardless of whether
  `scs_input_init` or `scs_telemetry_init` runs first.

### Semantical mix names for PhoneWheel (verified, not guessed)

`ETS2LA/scs-sdk-controller` generates its 297-input semantical device from
the game's `controls.sii` (`tools/generate.py`, `tools/controls_spec.txt`).
The mixes PhoneWheel needs are all present there
(`tools/controls_spec.txt` lines 69-71, 112-119, 208-218, 262):

| PhoneWheel input | SCS semantical mix | Type | Game semantics |
| --- | --- | --- | --- |
| steer axis (-1..1) | `steering` | float | Steering, -1 full left, +1 full right |
| thr axis (0..1) | `aforward` | float | Throttle pedal |
| brk axis (0..1) | `abackward` | float | Service brake pedal |
| B_IL indicator left | `lblinker` | bool | Left blinker toggle (press) |
| B_IR indicator right | `rblinker` | bool | Right blinker toggle (press) |
| B_HZ hazard | `flasher4way` | bool | Hazard lights toggle (press) |
| B_HORN horn | `horn` | bool | Horn while held |
| B_LIGHTS lights | `light` | bool | Cycle lights (press) |
| B_DIP high beam | `hblight` | bool | Toggle high beams (press) |
| B_CAM1..3 cameras | `cam1` / `cam2` / `cam3` | bool | Select camera slot (press) |
| B_HB handbrake | `parkingbrake` | bool | Toggle parking brake (press) |
| B_F5 quick save | `quicksave` | bool | Quick-save (press) |

This reproduces exactly the vJoy binding table documented in README ("Game
setup" step 2) with zero user configuration. Buttons keep level semantics
(bit set while the phone holds it, one frame minimum via BitPulses), which is
what the game's press/hold mixes expect.

## Part 2: Manual telemetry subscriptions (verified)

Files: `sdk/include/scssdk_telemetry.h`, `scssdk_telemetry_channel.h`,
`scssdk_telemetry_event.h`, `common/scssdk_telemetry_truck_common_channels.h`,
`common/scssdk_telemetry_common_configs.h`,
`eurotrucks2/scssdk_telemetry_eut2.h`, `examples/telemetry/telemetry.cpp`.

### Initialization and shutdown

- `SCSAPI_RESULT scs_telemetry_init(const scs_u32_t version, const scs_telemetry_init_params_t *const params)`
  and `SCSAPI_VOID scs_telemetry_shutdown(void)`
  (`scssdk_telemetry.h:93-101`). Telemetry starts **paused** at init time
  (`scssdk_telemetry.h:87-89`).
- API versions: `SCS_TELEMETRY_VERSION_1_00` and `_1_01` (adds s64 + gameplay
  events), `SCS_TELEMETRY_VERSION_CURRENT = 1_01`
  (`scssdk_telemetry.h:26-29`); `scs_telemetry_init_params_v101_t` is a
  typedef of `v100` (`scssdk_telemetry.h:73`).
- Params (`scssdk_telemetry.h:45-67`): `common` plus
  `register_for_event` / `unregister_from_event` /
  `register_for_channel` / `unregister_from_channel`.

### Channel registration (the exact API for per-channel subscription)

`scssdk_telemetry_channel.h:64-84`:

```c
scs_result_t register_for_channel(
    const scs_string_t name,          // channel name, e.g. "truck.speed"
    const scs_u32_t   index,          // SCS_U32_NIL for normal channels
    const scs_value_type_t type,      // requested value type
    const scs_u32_t   flags,          // none | each_frame | no_value
    const scs_telemetry_channel_callback_t callback,
    const scs_context_t context);
```

- Callback signature (`scssdk_telemetry_channel.h:64`):
  `(const scs_string_t name, const scs_u32_t index, const scs_value_t *const value, const scs_context_t context)`.
  The value uses the requested type; it is `NULL` **iff** the
  `SCS_TELEMETRY_CHANNEL_FLAG_no_value` (0x2) flag was given at registration
  and the value is currently unavailable (`scssdk_telemetry_channel.h:45-50`).
- Registration is legal **only** from `scs_telemetry_init` or from within any
  **event** callback (not from channel callbacks)
  (`scssdk_telemetry_channel.h:73-74`). At most one callback per
  (name, index, type). Callback call order is undefined.
- Flags (`scssdk_telemetry_channel.h:22-51`): default = only on change;
  `each_frame` (0x1) = also call when unchanged; `no_value` (0x2) = also
  call with `value == NULL` when unavailable (this is how the plugin learns
  that a value disappeared).
- Unregistered channels are dropped automatically at shutdown
  (`scssdk_telemetry_channel.h:89-91`).

### Events used

`scssdk_telemetry_event.h`:

- `SCS_TELEMETRY_EVENT_configuration` (5) — `scs_telemetry_configuration_t
  {id, attributes[]}` (`scssdk_telemetry_event.h:144-169`); the initial
  configuration is delivered **after** successful init but **before** any
  other callback, so the plugin must register for it *during*
  `scs_telemetry_init` to catch it (`scssdk_telemetry_event.h:62-70`).
  Attributes are `scs_named_value_t` arrays terminated by a NULL name.
- Frame order per `scssdk_telemetry_event.h:82-89`: configuration events,
  paused/started, FRAME_START, gameplay events, channel callbacks, FRAME_END.

### PhoneWheel → SCS telemetry channel mapping (all verified in SDK 1.17 headers)

PhoneWheel's legacy shared-memory subset (AGENTS.md "Telemetry" gotcha +
`bridge-c/telemetry.c`) maps to these channels — every name and type below
is copied from `common/scssdk_telemetry_truck_common_channels.h` /
`common/scssdk_telemetry_common_configs.h` (definition lines noted), and the
legacy equivalence is cross-checked against `nlhans/ets2-sdk-plugin`
`ets2-telemetry/src/ets2-telemetry.cpp` (`registerChannel` lines 384-457):

| PhoneWheel field (legacy source) | SCS channel / config | Type | Unit handling |
| --- | --- | --- | --- |
| `speed_kmh` (shm speed @24, m/s) | `SCS_TELEMETRY_TRUCK_CHANNEL_speed` = `"truck.speed"` (line 114) | float | m/s, negative = reverse; km/h = \|v\|*3.6, sanity window as today |
| `tel_flags` bit 0x1 parkBrake (@582) | `"truck.brake.parking"` (line 270) | bool | direct |
| `tel_flags` bit 0x2 blinkerLeftOn (@588) | `"truck.lblinker"` (line 451) | bool | logical enable state (steady; header comment lines 442-449) |
| `tel_flags` bit 0x4 blinkerRightOn (@589) | `"truck.rblinker"` (line 463) | bool | logical enable state |
| `tel_flags` bit 0x100 blinkerLeftActive/lamp phase (@586) | `"truck.light.lblinker"` (line 481) | bool | lamp currently on — the blinking phase |
| `tel_flags` bit 0x200 blinkerRightActive/lamp phase (@587) | `"truck.light.rblinker"` (line 488) | bool | lamp phase |
| `tel_flags` bit 0x8 lightsParking (@590) | `"truck.light.parking"` (line 495) | bool | direct |
| `tel_flags` bit 0x10 lightsBeamLow (@591) | `"truck.light.beam.low"` (line 502) | bool | direct |
| `tel_flags` bit 0x20 lightsBeamHigh (@592) | `"truck.light.beam.high"` (line 509) | bool | direct |
| `tel_flags` bit 0x40 wipers (@581) | `"truck.wipers"` (line 559) | bool | wipers enabled (any state) |
| `tel_flags` bit 0x80 engineEnabled (@585) | `"truck.engine.enabled"` (line 439) | bool | direct |
| `tel_fuel` (fuel @88) | `"truck.fuel.amount"` (line 326) | float | liters |
| `tel_fuelcap` (capacity @92) | config attribute `"fuel.capacity"` = `SCS_TELEMETRY_CONFIG_ATTRIBUTE_fuel_capacity` (configs line 292), delivered in the `SCS_TELEMETRY_EVENT_configuration` event for the `"truck"` configuration | float | liters |
| `tel_fuelcons` (avgConsumption @100) | `"truck.fuel.consumption.average"` (line 340) | float | **liters/km in the SDK**; phone displays L/100km → multiply by 100 (fixes a legacy unit bug inherited from the shm stack) |
| `tel_route_m` (routeDistance @872) | `"truck.navigation.distance"` (line 654) | float | meters, remaining distance used by the advisor (nlhans maps the same channel to `routeDistance`, src line 457) |

Two deliberate semantic notes:

1. **Blinker logical vs lamp**: the legacy bridge read nlhans' confusingly
   named fields (`blinkerLeftOn`@588 ← `light.lblinker`, `blinkerLeftActive`@586
   ← `lblinker`), which effectively swapped the two. The SDK documentation is
   unambiguous (`truck.lblinker` = steady logical state, does not blink;
   `truck.light.lblinker` = lamp currently on). The plugin maps by documented
   meaning: TF_IL/TF_IR ← logical channels, TF_IL_PHASE/TF_IR_PHASE ← lamp
   channels — matching what the phone UI actually wants (engaged state vs
   blink-sync phase) and identical in both SDK 1.5 (nlhans' vendored copy)
   and 1.17.
2. **Fuel consumption unit**: the SDK channel is L/km; the phone formats it
   as "L/100km", so the plugin converts (×100). The legacy stack forwarded
   the raw value, so the phone under-reported consumption by 100x; this
   fixes the display to match its label.

Unavailable-value handling: every channel above is registered with
`SCS_TELEMETRY_CHANNEL_FLAG_no_value`; a `NULL` value (or `SCS_RESULT_not_found`
at registration, treated as default per readme.txt line 39) resets that
field to its off/zero value. `tel_available` becomes 1 after a successful
`scs_telemetry_init` and 0 at shutdown — the phone's "trust the flags" bit.

## Part 3: DLL architecture

```
                ETS2 / ATS game process (single main thread)
  ┌────────────────────────────────────────────────────────────────────┐
  │  Loads phonewheel-scs.dll from bin/win_x64/plugins (or registry)   │
  │                                                                    │
  │  scs_input_init ──┐          scs_telemetry_init ──┐                │
  │                   ▼                               ▼                │
  │        input_device.cpp                  telemetry_sub.cpp          │
  │   register_device(14 semantical      register_for_channel × 14      │
  │   inputs: steering, aforward,        + configuration event          │
  │   abackward + 11 bool buttons)       (fuel.capacity)                │
  │                   │                               │                │
  │        input_event_callback          channel callbacks              │
  │   (game pulls per frame;             (write tel_* globals)          │
  │   snapshots InState under lock)                                     │
  │                   │                               │                │
  │  └─────── shared runtime (refcounted) ───────┘                      │
  │        state.c (InState + CRITICAL_SECTION)                        │
  │        udp.c  (GW3T listener 42424 + HELLO/PONG + telemetry)       │
  │        beacon.c (broadcast 42425 + DISCOVER)                       │
  │        protocol.c (ingest: magic/version gate, stale drop,         │
  │                   flush, clamping) — unchanged                     │
  │        bridge_glue.cpp: BRIDGE_MODE="SCS", no-op apply/release,    │
  │                         logmsg → scs log                           │
  └────────────────────────────────────────────────────────────────────┘
                 ▲ GW3T v3 packets (36 B)      │ HELLO/PONG + beacon
                 └── Android app (unchanged) ──┘
```

- **File layout**: new `plugin-c/` folder (one purpose per file, mirroring
  `bridge-c/`): `plugin_main.cpp` (entry points + runtime lifecycle),
  `input_device.cpp`, `telemetry_sub.cpp`, `bridge_glue.cpp`, vendored
  `scs-sdk/` headers, `phonewheel-scs.def`, `test_mock.cpp` (CI harness).
  The bridge exe remains the vJoy path and is unchanged in behavior.
- **Shared modules**: `bridge-c/{platform.h, util.h, state.*, protocol.*,
  udp.*, beacon.*}` are compiled into both targets. Two shared-file changes
  make that safe: (a) `__cplusplus` guards in the shared headers so the C++
  plugin TUs link against the C modules; (b) the hard-coded `"VJOY"` mode
  token in the HELLO/beacon text becomes the `BRIDGE_MODE` variable
  (`"VJOY"` in the exe, `"SCS"` in the DLL) — the phone treats the mode
  token as free text (Protocol.kt `parseHello`/`parseBeacon` keep it as
  display-only `mode`; only `proto == 3` is validated), so protocol v3 and
  the existing APK remain fully compatible.
- **Push→pull adaptation**: the vJoy engine *pushed* axes/buttons on
  change (`apply_locked()`). The SCS input API *pulls* — so in the DLL
  `apply_locked()`/`release_locked()` become no-ops (the ingest's state
  updates are picked up by the per-frame event callback). The 300 ms
  failsafe moves into the event callback: when the link is stale the
  reported targets are neutral (steer 0, pedals 0, buttons 0) — same
  observable behavior as the vJoy release path.
- **Telemetry replaces shm polling**: `telemetry_sub.cpp` implements the
  `tel_*` globals declared in `bridge-c/telemetry.h` (same names, types and
  meanings), so `udp.c`'s HELLO composition is untouched. The timer thread
  is not needed in the DLL (no failsafe re-push, no status line, no
  polling): fewer threads inside the game process.
- **Game compatibility gate**: accept `game_id` `eut2`/`ats`; warn to the
  game log otherwise (mirrors `examples/input/input.cpp:211-247`).

## Lifecycle and threading considerations

1. **Undefined API ordering**: whichever of `scs_input_init` /
   `scs_telemetry_init` runs first starts the shared runtime (WSAStartup,
   state init, UDP + beacon threads) through an interlocked refcount; the
   last shutdown stops it (readme.txt line 31). Both entry points must
   succeed independently — telemetry works even if input registration
   fails, and vice versa.
2. **Init/de-init cycles** (`sdk reinit`) repeat init/shutdown on a live
   DLL: every global must return to its post-init state on shutdown
   (channels auto-unregister, device auto-unregisters; the runtime refcount
   restarts the workers; `InState` keeps last link state or resets, either
   is safe because the callback re-syncs on `first_after_activation`).
3. **Thread roles**:
   - Game main thread: all SDK calls (registrations), the per-frame input
     event callback, telemetry channel/config callbacks. Never blocks on
     network (the callback only snapshots `InState` under the
     `CRITICAL_SECTION`, which the UDP thread holds only for microseconds).
   - UDP thread (own thread, HIGHEST priority as today): recv/ingest/HELLO.
     Calls no SDK function; reads `tel_*` volatiles when composing HELLO.
   - Beacon thread: broadcast + DISCOVER answers. No SDK calls.
4. **Shutdown ordering**: `scs_input_shutdown` and `scs_telemetry_shutdown`
   each run on the game main thread. The last one sets a stop flag, closes
   the sockets (the UDP poll uses a 200 ms timeout so threads observe the
   flag promptly), joins both threads with a bounded wait (never block the
   game indefinitely), then `WSACleanup`. `DllMain` only sets
   `DisableThreadLibraryCalls` and, on `DLL_PROCESS_DETACH`, performs
   best-effort socket closes — no joins or waits under the loader lock.
5. **Crash-safety of the game**: all callbacks return `SCS_RESULT_ok` /
   `not_found` as documented; any other result would disconnect the device
   (`scssdk_input_event.h:60-61`). Channel callbacks are `void`. No
   exceptions are allowed to escape the callbacks (C++ TUs compile with
   `-fno-exceptions`-style discipline: no throwing constructs used).
6. **Installation**: readme.txt lines 7-10 — the game loads plugins from the
   `plugins` subdirectory of the game binary directory (ETS2 64-bit:
   `<install>\bin\win_x64\plugins\phonewheel-scs.dll`) or via the registry
   key `HKLM\SOFTWARE\SCS Software\Euro Truck Simulator 2\Plugins` (one REG_SZ
   value per plugin path). ETS2 is 64-bit, so the DLL is built x64 only.

## Wire protocol compatibility (unchanged)

- GW3T v3 36-byte packet layout, magic, PROTO_VER 3: unchanged (`protocol.h`).
- UDP 42424 (GW3T + HELLO/PONG), discovery beacon 42425
  (`PHONEWHEEL_BRIDGE <port> <mode> 3 1.0` + DISCOVER unicast replies):
  unchanged apart from the mode token text.
- HELLO reply payload and rate (~1/s while phone packets flow): unchanged
  format `HELLO <mode> <speed_kmh> <proto> <ver> <telAvail> <telFlags>
  <fuelL> <fuelCap> <fuelCons> <routeM>`.
- Telemetry flag meanings (bits 1/2/4/8/16/32/64/128/256/512): unchanged
  meanings as documented in `bridge-c/telemetry.h`.
- Fail-closed version gate: unchanged (ingest drops wrong-magic/proto
  packets with no input output).

## Out of scope

- Changing the Android app, wire format, ports, or flag meanings.
- Removing or changing the standalone vJoy bridge exe (kept as the
  non-ETS2/ATS path).
- Linux/macOS plugin builds (SDK supports them; Windows is PhoneWheel's
  platform).
- In-game force feedback or additional telemetry channels beyond the set
  PhoneWheel uses today.
