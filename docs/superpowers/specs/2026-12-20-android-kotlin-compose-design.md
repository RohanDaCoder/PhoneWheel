# Android Kotlin Compose Rewrite

Date: 2026-12-20
Status: Approved design

## Goal

Replace the Java/Views Android client with a full Kotlin + Jetpack Compose
implementation, preserving all behavior: versioned GW2 UDP protocol, LAN
discovery, steering math, settings, and visuals.

## Scope

In scope:

- `MainActivity` becomes a Kotlin `ComponentActivity` hosting Compose UI.
- All screens/dialogs in Compose, including a Canvas steering wheel with
  drag handling equivalent to the current `SteeringView` + touch listener.
- Networking/state logic ported to Kotlin with identical semantics:
  sender thread (park 20 ms, 50 ms keepalive, flush x3), discovery thread
  (UDP 42425 beacon, MANUAL pin), reader thread (HELLO/PONG, RTT EMA).
- Networking isolated in a `net/` layer with no UI/Android-view coupling,
  so protocol changes are contained to `net/` + the bridge mirror.
- Protocol v2 with version exchange (below): only matching client/server
  protocol versions can connect and play.
- Steering wheel composable is texture-ready: an optional painter can
  replace the vector drawing later without touching drag/logic code.
- Supplied textures integrated now (staged in `TEMP_ASSETS/`, copied to
  `res/drawable-nodpi/` at implementation): steering wheel rim, accelerator
  and brake pedal faces, handbrake switch on/off faces.
- Identical SharedPreferences keys/defaults, so existing installs migrate.
- Identical link-status strings/colors, gain presets, speed-sensitive
  hardness and dt-correct spring-back math.
- Release APK built, installed on the phone, launch/UI verified on device.

Out of scope:

- Bridge behavior changes beyond the v2 protocol versioning below
  (transport, beacon timing, vJoy output unchanged).
- New texture assets beyond the five supplied (the painter seam remains
  for future swaps).
- New features, gestures, or visual redesign beyond parity recreation.
- Unit/UI test suites (verification is build + on-device checks).
- Changing applicationId, signing, minSdk 26, targetSdk 34, compileSdk 36.

## Architecture

### Files

New (under `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/`):

- `MainActivity.kt` — activity, app-layer state holder, ticker
  (`LaunchedEffect` loop while resumed driving spring-back/readouts/status),
  immersive mode, keep-screen-on, WifiLock lifecycle (guarded acquire/
  release, `isHeld()` check), haptics. Owns `DriveControls` (volatile
  angle/throttle/brake/buttons/streaming) that the UI writes and the
  network layer reads via a supplier lambda; constructs the client.
- `net/Protocol.kt` — pure Kotlin, no Android UI types: ports, magic,
  `PROTOCOL_VERSION`, packet encode/decode (36-byte little-endian layout),
  beacon/HELLO format + parse. The single place protocol bytes are defined.
- `net/GyroWheelClient.kt` — transport threads (discovery, sender, reader)
  and link-state machine. No Compose/View/R references. Callbacks expose
  immutable snapshots (link tier, server protocol version, bridge mode,
  speed, RTT) for the UI to render. Lifecycle: `start()`, `setResumed()`,
  `setStreaming()`, `setTargetIp(ip, manual)`.
- `ui/SteeringWheel.kt` — `SteeringWheel` composable: Canvas port of
  `SteeringView` (ticks -50..50 step 10, major every 30, -50/0/+50 labels,
  glow+arc clamped at ±50, red beyond 40°, rotating rim/spokes, hub, top
  marker) plus `pointerInput` drag (pointer-id tracking, `atan2` delta x
  `touchGain()`, clamp ±90°, cancel releases). System-gesture exclusion for
  the wheel bounds on API 29+. Texture seam: optional `texture: Painter`
  parameter (default null = vector drawing); the screen passes the supplied
  `steering_wheel` texture by default. Textured mode draws the image
  circle-clipped and rotated by the wheel angle under the ticks/arc/labels
  (all still drawn), scaled so the texture rim matches the tick-ring
  radius; scale factor tuned against a device screenshot. Future texture
  swaps are asset-only changes.
