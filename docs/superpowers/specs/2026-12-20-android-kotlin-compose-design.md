# Android Kotlin Compose Rewrite

Date: 2026-12-20
Status: Approved design

## Goal

Replace the Java/Views Android client with a full Kotlin + Jetpack Compose
implementation, preserving all behavior: GW1T UDP protocol, LAN discovery,
steering math, settings, and visuals.

## Scope

In scope:

- `MainActivity` becomes a Kotlin `ComponentActivity` hosting Compose UI.
- All screens/dialogs in Compose, including a Canvas steering wheel with
  drag handling equivalent to the current `SteeringView` + touch listener.
- Networking/state logic ported to Kotlin with identical semantics:
  sender thread (park 20 ms, 50 ms keepalive, flush x3), discovery thread
  (UDP 42425 beacon, MANUAL pin), reader thread (HELLO/PONG, RTT EMA).
- Identical SharedPreferences keys/defaults, so existing installs migrate.
- Identical link-status strings/colors, gain presets, speed-sensitive
  hardness and dt-correct spring-back math.
- Release APK built, installed on the phone, launch/UI verified on device.

Out of scope:

- Protocol or bridge changes (bridge exe untouched; GW1T bytes identical).
- New features, gestures, or visual redesign beyond parity recreation.
- Unit/UI test suites (verification is build + on-device checks).
- Changing applicationId, signing, minSdk 26, targetSdk 34, compileSdk 36.

## Architecture

### Files

New (under `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/`):

- `MainActivity.kt` — activity, state holder, network threads, ticker
  (`LaunchedEffect` loop while resumed driving spring-back/readouts/status),
  immersive mode, keep-screen-on, WifiLock lifecycle (guarded acquire/
  release, `isHeld()` check), haptics.
- `ui/SteeringWheel.kt` — `SteeringWheel` composable: Canvas port of
  `SteeringView` (ticks -50..50 step 10, major every 30, -50/0/+50 labels,
  glow+arc clamped at ±50, red beyond 40°, rotating rim/spokes, hub, top
  marker) plus `pointerInput` drag (pointer-id tracking, `atan2` delta x
  `touchGain()`, clamp ±90°, cancel releases). System-gesture exclusion for
  the wheel bounds on API 29+.
- `ui/PanelControls.kt` — palette (from current `colors.xml`), panel,
  hold-button (press/release pointer semantics with pressed styling),
  chip buttons, pedal buttons, IP text field (`BasicTextField` styled as
  the current chip), reusing existing vector drawables via
  `painterResource`.
- `ui/SettingsDialog.kt` — Compose `Dialog` replicating the in-code Java
  dialog: auto-hardness switch, sliders (full-lock 30-90 deg, wheel center
  Y 80-130%, wheel size 35-80%), RESET (clear prefs + restore defaults +
  flush) and CLOSE.

Deleted:

- `MainActivity.java`, `ui/SteeringView.java`
- `res/layout/activity_main.xml`, `res/layout/dialog_settings.xml`
  (dialog layout is already unused)
- `res/drawable/bg_*.xml` shape drawables (recreated as Compose shapes)
- Java-only `themes.xml` styles superseded by Compose theme (window
  background color retained for launch flash)

Kept: manifest (same activity FQN `me.rohandacoder.gyrowheel.MainActivity`,
permissions incl. WAKE_LOCK fix), vector `ic_*.xml` drawables,
`ic_launcher`, Gradle signing/release configuration.

### Build

- Root `build.gradle.kts`: add `org.jetbrains.kotlin.android` and
  `org.jetbrains.kotlin.plugin.compose`, both version 2.2.10 (the version
  AGP 9.0.1 is tested against; also already in the local Gradle cache),
  `apply false`.
- `app/build.gradle.kts`: apply both plugins; `buildFeatures.compose = true`;
  Kotlin `jvmTarget = "17"`; dependencies pinned via Compose BOM compatible
  with Kotlin 2.2.10: `androidx.activity:activity-compose`,
  `androidx.compose.material3:material3`,
  `androidx.compose.foundation:foundation`, `androidx.compose.ui:ui`,
  `androidx.compose.ui:ui-graphics`, `androidx.compose.ui:ui-tooling-preview`.
- Fallback if metadata/version errors appear at first build: raise Kotlin to
  the cached 2.3.20 and/or adjust the BOM pin; the first build is the
  verification gate before UI code lands.

### Data flow

- Volatile sender/UI shared fields keep today's semantics; Compose reads
  snapshots refreshed by the ticker loop (angle readouts ~100 ms, status
  ~250 ms, wheel spring-back per frame while resumed).
- Hold buttons and drags write the same volatile fields and `kick()` the
  sender exactly as today.
- Settings writes go straight to the same prefs keys with the same ranges
  and defaults (`ip`, `manualIp`, `streaming`, `autoHardness`,
  `wheelCenterY`, `wheelSize`, `maxDeg`, `gainIdx`).

### Error handling

- WifiLock acquire/release stay guarded (try/catch, `isHeld`): lock failure
  must never crash `onResume`/`onPause` (previous WAKE_LOCK crash class).
- Discovery/sender threads keep their catch-and-log behavior; a socket
  failure degrades link status tiers exactly as today.
- Missing/corrupt prefs fall back to today's defaults.

### Testing / verification

1. Baseline screenshot of the current installed UI (before changes).
2. Kotlin/Compose build config compiles (`:app:assembleRelease`).
3. Signed release APK via existing `build_apk.ps1`; `apksigner verify`.
4. Install via `android install` on the connected phone; cold launch;
   logcat shows no FATAL EXCEPTION; process alive and resumed.
5. `android layout` dump + screenshot compared against baseline layout
   (panels, buttons, wheel, readouts present; link status tier sane).
6. Interaction checks via adb taps/swipes: GAIN cycles text, STREAM
   toggles (flush path), settings dialog opens/sliders move, wheel drag
   changes the angle readout and springs back on release.
7. Optional end-to-end: launch existing bridge exe (consoled), confirm
   phone shows LIVE with RTT; bridge protocol unchanged by construction.

## Risks

- Kotlin/BOM version alignment with AGP 9.0.1 — pinned to AGP-tested
  Kotlin 2.2.10 with cached 2.3.20 fallback; gated by first build.
- Press/drag feel differences vs Views (event batching) — pointer input
  mirrors current math; verified by on-device drag test.
- APK size grows (Compose runtime) — acceptable, no constraint.
- Rollback: single commit on top of `4c972cf`; `git revert` restores the
  Java/Views app exactly.
