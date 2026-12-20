# Android Kotlin Compose Rewrite Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rewrite the Android client in Kotlin + Jetpack Compose with an isolated `net/` layer, texture-ready wheel using the supplied textures, and a protocol-v2 version gate mirrored in the C bridge so only matching versions can play.

**Architecture:** `ComponentActivity` + Compose UI (panels/controls/settings/wheel Canvas). Networking lives in `net/Protocol.kt` (pure codec/constants) and `net/GyroWheelClient.kt` (threads + link state, no UI types); the UI writes a volatile `DriveControls` holder and reads client state snapshots. The bridge (`bridge-c/main.c`) mirrors protocol v2 constants/validation only.

**Tech Stack:** Kotlin 2.2.10, Compose BOM 2025.12.00, activity-compose 1.11.0, material3, AGP 9.0.1, Gradle 9.1.0, JDK 21 (jvmTarget 17), MinGW gcc (bridge).

## Global Constraints

- Spec: `docs/superpowers/specs/2026-12-20-android-kotlin-compose-design.md` (commits `3dd384a`, `561df73`, `37ea104`).
- `PROTOCOL_VERSION = 2` on both sides; packet stays 36 bytes, magic `GW2T`, offset-35 byte = proto version. Mismatches fail closed: phone shows INCOMPATIBLE and sends nothing; bridge drops packets with no vJoy output.
- Prefs keys/defaults unchanged: `ip`, `manualIp`, `streaming`, `autoHardness`, `wheelCenterY`, `wheelSize`, `maxDeg`, `gainIdx`.
- applicationId `me.rohandacoder.gyrowheel`, minSdk 26, targetSdk 34, compileSdk 36, signing unchanged (existing `keystore.properties`).
- Baseline screenshot: `%TEMP%\opencode\baseline-old.png` (current Java UI on emulator-5554, captured 2026-12-20).
- Test device: emulator-5554 for UI/interaction verification (LAN beacon/LIVE checks need the physical phone reconnected via Wi-Fi adb; note serial at test time from `adb devices`).
- No `!!` in Kotlin. No new features beyond spec (textures supplied now; no protocol features beyond v2 gate).

## File Map

