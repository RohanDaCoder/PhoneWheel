# vJoy Removal & Single-DLL Implementation Plan

> **For agentic workers:** implement task-by-task; steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `phonewheel-scs.dll` becomes the only PC artifact: paste into `bin\win_x64\plugins\`, install the APK, play. vJoy/bridge exe removed from the repo; per-frame input pull made lock-free.

**Architecture:** see `docs/superpowers/specs/2026-12-23-vjoy-removal-single-dll-design.md`.

**Tech stack:** unchanged (MinGW-w64 gcc+g++, SCS SDK 1.17 vendored headers, MSYS2 CI).

## Global Constraints

- Zero-warning builds (`-Wall -Wextra`).
- Conventional Commits; direct-to-main; push immediately after each commit.
- No changes to wire protocol, ports, Android app behavior, or flag meanings.
- Vendored SDK headers stay untouched.

## Tasks

- [x] 1. **APK hygiene:** `git rm --cached PhoneWheel.apk`; `.gitignore` gains `*.apk` (drop dead `bridge-c/*.exe` lines later in task 3); `build_apk.ps1` stops copying to the repo root (reports the Gradle output path instead).
- [x] 2. **Move + prune shared modules:** `git mv bridge-c/{platform.h,util.h,state.*,protocol.*,udp.*,beacon.*} plugin-c/link/`; move `telemetry.h` → `plugin-c/link/telemetry.h` (drop `telemetry_tick`); new `plugin-c/link/log.h` with `logmsg`; `platform.h` loses setupapi/hidsdi/shellapi/winioctl/wchar; `protocol.c` loses `vjoy.h` + `apply_locked()` calls; `udp.c`/`beacon.c` include `log.h`.
- [x] 3. **Delete the exe path:** `git rm bridge-c/{main.c,vjoy.*,vjoy_install.*,vjoy.rc,vjoy-descriptor.h,VJoy-LICENSE.txt,console.*,timer.*,telemetry.c}`, `build_bridge.ps1`, `.github/workflows/bridge.yml`; update `Makefile` + `build_plugin.ps1` (sources/`-Iplugin-c/link`), `release.yml` (drop bridge job/asset/manifest key), `run.ps1` (APK + game, no exe), `.gitignore`.
- [x] 4. **Plugin glue cleanup:** `bridge_glue.cpp` drops `vjoy.h` + no-op `apply_locked`/`release_locked` (pure deletion — pull model has no push hooks); `plugin-c/README.md` + `test_mock.cpp` comment updates.
- [x] 5. **Async tightening:** `state.h/.c` seqlock (`in_write_begin/end`, `in_snapshot()`), delete `lock`/`state_init`; `protocol.c`/`udp.c` writer sections use write begin/end; `input_device.cpp` `begin_frame` uses `in_snapshot()`; `plugin_main.cpp` drops lock usage.
- [x] 6. **Docs:** `README.md` (single-backend story, install = DLL + APK), `AGENTS.md` (overview/setup/workflow/testing/gotchas), `NOTICE` (drop vJoy), stale vJoy comments in `android-app` (BitPulses.kt, MainActivity.kt, TelemetrySnapshot.kt, Protocol.kt).
- [x] 7. **Verify:** local cross-compile (llvm-mingw if available) or CI green on all pushes; mock test PASS; export check passes.
- [x] 8. **Release:** `versionCode 6`, `versionName "2.0.0"`, commit, tag `v2.0.0`, push tag; check the release workflow assets (APK + DLL + manifest).

## Verification per task

- Task 2–5: `make -f plugin-c/Makefile` compiles warning-free (CI runs `test_mock.exe`: 14 channels, device registration, GW3T→HELLO round trip, resync/change/failsafe frames, both init orders).
- Task 6: repo grep shows no live vJoy references outside historical docs.
- Task 8: `gh release view v2.0.0` lists APK + DLL + `phonewheel_update.json` with `assets.android`.
