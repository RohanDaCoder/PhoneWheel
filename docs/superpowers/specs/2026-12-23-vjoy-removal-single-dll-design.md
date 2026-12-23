# vJoy Removal & Single-DLL Design (bridge → plugin merge)

**Date:** 2026-12-23
**Status:** accepted
**Supersedes:** the dual-backend architecture described in
`2026-12-23-scs-sdk-plugin-design.md` §"Out of scope" (the bridge exe is no
longer kept) and the vJoy sections of `README.md` / `AGENTS.md`.

## Goal

One artifact per platform, nothing else to run:

- **Player install = copy `phonewheel-scs.dll` into
  `<game>\bin\win_x64\plugins\` + install the Android APK.** No bridge exe,
  no vJoy driver, no console window, no extra process of any kind.
- The vJoy backend (standalone bridge exe) is **removed from the repo**:
  source, build script, CI workflow, release asset, license notice.
- The GW3T v3 wire protocol, UDP 42424/42425, HELLO/PONG, telemetry flag
  meanings and the Android app stay **byte-compatible** (the phone keeps
  working with existing installs; the mode token it displays is now always
  `SCS`).
- The per-frame input pull becomes **fully lock-free** (seqlock snapshot) so
  the game main thread never waits on the UDP worker — the plugin's async
  design tightened to its conclusion.

## Why now

- The SCS plugin already hosts the complete bridge runtime (refcounted UDP
  + beacon workers, version gate, failsafe, HELLO/PONG with telemetry).
  Keeping a second, vJoy-based backend doubles the build/CI/release/docs
  surface for a path the game-native plugin makes obsolete for
  ETS2/ATS — which is PhoneWheel's stated target.
- vJoy requires a signed kernel driver install (UAC, possible reboot) and
  manual in-game binding; the plugin needs neither. "Paste DLL + install
  app" is the whole UX.

## What is removed

| Removed | Reason |
| --- | --- |
| `bridge-c/main.c`, `vjoy.*`, `vjoy_install.*`, `vjoy.rc`, `vjoy-descriptor.h`, `VJoy-LICENSE.txt`, `console.*`, `timer.*`, `telemetry.c` | exe-only modules; no consumer left |
| `build_bridge.ps1`, `.github/workflows/bridge.yml` | build + CI for the exe |
| release `bridge` job, `PhoneWheel-bridge-<tag>.exe` asset, manifest `windows-x86_64` (exe) key | release surface |
| `NOTICE` vJoy attribution, README/AGENTS vJoy sections | nothing vJoy is bundled anymore |
| committed `PhoneWheel.apk` (untracked; `*.apk` gitignored) | releases build the APK in CI; a committed binary rots |

The shared link modules move **into the plugin** (they are the plugin's
ingest path now, not a shared bridge/exe base):

| From `bridge-c/` | To `plugin-c/link/` | Change |
| --- | --- | --- |
| `platform.h` | `platform.h` | drop `setupapi/hidsdi/shellapi/winioctl/wchar` (vJoy-only deps) |
| `util.h` | `util.h` | none |
| `state.h` / `state.c` | same | seqlock replaces `CRITICAL_SECTION` (below) |
| `protocol.h` / `protocol.c` | same | drop `vjoy.h` include + `apply_locked()` push hooks (pull model needs none) |
| `udp.h` / `udp.c` | same | `console.h` → `link/log.h` |
| `beacon.h` / `beacon.c` | same | `console.h` → `link/log.h` |
| `telemetry.h` | `link/telemetry.h` | keeps only the `tel_*` global declarations (the shm `telemetry_tick` API dies with the exe) |

`logmsg` (was declared in `console.h`, defined per-target) is declared in
`link/log.h` and defined only in `bridge_glue.cpp` (redirected into the game
log). `console.c`/`draw_status` die with the exe.

## Async tightening: seqlock instead of CRITICAL_SECTION

Threading model (unchanged roles):

- **UDP worker** (single writer while running): recv → `ingest()` → HELLO/PONG.
- **Beacon worker**: discovery broadcast/unicast, no SDK calls.
- **Game main thread**: SDK init/shutdown, per-frame input pull, telemetry
  callbacks. Must never block on the workers.

The last shared lock was the `CRITICAL_SECTION` around `InState`: the UDP
writer held it microseconds per packet, and the per-frame pull took it once
per frame. It is replaced by a classic seqlock in `state.c`:

- writer: `in_write_begin()` / `in_write_end()` (InterlockedIncrement →
  sequence odd/even) around each state mutation — only the UDP thread calls
  these while workers run; the game thread writes `in` only **before the
  worker starts / after it joins** (`reset_link_state` in `workers_start/
  workers_stop`), so single-writer discipline holds without a lock.
- reader: `in_snapshot()` — acquire-read the sequence (InterlockedCompare-
  Exchange no-op trick), copy the struct, re-read; retry while unstable.
  The per-frame callback now runs entirely lock-free.

x86 provides the needed load/store ordering; the Interlocked RMWs supply
the compiler + CPU fences. `tel_*` volatiles are already single-writer
(game thread) / single-reader (UDP thread) aligned words — unchanged.

## Protocol compatibility (unchanged)

- GW3T v3 packet (36 B, magic, PROTO_VER 3), ports 42424/42425: unchanged.
- Beacon text `PHONEWHEEL_BRIDGE <port> <mode> 3 1.0` and HELLO
  `HELLO <mode> <speed> <proto> <ver> <tel…>`: unchanged format; the mode
  token is now always `SCS` (`BRIDGE_MODE` in `bridge_glue.cpp`). The phone
  treats the token as free text.
- 300 ms failsafe, flush packets, stale-packet drop, fail-closed version
  gate: unchanged (in `protocol.c` / `input_device.cpp`).
- Telemetry flag bits and units (L/100km conversion, lamp-phase channels):
  unchanged (`telemetry_sub.cpp`).

## Build / CI / release

- `make -f plugin-c/Makefile` + `build_plugin.ps1`: sources from
  `plugin-c/link/*.c`, `-Iplugin-c/link`; link unchanged (`-lws2_32` only —
  the setupapi/hid/shell32 deps were vJoy's).
- `plugin.yml` unchanged in effect (still builds + mock-tests + checks
  exports); `bridge.yml` deleted; `android.yml` unchanged.
- `release.yml`: `android` + `plugin` jobs; manifest keys `assets.android`
  and `assets.windows-x86_64-plugin` (the exe key is removed — the app only
  reads `assets.android`, extra keys are additive).
- `run.ps1` (dev convenience): installs the Gradle-built APK + launches the
  app, then tells the developer to start the game (no exe to start).

## Risks & mitigations

- **File moves break include paths** → single self-consistent commit; CI
  compiles on every push (windows MSYS2), mock test covers registration,
  UDP round trip, resync/change/failsafe, re-init cycles.
- **Seqlock regression** → covered by the same mock test paths; writer
  discipline statically obvious (only `ingest()`/`udp.c` write while the
  worker is alive).
- **Users on the vJoy exe** → releases keep working for the old app
  versions; v2.0.0 release notes state the migration (drop the exe, copy
  the DLL). Wire protocol is unchanged, so old phones pair fine.
- **Committed APK removal** → `git rm --cached` + `*.apk` gitignore; the
  blob stays in history (no rewrite — tags/releases must not be re-pointed);
  release assets are built by CI, not from the repo.