- Modify: `android-app/build.gradle.kts`, `android-app/app/build.gradle.kts`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/Protocol.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/GyroWheelClient.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/SteeringWheel.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/PanelControls.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/SettingsDialog.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/MainActivity.kt`
- Create: `android-app/app/src/main/res/drawable-nodpi/{steering_wheel,accelerator,brake,handbrake_on,handbrake_off}.webp`
- Modify: `bridge-c/main.c` (protocol v2 mirror only)
- Delete: `MainActivity.java`, `ui/SteeringView.java`, `res/layout/activity_main.xml`, `res/layout/dialog_settings.xml`, `res/drawable/bg_*.xml`, then-themeless `res/values/themes.xml` styles replaced by Compose theme (keep file only if window background still referenced; otherwise delete)
- Delete after copy: `TEMP_ASSETS/`

**Shared interfaces (all tasks use these exact names):**

- `Protocol.PROTOCOL_VERSION: Int = 2`, `Protocol.PC_PORT = 42424`, `Protocol.BEACON_PORT = 42425`, `Protocol.PKT_LEN = 36`
- `Protocol.encodePacket(seq: Int, tsMs: Long, steer: Float, thr: Float, brk: Float, btn: Int, rttMs: Int, flush: Boolean): ByteArray`
- `Protocol.parseBeacon(msg: String): BeaconInfo?` — `BeaconInfo(port: Int, mode: String, proto: Int, version: String?)`; missing version token => proto = 1 (legacy)
- `Protocol.parseHello(msg: String): HelloInfo?` — `HelloInfo(mode: String, speedKmh: Int, proto: Int, version: String?)`; missing version => proto = 1
- `Protocol.parsePongTs(msg: String): Long?`
- `DriveControls` (in GyroWheelClient.kt): `@Volatile var angleDeg: Float`, `throttle: Float`, `brake: Float`, `btnMask: Int`; `fun kick()` internally via client ref callback set by client (`var kickAction: (() -> Unit)?`)
- `GyroWheelClient(controls: DriveControls, maxDegProvider: () -> Float, onAutoIp: (String) -> Unit, onLog: (String, Throwable?) -> Unit)`
  - `fun start()`, `fun setResumed(v: Boolean)`, `fun setStreaming(v: Boolean)`, `fun setManualTarget(ip: String)`
  - Readable state: `targetIp: String`, `manualIp: Boolean`, `streaming: Boolean`, `linkOk: Boolean`, `packetsSent: Long`, `bridgeMode: String`, `speedKmh: Int`, `rttEmaMs: Float`, `serverProto: Int?`, `serverVersion: String?`, `incompatible: Boolean`, `lastBridgeMsgMs: Long`
- `SteeringWheel(angle: Float, active: Boolean, centerYFrac: Float, sizeFrac: Float, texture: Painter?, modifier: Modifier, onDragDelta: (Float) -> Unit, onTouchStart: () -> Unit, onTouchEnd: () -> Unit)`
- Palette object `AppColors` in PanelControls.kt with the exact hex values from `colors.xml`.

---

### Task 1: Baseline + Kotlin/Compose build toolchain gate

**Files:**
- Modify: `android-app/build.gradle.kts`
- Modify: `android-app/app/build.gradle.kts`

**Interfaces:**
- Consumes: baseline screenshot `%TEMP%\opencode\baseline-old.png` (already captured; recapture only if missing: launch current app on emulator-5554, `android screen capture`).
- Produces: Gradle config that compiles the existing Java app with Kotlin/Compose plugins present (unused yet) — proves version alignment before UI code lands.

- [ ] **Step 1: Confirm baseline exists**

Run: `Test-Path "$env:TEMP\opencode\baseline-old.png"`
Expected: `True`. If `False`: `adb devices` (expect `emulator-5554`), `adb -s emulator-5554 shell am start -W -n me.rohandacoder.gyrowheel/.MainActivity`, wait 3 s, `android screen capture --device=emulator-5554 -o "$env:TEMP\opencode\baseline-old.png"`, then Read the PNG.

- [ ] **Step 2: Add Kotlin + Compose plugins to root build file**

Replace `android-app/build.gradle.kts` entirely with:

```kotlin
plugins {
    id("com.android.application") version "9.0.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
```

- [ ] **Step 3: Apply plugins + Compose deps in app module**

In `android-app/app/build.gradle.kts`:
- Replace `plugins { id("com.android.application") }` with:

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
```

- After the `android { ... }` block, add:

```kotlin
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
}
```

- Inside `android {}` after `compileOptions { ... }`, add: `buildFeatures { compose = true }`

- [ ] **Step 4: Build gate (Java app still present, no Kotlin sources yet)**

Run: `.\build_apk.ps1` from repo root.
Expected: `BUILD SUCCESSFUL`, root `ETS2GyroWheel.apk` rebuilt.
If it fails with Kotlin metadata/version errors: bump both Kotlin plugin versions to `2.3.20` in root file and BOM to `2026.12.00`, re-run. Record the working pair in the commit message body.

- [ ] **Step 5: Commit**

```bash
git add android-app/build.gradle.kts android-app/app/build.gradle.kts ETS2GyroWheel.apk
git commit -m "build(android): add Kotlin 2.2.10 + Compose toolchain (BOM 2025.12.00)"
```

---

### Task 2: Isolated net layer (Protocol v2 + GyroWheelClient)

**Files:**
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/Protocol.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/GyroWheelClient.kt`

**Interfaces:**
- Consumes: nothing (pure Kotlin + java.net/java.nio).
- Produces: `Protocol`, `DriveControls`, `GyroWheelClient` exactly as in Global Constraints Interfaces. Port of today's Java logic: discovery (multicast lock guarded, DISCOVER broadcast every 3 s timeout, beacon parse incl. legacy-proto detection), sender (parkNanos 20 ms, flush x3, keepalive 50 ms, incompatible gate suppresses sends), reader (HELLO/PONG parse, RTT EMA 0.8/0.2, speed/mode update). Button bit constants stay UI-side (MainActivity B_*), client only forwards `btnMask`.

- [ ] **Step 1: Write `Protocol.kt`**

```kotlin
package me.rohandacoder.gyrowheel.net

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class BeaconInfo(val port: Int, val mode: String, val proto: Int, val version: String?)
data class HelloInfo(val mode: String, val speedKmh: Int, val proto: Int, val version: String?)

object Protocol {
    const val PROTOCOL_VERSION = 2
    const val PC_PORT = 42424
    const val BEACON_PORT = 42425
    const val PKT_LEN = 36
    const val BRIDGE_VERSION_FALLBACK = "?"
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'W'.code.toByte(), '2'.code.toByte(), 'T'.code.toByte())

    fun encodePacket(seq: Int, tsMs: Long, steer: Float, thr: Float, brk: Float,
                     btn: Int, rttMs: Int, flush: Boolean): ByteArray {
        val buf = ByteBuffer.allocate(PKT_LEN).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(MAGIC)
        buf.putInt(seq)
        buf.putLong(tsMs)
        buf.putFloat(if (flush) 0f else steer)
        buf.putFloat(if (flush) 0f else thr)
        buf.putFloat(if (flush) 0f else brk)
        buf.putInt(if (flush) 0 else btn)
        buf.putShort(rttMs.coerceIn(0, 65535).toShort())
        buf.put(if (flush) 1 else 0)
        buf.put(PROTOCOL_VERSION.toByte())
        return buf.array()
    }

    fun parseBeacon(msg: String): BeaconInfo? {
        val t = msg.trim().split(Regex("\\s+"))
        if (t.size < 3 || t[0] != "GYROWHEEL_BRIDGE") return null
        val port = t[2].toIntOrNull() ?: PC_PORT
        val proto = t.getOrNull(3)?.toIntOrNull() ?: 1
        return BeaconInfo(port, t[1], proto, t.getOrNull(4))
    }

    fun parseHello(msg: String): HelloInfo? {
        val t = msg.trim().split(Regex("\\s+"))
        if (t.size < 3 || t[0] != "HELLO") return null
        val proto = t.getOrNull(3)?.toIntOrNull() ?: 1
        return HelloInfo(t[1], t[2].toIntOrNull() ?: 0, proto, t.getOrNull(4))
    }

    fun parsePongTs(msg: String): Long? =
        if (msg.trim().startsWith("PONG")) msg.trim().substring(4).trim().toLongOrNull() else null
}
```
Note: beacon token order is `GYROWHEEL_BRIDGE <mode> <port>...` — verify against bridge format `GYROWHEEL_BRIDGE %d VJOY...` (port first, see Task 3): tokens are `[0]=GYROWHEEL_BRIDGE [1]=port [2]=mode [3]=proto [4]=version`. Adjust parseBeacon indices to that order in the written file (port=t[1], mode=t[2]).

- [ ] **Step 2: Write `GyroWheelClient.kt`**

Port from current `MainActivity.java` (`startDiscovery` :342, `noteBridgeMsg` :379, `startReader` :395, `packSend` :410, `startSender` :422) with these adaptations only:
- state fields listed under Shared Interfaces; `serverProto`/`serverVersion` set from beacon and HELLO; `incompatible = serverProto != null && serverProto != Protocol.PROTOCOL_VERSION` recomputed on each update.
- sender: skip `packSend` entirely while `incompatible`; flush packets also suppressed while incompatible.
- `setStreaming(false)` sets `flushPending = 3` (client-internal); `setResumed(false)` also flushes x3.
- `setManualTarget(ip)` sets manualIp, clears addr (addrDirty), kicks.
- Threads are daemon `Thread`s exactly as today; all socket ops in try/catch routing to `onLog`.
- Discovery: on valid beacon, record `serverProto/serverVersion`; if `!manualIp`, adopt source IP (call `onAutoIp(src)`), else only update version fields. Multicast lock acquisition in try/catch (ignored).

Write the full file implementing the above with the exact constants/timings from the Java original (20 ms park, 50 ms keepalive, 500 ms reader timeout, 3 s discovery timeout + DISCOVER resend, RTT sample guard 0..5000 ms, EMA 0.8/0.2).

- [ ] **Step 3: Compile check**

Run: `.\build_apk.ps1`
Expected: `BUILD SUCCESSFUL` (unused Kotlin classes compile alongside Java app).

- [ ] **Step 4: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net
git commit -m "feat(net): isolated protocol-v2 client (codec, discovery, sender, version gate)"
```