- `ui/PanelControls.kt` — palette (from current `colors.xml`), panel,
  hold-button (press/release pointer semantics with pressed styling),
  chip buttons, IP text field (`BasicTextField` styled as the current
  chip), reusing existing vector drawables via `painterResource`.
  Textured controls: pedals render their supplied textures (center-crop
  into the pedal cell, BRAKE/THROTTLE labels retained, pressed emphasis);
  the handbrake shows the off face by default and the lit on face while
  held (momentary semantics unchanged).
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
`ic_launcher`, Gradle signing/release configuration. Supplied textures
land in `res/drawable-nodpi/` (`steering_wheel`, `accelerator`, `brake`,
`handbrake_on`, `handbrake_off`); `TEMP_ASSETS/` staging is removed after
the copy.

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

- Volatile `DriveControls` fields are written by the UI and read by
  `GyroWheelClient` through a supplier; the client publishes immutable
  link-state snapshots back to Compose. Threads and timing are unchanged.
- Hold buttons and drags write the same volatile fields and `kick()` the
  sender exactly as today.
- Settings writes go straight to the same prefs keys with the same ranges
  and defaults (`ip`, `manualIp`, `streaming`, `autoHardness`,
  `wheelCenterY`, `wheelSize`, `maxDeg`, `gainIdx`).

## Protocol versioning (v2)

Both sides carry `PROTOCOL_VERSION = 2` (phone in `net/Protocol.kt`,
bridge as a `main.c` constant) plus human app versions for display.
Only exact protocol-version matches may connect and play; mismatches
fail closed (no steering output, ever).

Wire format v2 (packet stays 36 bytes, little-endian):

- Magic `GW1T` -> `GW2T`; the former pad byte (offset 35) becomes
  `proto_ver` (must equal 2). All other fields unchanged
  (seq, ts_ms, steer/thr/brk, buttons, rtt, flags with bit0 = flush).
- Beacon: `GYROWHEEL_BRIDGE <port> VJOY <proto> <bridgeVersion>`
  (e.g. `GYROWHEEL_BRIDGE 42424 VJOY 2 1.0`); `DISCOVER` replies match.
- HELLO: `HELLO VJOY <speedKmh> <proto> <bridgeVersion>`; PONG unchanged.

Gates:

- Phone: server protocol is learned from beacon (missing version token
  means legacy v1) and confirmed by HELLO. A known mismatch shows an
  INCOMPATIBLE status (red, both versions named) and the sender
  transmits nothing. With manual IP and no version known yet, streaming
  is allowed until HELLO confirms; a v1 bridge simply never answers.
- Bridge: packets failing magic/version checks are dropped (one log line
  per new source/version, no vJoy output, no PONG). HELLO always
  advertises the bridge protocol version.
- Bridge mirror change is confined to `bridge-c/main.c`
  (constants, packet validation, beacon/HELLO format strings) and built
  with the existing `build_bridge.ps1`.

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
   changes the angle readout and springs back on release, handbrake face
   swaps on/off while held, pedal textures visible with labels readable.
7. End-to-end version checks: rebuilt v2 bridge + phone shows LIVE and
   steering works; current v1 bridge exe + v2 phone shows INCOMPATIBLE
   from the beacon and produces no vJoy output; (optional) v1 phone +
   v2 bridge drops packets with no play.

## Risks

- Kotlin/BOM version alignment with AGP 9.0.1 — pinned to AGP-tested
  Kotlin 2.2.10 with cached 2.3.20 fallback; gated by first build.
- Press/drag feel differences vs Views (event batching) — pointer input
  mirrors current math; verified by on-device drag test.
- APK size grows (Compose runtime) — acceptable, no constraint.
- Rollback: single commit on top of `4c972cf`; `git revert` restores the
  Java/Views app exactly.
