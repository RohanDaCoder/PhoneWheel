# SCS SDK Plugin Implementation Plan

> **For agentic workers:** implement task-by-task; steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build `phonewheel-scs.dll` — an ETS2/ATS plugin that registers PhoneWheel as a native semantical input device and subscribes to telemetry channels directly, hosting the unchanged GW3T v3 UDP link inside the game process.

**Architecture:** see `docs/superpowers/specs/2026-12-23-scs-sdk-plugin-design.md`. New `plugin-c/` folder reuses `bridge-c/` C modules; plugin TUs are C++ (SDK headers are C++-only due to member-function ancestors); exports via `.def`.

**Tech stack:** MinGW-w64 UCRT64 g++ (gcc for the shared .c), SCS SDK 1.17 headers (vendored), Windows CI (MSYS2).

## Global Constraints

- Zero-warning builds (gcc `-Wall -Wextra`, g++ `-Wall -Wextra -Wno-unused-parameter`).
- Conventional Commits; direct-to-main; push immediately after each commit.
- No changes to wire protocol, ports, Android app, or flag meanings.
- Vendored SDK headers stay byte-identical to `scs_sdk_1_17.zip` (plus `LICENSE` + provenance note).

## File Map

- Create `plugin-c/scs-sdk/include/…` (vendored SDK 1.17 headers), `plugin-c/scs-sdk/LICENSE`, `plugin-c/scs-sdk/README.md` (origin, SHA-256).
- Create `plugin-c/plugin_main.cpp` — 4 exported entry points, refcounted runtime (WSA, threads), game-compat logging.
- Create `plugin-c/input_device.cpp` — semantical device (14 inputs) + pull-model event callback with 300 ms failsafe.
- Create `plugin-c/telemetry_sub.cpp` — channel/config subscriptions implementing the `tel_*` globals.
- Create `plugin-c/bridge_glue.cpp` — `BRIDGE_MODE="SCS"`, no-op `apply_locked`/`release_locked`, `logmsg` → scs log.
- Create `plugin-c/phonewheel-scs.def`, `plugin-c/Makefile`, `plugin-c/test_mock.cpp` (CI harness), `plugin-c/README.md`.
- Modify `bridge-c/platform.h`, `state.h`, `protocol.h`, `telemetry.h`, `udp.h`, `beacon.h` — `__cplusplus` guards.
- Modify `bridge-c/state.h`/`state.c` — `pw_stop` flag.
- Modify `bridge-c/protocol.h` — `BRIDGE_MODE` extern.
- Modify `bridge-c/udp.c`, `bridge-c/beacon.c` — `BRIDGE_MODE` in text, stop-flag checks, bounded poll timeout.
- Create `.github/workflows/plugin.yml` — build + export check + mock-init test.
- Modify `.github/workflows/release.yml` — plugin job + manifest entry + release asset.
- Modify `README.md`, `AGENTS.md` — architecture, setup, module map.
- Modify `android-app/app/build.gradle.kts` — versionCode 5, versionName 1.3.0.

## Tasks

- [ ] 1. Vendor SDK headers + provenance; shared-header `__cplusplus` guards; `BRIDGE_MODE` + `pw_stop` in shared modules (exe rebuilds warning-free).
- [ ] 2. `plugin-c` glue + main (entry points, refcounted runtime, threads, WSA).
- [ ] 3. `input_device.cpp` (semantical device, pull callback, failsafe).
- [ ] 4. `telemetry_sub.cpp` (channels, config event, tel_* globals, unit fixes).
- [ ] 5. Build system (Makefile + def), local MinGW build warning-free, export check.
- [ ] 6. `test_mock.cpp` + `plugin.yml` CI; push; CI green.
- [ ] 7. Docs (README, AGENTS, plugin README) + version bump 1.3.0.
- [ ] 8. Tag `v1.3.0`, verify release workflow publishes APK + exe + dll + manifest.