---

### Task 3: Bridge protocol-v2 mirror (`bridge-c/main.c`)

**Files:**
- Modify: `bridge-c/main.c` (constants, `Bin` field, `ingest` validation, beacon + HELLO formats)

**Interfaces:**
- Consumes: Task 2 wire format (magic GW2T, proto byte offset 35 = 2, beacon/HELLO strings).
- Produces: v2 bridge binary at `bridge-c/gyrowheel-bridge-next.exe` for testing; production `gyrowheel-bridge-c.exe` stays v1 until Task 6 swap.

- [ ] **Step 1: Add version constants**

After the `enum { PORT = ... }` line (line 26 area), add:

```c
#define PROTO_VER 2
#define BRIDGE_VER "1.0"
```

- [ ] **Step 2: Rename pad byte to proto**

In `Bin` typedef replace `uint8_t flags, pad;` with `uint8_t flags, proto;`.

- [ ] **Step 3: Validate magic + version in `ingest`, log once per source**

Replace `if (n != PKT_LEN || memcmp(s, "GW1T", 4)) return a;` with:

```c
    if (n != PKT_LEN) return a;
    Bin b; memcpy(&b, s, sizeof b);
    if (memcmp(b.magic, "GW2T", 4) || b.proto != PROTO_VER) {
        static char rej_ip[46] = ""; static int rej_proto = -99;
        if (strcmp(rej_ip, in.ip) || rej_proto != b.proto) {
            snprintf(rej_ip, sizeof rej_ip, "%s", in.ip); rej_proto = b.proto;
            logmsg("[udp] rejected incompatible client (proto=%d from %s, need %d)", b.proto, in.ip, PROTO_VER);
        }
        return a;
    }
```
Remove the now-duplicate `Bin b; memcpy(&b, s, sizeof b);` line that followed the old check.

- [ ] **Step 4: Beacon + HELLO formats**

- Beacon: replace `"GYROWHEEL_BRIDGE %d VJOY"` snprintf with `"GYROWHEEL_BRIDGE %d VJOY %d %s"`, args `PORT, PROTO_VER, BRIDGE_VER`.
- HELLO: replace `"HELLO VJOY %ld\n"` with `"HELLO VJOY %ld %d %s\n"`, args `speed_kmh, PROTO_VER, BRIDGE_VER`.

- [ ] **Step 5: Build v2 test binary (production exe untouched)**

Run: `.\build_bridge.ps1 -Out bridge-c\gyrowheel-bridge-next.exe`
Expected: `BUILT: ...gyrowheel-bridge-next.exe`, zero gcc warnings (installer re-downloads + hash-verifies on first run).

- [ ] **Step 6: Commit**

```bash
git add bridge-c/main.c
git commit -m "feat(bridge): protocol v2 mirror - GW2T packets, versioned beacon/HELLO, fail-closed gate"
```

---

### Task 4: Compose components (palette/controls, wheel, settings dialog) + textures

**Files:**
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/PanelControls.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/SteeringWheel.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/SettingsDialog.kt`
- Create: `android-app/app/src/main/res/drawable-nodpi/steering_wheel.webp`, `accelerator.webp`, `brake.webp`, `handbrake_on.webp`, `handbrake_off.webp`

**Interfaces:**
- Consumes: `AppColors` palette values copied from `res/values/colors.xml`; existing `ic_*.xml` vector drawables via `painterResource`.
- Produces: `HoldButton(text, iconRes: Int?, style: BtnStyle, modifier, onPress: () -> Unit, onRelease: () -> Unit)`, `PedalButton(textureRes: Int, label: String, modifier, onPress, onRelease)`, `HandbrakeButton(modifier, onPress, onRelease)`, `ChipButton(text, modifier, onClick)`, `SteeringWheel(...)` (Shared Interfaces), `SettingsDialog(autoHardness: Boolean, maxDeg: Float, centerYFrac: Float, sizeFrac: Float, onAutoHardness: (Boolean) -> Unit, onMaxDeg: (Float) -> Unit, onCenterY: (Float) -> Unit, onSize: (Float) -> Unit, onReset: () -> Unit, onDismiss: () -> Unit)`.

- [ ] **Step 1: Copy textures into resources**

Run:
```powershell
New-Item -ItemType Directory -Force android-app\app\src\main\res\drawable-nodpi | Out-Null
Copy-Item TEMP_ASSETS\*.webp android-app\app\src\main\res\drawable-nodpi\
Get-ChildItem android-app\app\src\main\res\drawable-nodpi | Select-Object Name,Length
```
Expected: five .webp files (73.8 KB wheel, 130.4 KB accelerator, 150.9 KB brake, 64.7/83.2 KB handbrake on/off).

- [ ] **Step 2: Write `PanelControls.kt`**

Contents (exact palette + semantics):
- `object AppColors` with `Color(0xFF0B0E13)` bg, `0xFF151A21` panel, `0xFF232B36` panelStroke, `0xFF1B222C` btn, `0xFF26313F` btnPressed, `0xFF34D399` accent, `0xFF14532D` accentDark, `0xFFFBBF24` amber, `0xFFEF4444` red, `0xFF7F1D1D` redDark, `0xFFE6EDF3` textPrimary, `0xFF8B98A8` textSecondary.
- `enum class BtnStyle { Normal, Primary, Danger }`
- `HoldButton`: `Box` with `pointerInput { detectTapGestures(onPress = { pressed = true; onPress(); try { awaitRelease() } finally { pressed = false; onRelease() } }) }`, background by style (Normal: btn/btnPressed; Primary: accentDark/accent-ish pressed; Danger: redDark/red pressed), 1 dp border (panelStroke, accent when pressed for Normal), `RoundedCornerShape(10.dp)`, centered Row(icon?,`Text` bold). Semantics contentDescription via `Modifier.semantics { contentDescription = ... }` param.
- `PedalButton`: `Box(clip rounded 10dp)` + `Image(painterResource(textureRes), contentScale = Crop, fillMaxSize)` + bottom-centered label Text (white bold 12sp) + pressed overlay (`Color.White.copy(alpha = 0.15f)`).
- `HandbrakeButton`: `Box` + `Image(painterResource(if (pressed) R.drawable.handbrake_on else R.drawable.handbrake_off), ContentScale.Fit, fillMaxSize)`, same press plumbing as HoldButton, semantics "Parking brake, press to toggle in game".
- `ChipButton`: small rounded chip (btn bg, panelStroke border), Text 11sp bold textSecondary, clickable.

All press handlers also call `LocalHapticFeedback.current.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)` equivalent (`LocalHapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)` is wrong type — use `TextHandleMove`? No: use AndroidView-free approach `LocalView.current.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)` via `remember { view }` passed from activity; simpler: HoldButton takes `haptic: () -> Unit` param invoked on press. Activity supplies `{ findViewById... }` replacement: activity's root view `performHapticFeedback`. Define param `onPress` already includes haptic call from activity side.)

- [ ] **Step 3: Write `SteeringWheel.kt`**

- Canvas size from `Modifier` (caller sets fill/weight); `cx = size.width/2`, `cy = size.height * centerYFrac`, `r = size.width * sizeFrac` (px values as in Java).
- Always draw (in order): ticks (for d in -50..50 step 10; major = d%30==0; line from r+10 to r+(major?26:17), stroke 5/3, colors 0xFF4A586A/0xFF3A4656, cap Round), labels (nativeCanvas Paint 11sp-equivalent text size `11.dp.toPx()`, color 0xFF5B6B7F, centered at radius r+40, y+4), glow arc (rect inset r+11, start -90, sweep clamped±50, stroke active?18:13 px, alpha active?80:45, color red if |clamped|>40 else accent), arc stroke active?8:7.
- Wheel body: if `texture != null`: `clipPath(Circle(cx,cy,r+2)) { withTransform({ translate(cx,cy); rotate(angle) }) { drawImage(image = texture, topLeft = Offset(-side/2,-side/2), size = Size(side,side)) } }` where `side = 2*r / 0.86f` (texture rim fraction), image from `texture.intrinsicSize` via `drawImage(image, srcSize = ..., dstSize = Size(side,side), dstOffset...)` — use `drawImage(image = texture, dstSize = Size(side, side), topLeft = Offset(cx-side/2, cy-side/2))` inside transform. Else vector: rim circle stroke 14 round cap (white if active else 0xFFE6EDF3), inner circle r-12 stroke 2 color 0xFF2A3442, 3 spokes rotated 0/120/240 lines (0,0)->(0,-r) stroke 10 color 0xFF8B98A8.
- Hub: filled circle r=18px color 0xFF1B222C + ring stroke 3 in arc color; marker line (cx, cy-r-24)->(cx, cy-r-6) stroke 6 red.
- Drag: `pointerInput(Unit) { awaitPointerEventScope { var id: PointerId? = null; var lastDeg = 0f; while (true) { val e = awaitPointerEvent(); val change = e.changes.firstOrNull { it.id == id } ?: e.changes.firstOrNull { it.changedToDown() }; when { change == null -> Unit; change.changedToDown() -> { id = change.id; lastDeg = degrees(change.position); onTouchStart(); change.consume() }; change.changedToUpOrCanceled() -> { if (change.id == id) { id = null; onTouchEnd() }; change.consume() }; change.pressed -> { val cur = degrees(change.position); onDragDelta(wrap180(cur - lastDeg)); lastDeg = cur; change.consume() } } } }` with `degrees(p) = atan2(p.y-cy, p.x-cx)` in degrees using current size/centerYFrac captured per event from `size` (recompute inside loop from `this.size`). Also `Modifier.semantics { contentDescription = "Steering wheel, drag to steer in TOUCH mode" }` and gesture exclusion: `onGloballyPositioned { val b = it.boundsInWindow(); view.setSystemGestureExclusionRects(listOf(Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))) }` guarded SDK>=29, view from `LocalView.current`.
- `wrap180` helper local.

- [ ] **Step 4: Write `SettingsDialog.kt`**

`Dialog(onDismissRequest = onDismiss) { Surface(color = panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.85f)) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) { Text("SETTINGS", accent, 16sp, bold); Spacer(12.dp); SwitchRow("Speed-sensitive hardness", autoHardness, onAutoHardness); SliderRow("Full-lock angle", valueText = "${maxDeg.roundToInt()}°", value = maxDeg, range = 30f..90f, onChange = onMaxDeg); SliderRow("Wheel center Y", "${(centerYFrac*100).roundToInt()}%", centerYFrac*100, 80f..130f) { onCenterY(it/100f) }; SliderRow("Wheel size", "${(sizeFrac*100).roundToInt()}%", sizeFrac*100, 35f..80f) { onSize(it/100f) }; Spacer(weight); Row { TextButton RESET (red) onReset; TextButton CLOSE onDismiss } } } }`
SliderRow: title Text (textSecondary 13sp) showing current value, Material3 `Slider` with accent colors. SwitchRow: Material3 `Switch` + label textPrimary 14sp.

- [ ] **Step 5: Compile check**

Run: `.\build_apk.ps1`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui android-app/app/src/main/res/drawable-nodpi
git commit -m "feat(android): Compose controls, textured Canvas wheel, settings dialog"
```

---

### Task 5: MainActivity.kt screen assembly + delete Java/XML

**Files:**
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/MainActivity.kt`
- Delete: `MainActivity.java`, `ui/SteeringView.java`, `res/layout/activity_main.xml`, `res/layout/dialog_settings.xml`, `res/drawable/bg_*.xml`, `res/values/themes.xml` (after confirming no references)
- Modify: `AndroidManifest.xml` (verify only; activity FQN unchanged, theme may switch to a plain parent if themes deleted — prefer keeping themes.xml with AppTheme parent `android:style/Theme.Material.NoActionBar` for window background; delete only PanelTitle/TruckButton/RowButton styles if unused after grep)

**Interfaces:**
- Consumes: Tasks 2/4 APIs exactly.
- Produces: complete app behavior parity (see spec Testing list items 4-6).

- [ ] **Step 1: Write `MainActivity.kt`**

Structure (port Java faithfully):
- `class MainActivity : ComponentActivity()` with `DriveControls`, `GyroWheelClient (created in onCreate after prefs load; maxDegProvider = { maxDegState.floatValue }` — maintain settings as `mutableFloatStateOf`/`mutableIntStateOf`/`mutableStateOf` fields), button bit consts (B_IL..B_F5 same values), GAIN arrays (1.20/1.00/0.72 + labels), prefs helpers.
- `onCreate`: keep-screen-on flag; load prefs into controls/settings states; create client (onAutoIp writes prefs + updates ipText if unfocused; capture ipText state via field); `client.start()`; load WifiLock (create if wm != null, referenceCounted false); `setContent { GyroWheelApp() }`.
- `GyroWheelApp()` composable (private, in activity file): reads snapshot states; `val resumed by lifecycleState` via `DisposableEffect` + `LifecycleEventObserver` ON_RESUME/ON_PAUSE toggling `resumedState`; `LaunchedEffect(resumedState) { if (!resumedState) return@LaunchedEffect; var lastTick...; while (true) { dt spring on controls.angleDeg (pow(speedSpring(), dt/16.667f), snap <0.05 -> 0, kick via client.driveKick()); wheelAngleState = controls.angleDeg; every >100ms update readoutState; every >250ms update statusState + ip sync; delay(16) } }`.
- Layout (parity with activity_main.xml): root `Row(fillMaxSize, bg, padding 10dp)`:
  - Left `Column(weight 1.35f, panel bg, marginEnd 8dp)`: PanelTitle "TRUCK"; HandbrakeButton(fillMaxWidth, height 44dp, padding horizontal 6dp vertical 3dp, onPress { btnMask|=B_HB; haptic }, onRelease clear); HoldButton LIGHT (icon ic_light, height 40dp); SteeringWheel(Modifier.weight(1f), angle=wheelAngleState, active=touchActiveState, centerYFrac, sizeFrac, texture=painterResource(R.drawable.steering_wheel), onDragDelta={ d -> controls.angleDeg = clamp(controls.angleDeg + d * touchGain(), -90f, 90f); client.kick() }, onTouchStart={touchActive=true; haptic; kick}, onTouchEnd={touchActive=false; kick}).
  - Center `Column(weight 1.85f, panel)`: header Row(52dp): LinkChip(text/color from statusState), ChipButton "⚙" (open settings; semantics contentDescription "Open gyro settings and calibration"), ChipButton "F5" (HoldButton-style press B_F5), Spacer(weight1), steer readout Text (17sp monospace, end, color by |angle|>40 red else accent, text formatted `%+.1f°` Locale.US); Spacer(weight1); centerAngle (46sp monospace center, same format/color from readoutState); speed (17sp, "${speed} km/h"); hint (11sp secondary center, exact string "WHEEL · TILT · TOUCH — drag the wheel bottom-left in TOUCH mode"); Spacer(weight1); buttons Row(52dp): HoldButton CENTER (primary, "◎ CENTER", click semantics: press sets angle 0 + kick — use clickable Box press/release both fine, onPress does it), GAIN button (text "GAIN: ${GAIN_LBL[gainIdxState]}", onPress cycle (gainIdx+1)%3 + prefs), STREAM (selected styling when streamingState, onPress toggle + prefs + client.setStreaming); IP Row: Text "PC IP", BasicTextField(weight1, value ipTextState, singleLine, monospace accent 13sp, chip bg, keyboard Done -> saveIp(); onFocusChanged { focused = it; if (!it.isFocused) saveIp() } semantics importantForAutofill), autoStatus Text (accent monospace 10sp: "MANUAL" or "AUTO · searching…" / "AUTO · <ip>" tracked in autoTextState updated by ticker/onAutoIp).
  - Right `Column(weight 1.15f, panel)`: PedalButton-like CAM1/2/3 HoldButtons weight1 each (margins 9dp horiz, text 16sp bold); Row 46dp: DIP (ic_dip) + HORN (ic_horn) HoldButtons; Row weight1: indicators (ic_indicator_left / ic_hazard / ic_indicator_right, icon-only HoldButtons); pedals Row(68dp): PedalButton(brake texture, "BRAKE", weight1, danger semantics, onPress brake=1f onRelease 0f), PedalButton(accelerator, "THROTTLE", weight1). Pedal press also haptic + kick (in onPress/onRelease callbacks).
  - Settings dialog shown when `showSettingsState` true (SettingsDialog callbacks write states+prefs immediately; onReset = resetAll() port).
- Helpers ported: `speedFrac()`, `touchGain()`, `speedSpring()`, `clamp`, `wrap180` (in wheel file for drag; activity copies for spring), `saveIp()`, `resetAll()`, `buzz(ms)` (Vibrator guarded), `haptic()` (root view performHapticFeedback KEYBOARD_TAP — capture `contentView` via `window.decorView` in onCreate field), `immersive()` (same WindowInsetsController logic), lifecycle: `onResume` (client.setResumed(true), wifiLock acquire guarded, immersive), `onPause` (client.setResumed(false), wifiLock release guarded isHeld), `onWindowFocusChanged` (immersive when focused).
- Status text logic ported exactly: paused / INCOMPATIBLE (new top priority after paused: text `"⛔ INCOMPATIBLE v${serverProto}≠v2"` red) / LIVE / SENT·NO REPLY / NO LINK with same colors/thresholds (age<2000, linkOk).

- [ ] **Step 2: Delete replaced files**

```powershell
git rm android-app/app/src/main/java/me/rohandacoder/gyrowheel/MainActivity.java android-app/app/src/main/java/me/rohandacoder/gyrowheel/ui/SteeringView.java android-app/app/src/main/res/layout/activity_main.xml android-app/app/src/main/res/layout/dialog_settings.xml android-app/app/src/main/res/drawable/bg_app.xml android-app/app/src/main/res/drawable/bg_btn.xml android-app/app/src/main/res/drawable/bg_btn_primary.xml android-app/app/src/main/res/drawable/bg_btn_danger.xml android-app/app/src/main/res/drawable/bg_chip.xml android-app/app/src/main/res/drawable/bg_panel.xml
Remove-Item -Recurse -Force TEMP_ASSETS
```
(Grep first: no `bg_`/`SteeringView`/`activity_main` references remain in kotlin/manifest.)

- [ ] **Step 3: Build release APK**

Run: `.\build_apk.ps1`
Expected: `BUILD SUCCESSFUL`, `Verifies` (apksigner), root APK updated.

- [ ] **Step 4: Commit**

```bash
git add -A android-app/app/src/main ETS2GyroWheel.apk
git commit -m "feat(android): full Kotlin Compose rewrite with supplied textures"
```

---

### Task 6: On-device verification (emulator first, phone for LIVE)

**Files:** none (verification only; root APK/test binaries are gitignored except tracked `ETS2GyroWheel.apk`)

**Interfaces:**
- Consumes: Tasks 1-5 outputs; device serials from `adb devices` at run time (emulator-5554 default; phone serial when reconnected).
- Produces: evidence screenshots/layouts in `%TEMP%\opencode\`.

- [ ] **Step 1: Install + cold-launch smoke test (emulator)**

```powershell
adb devices -l
android install --apks="$PWD\ETS2GyroWheel.apk" --device=emulator-5554
adb -s emulator-5554 logcat -c
adb -s emulator-5554 shell am force-stop me.rohandacoder.gyrowheel
adb -s emulator-5554 shell am start -W -n me.rohandacoder.gyrowheel/.MainActivity
Start-Sleep 3
adb -s emulator-5554 shell pidof me.rohandacoder.gyrowheel
adb -s emulator-5554 logcat -d -v brief | Select-String "FATAL EXCEPTION"
```
Expected: install success; pid non-empty; resumed activity ours; **no** FATAL lines.

- [ ] **Step 2: Layout + screenshot vs baseline (emulator)**

```powershell
android layout --device=emulator-5554 --flat --no-idle --output="$env:TEMP\opencode\compose-layout.json"
android screen capture --device=emulator-5554 -o "$env:TEMP\opencode\compose-ui.png"
```
Read both PNGs (baseline-old.png vs compose-ui.png): three panels, textured wheel bottom-left, textured pedals + labels, handbrake face visible, readouts present. Layout JSON contains truck/center/right control texts (HANDBRAKE, CAM 1, GAIN:, STREAM, PC IP).

- [ ] **Step 3: Interaction taps (emulator)**

Use node centers from layout JSON (`android screen resolve` or JSON `center` fields) with `adb -s emulator-5554 shell input tap x y`:
- GAIN button: text cycles NORMAL -> HEAVY -> LOOSE -> NORMAL (re-dump layout or screenshot after tap).
- ⚙ chip: settings dialog appears (layout contains SETTINGS + sliders); tap CLOSE.
- Wheel: `input swipe` arc across wheelView center (start/end points around center at radius ~100px, 600 ms) -> steerReadout/centerAngle non-zero in screenshot/layout, then springs back toward 0 after release (wait 1 s, re-dump ≈ 0.0°).
- Handbrake hold: `input swipe x y x y 1200` in background while capturing screenshot mid-hold -> lit on-face visible (best effort; if capture timing misses, verify by code path + screenshot during hold attempt).

- [ ] **Step 4: Version-gate mismatch test (needs v1 bridge + emulator or phone)**

Start production v1 bridge consoled (`bridge-c\gyrowheel-bridge-c.exe --console` via Start-Process). On phone/emulator the v2 app must NOT stream steer data: with physical phone (beacon reachable) layout/screenshot shows INCOMPATIBLE; on emulator (no LAN beacon) this step is inconclusive for beacon gating — record NO LINK and rely on Step 5 for HELLO gating. Stop the v1 bridge (`Stop-Process` its pid).

- [ ] **Step 5: LIVE test with v2 bridge (physical phone required)**

Reconnect phone (`adb connect <ip>:<port>` as needed), install APK there, start v2 bridge: `Start-Process bridge-c\gyrowheel-bridge-next.exe --console`. Phone: link status LIVE with RTT; wheel drag changes readout; bridge console shows LINK + STEER %. If no physical phone available, mark LIVE step pending-user and do not swap production exe (Step 6 skipped).

- [ ] **Step 6: Swap production bridge + final state**

```powershell
Stop-Process -Id <v2-next pid> -ErrorAction SilentlyContinue
.\build_bridge.ps1   # default out = bridge-c\gyrowheel-bridge-c.exe (v2, embedded installer)
$p = Start-Process bridge-c\gyrowheel-bridge-c.exe --console -PassThru
```
Re-check phone LIVE. Leave the v2 bridge running consoled for the user.

- [ ] **Step 7: Final verification + status**

```powershell
adb -s <serial> shell dumpsys package me.rohandacoder.gyrowheel | Select-String "versionCode=|versionName="
git status --short
git log --oneline -6
```
Expected: versionCode 1 / 1.0; working tree clean (except deleted TEMP_ASSETS already committed in Task 5; `%TEMP%` evidence files untracked outside repo).

---

### Task 7: Docs touch-up

**Files:**
- Modify: `README.md` (Build bridge line + Layout bridge-c line mention protocol v2 + net layer note in android-app layout line)

- [ ] **Step 1: Update README**

- Bridge build paragraph: add "Protocol v2: phone and bridge must both be protocol 2 (GW2T); mismatches show INCOMPATIBLE on the phone and are dropped by the bridge."
- Layout android-app line: mention `kotlin/.../net (Protocol + client, UI-free)` and `ui (Compose controls/wheel)`.

- [ ] **Step 2: Commit**

```bash
git add README.md
git commit -m "docs: protocol v2 + Compose layout notes"
```

---

## Plan Self-Review

- Spec coverage: isolated net layer (Tasks 2, 5), texture seam + supplied textures (Tasks 4-5), protocol v2 gate both sides (Tasks 2, 3, 6), build toolchain (Task 1), parity/testing (Tasks 5-6), docs (Task 7). No spec section left without a task.
- Placeholder scan: no TBD/TODO; version fallback in Task 1 is an explicit branch with exact alternate pins, not a placeholder.
- Interface consistency: `Protocol`/`DriveControls`/`GyroWheelClient`/`SteeringWheel`/palette names defined once in Shared Interfaces and used verbatim in Tasks 2/4/5; packet layout (36 B, GW2T, proto offset 35) identical in Protocol.kt and bridge Task 3.
- Known deliberate simplifications: `parseBeacon` token order corrected in Task 2 Step 1 note (bridge format is port-first); wheel texture scale factor 0.86 tuned via screenshot in Task 6 Step 2.
