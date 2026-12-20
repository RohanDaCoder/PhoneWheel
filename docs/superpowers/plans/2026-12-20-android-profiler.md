# Android App Profiler Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an on-device profiler (PROF chip + dialog, Start/Stop sampling, live metrics) that exports a versioned JSON report (file, share, clipboard).

**Architecture:** Activity-scoped `ProfilerSession` collects frame metrics (`OnFrameMetricsAvailableListener`), client RTT/PONG samples, and CPU/memory snapshots only while recording; `ProfilerDialog` renders live snapshots and triggers export via `org.json` + FileProvider. Client changes are limited to bounded RTT-sample recording hooks.

**Tech Stack:** Kotlin 2.2.10, Jetpack Compose (BOM 2025.12.00), AGP 9.0.1 built-in Kotlin, `org.json`, `androidx.core.content.FileProvider`.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-12-20-android-profiler-design.md` (commit `981f91a`).
- Sampling only while a session is active; default state idle with zero added overhead.
- JSON schema exactly as in spec (`reportVersion`, `generatedAt`, `durationMs`, `device`, `link`, `rendering`, `cpuMemory`).
- No new dependencies (`org.json` and FileProvider ship with AndroidX already present).
- Existing behavior/protocol unchanged; RTT EMA logic in `GyroWheelClient` unchanged.
- Editing `MainActivity.kt` may corrupt Kotlin incremental state (observed twice): use `gradlew clean` before the verification build.
- Test device: first entry from `adb devices -l` at verification time (emulator; last seen `127.0.0.1:21503`). Avoid `android layout` on the emulator (kills it); use uiautomator dumps + taps.

## File Map

- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/GyroWheelClient.kt` (RTT sample hooks)
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/profiler/ProfilerSession.kt`
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/ProfilerDialog.kt`
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/MainActivity.kt` (PROF chip, dialog host, session ownership)
- Modify: `android-app/app/src/main/AndroidManifest.xml` (FileProvider)
- Create: `android-app/app/src/main/res/xml/file_paths.xml`

**Shared interfaces (exact names for all tasks):**

- `GyroWheelClient.recordRtt: Boolean`, `GyroWheelClient.pongCount: Long`, `GyroWheelClient.snapshotRttSamples(): List<Float>`, `GyroWheelClient.clearRttSamples()`
- `ProfilerSession(context: Context, client: GyroWheelClient)` with `var isRecording: Boolean`, `fun start(window: Window)`, `fun stop(window: Window)`, `fun snapshot(): ProfSnapshot`, `fun buildJson(): JSONObject`, `fun exportJsonFile(dir: File): File`
- `data class ProfSnapshot(val recording: Boolean, val durationMs: Long, val frames: Int, val fps: Double, val p50: Double, val p95: Double, val p99: Double, val jank16: Int, val jank33: Int, val packets: Long, val pongs: Long, val rttAvg: Double, val rttMax: Double, val rttJitter: Double, val cpuPct: Double, val heapKb: Long, val pssKb: Long)`
- `ProfilerDialog(session: ProfilerSession, onStart: () -> Unit, onStop: () -> Unit, onDismiss: () -> Unit)`

---

### Task 1: Client RTT sampling hooks

**Files:**
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/GyroWheelClient.kt`

**Interfaces:**
- Consumes: existing PONG handling in `noteBridgeMsg`.
- Produces: `recordRtt`, `pongCount`, `snapshotRttSamples()`, `clearRttSamples()` (Shared Interfaces).

- [ ] **Step 1: Add sampling fields**

After the `rttEmaMs` declaration add:

```kotlin
    @Volatile var recordRtt: Boolean = false
    @Volatile var pongCount: Long = 0
    private val rttLock = Any()
    private val rttRing = ArrayDeque<Float>(600)

    fun snapshotRttSamples(): List<Float> = synchronized(rttLock) { rttRing.toList() }

    fun clearRttSamples() {
        synchronized(rttLock) { rttRing.clear() }
    }
```

- [ ] **Step 2: Record samples in the PONG branch**

In `noteBridgeMsg`, PONG branch currently:

```kotlin
        } else if (line.startsWith("PONG")) {
            lastBridgeMsgMs = SystemClock.elapsedRealtime()
            val ts = Protocol.parsePongTs(line) ?: return
            val sample = (SystemClock.elapsedRealtime() - ts).toFloat()
            if (sample >= 0 && sample < 5000f) {
                rttEmaMs = if (rttEmaMs == 0f) sample else rttEmaMs * 0.8f + sample * 0.2f
            }
        }
```

Replace with:

```kotlin
        } else if (line.startsWith("PONG")) {
            lastBridgeMsgMs = SystemClock.elapsedRealtime()
            pongCount++
            val ts = Protocol.parsePongTs(line) ?: return
            val sample = (SystemClock.elapsedRealtime() - ts).toFloat()
            if (sample >= 0 && sample < 5000f) {
                rttEmaMs = if (rttEmaMs == 0f) sample else rttEmaMs * 0.8f + sample * 0.2f
                if (recordRtt) {
                    synchronized(rttLock) {
                        if (rttRing.size >= 600) rttRing.removeFirst()
                        rttRing.addLast(sample)
                    }
                }
            }
        }
```

- [ ] **Step 3: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/net/GyroWheelClient.kt
git commit -m "feat(net): record RTT samples + PONG count for profiler (opt-in)"
```

---

### Task 2: ProfilerSession (collection + JSON)

**Files:**
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/profiler/ProfilerSession.kt`

**Interfaces:**
- Consumes: Task 1 client hooks; `android.view.Window`, `FrameMetrics`.
- Produces: `ProfilerSession`, `ProfSnapshot` (Shared Interfaces).

- [ ] **Step 1: Write `ProfilerSession.kt`**

```kotlin
package me.rohandacoder.gyrowheel.profiler

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import me.rohandacoder.gyrowheel.net.GyroWheelClient
import me.rohandacoder.gyrowheel.net.Protocol
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil

data class ProfSnapshot(
    val recording: Boolean,
    val durationMs: Long,
    val frames: Int,
    val fps: Double,
    val p50: Double,
    val p95: Double,
    val p99: Double,
    val jank16: Int,
    val jank33: Int,
    val packets: Long,
    val pongs: Long,
    val rttAvg: Double,
    val rttMax: Double,
    val rttJitter: Double,
    val cpuPct: Double,
    val heapKb: Long,
    val pssKb: Long,
)

/** Explicit Start/Stop sampling session. All accumulation happens only while recording. */
class ProfilerSession(
    context: Context,
    private val client: GyroWheelClient,
) {
    private val appCtx: Context = context.applicationContext

    @Volatile var isRecording: Boolean = false
        private set

    private val lock = Any()
    private val totals = ArrayList<Float>(4096)   // ms
    private val measures = ArrayList<Float>(4096)
    private val layouts = ArrayList<Float>(4096)
    private val draws = ArrayList<Float>(4096)

    private var startElapsedMs: Long = 0
    private var startCpuMs: Long = 0
    private var startPackets: Long = 0
    private var startPongs: Long = 0
    private var heapStartKb: Long = 0
    private var pssStartKb: Long = 0
    private var lastDurationMs: Long = 0
    private var windowRef: Window? = null

    private val frameListener = Window.OnFrameMetricsAvailableListener { _, fm, _ ->
        val total = fm.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000f
        val measure = fm.getMetric(FrameMetrics.MEASURE_DURATION) / 1_000_000f
        val layout = fm.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000_000f
        val draw = fm.getMetric(FrameMetrics.DRAW_DURATION) / 1_000_000f
        synchronized(lock) {
            if (totals.size < 300_000) {
                totals.add(total); measures.add(measure); layouts.add(layout); draws.add(draw)
            }
        }
    }

    private fun heapUsedKb(): Long {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / 1024
    }

    private fun pssKb(): Long = try { Debug.getPss().toLong() } catch (e: Exception) { -1L }

    fun start(window: Window) {
        stopInternal()
        synchronized(lock) { totals.clear(); measures.clear(); layouts.clear(); draws.clear() }
        client.clearRttSamples()
        client.recordRtt = true
        startPackets = client.packetsSent
        startPongs = client.pongCount
        startCpuMs = Process.getElapsedCpuTime()
        startElapsedMs = SystemClock.elapsedRealtime()
        heapStartKb = heapUsedKb()
        pssStartKb = pssKb()
        windowRef = window
        window.addOnFrameMetricsAvailableListener(frameListener, Handler(Looper.getMainLooper()))
        isRecording = true
    }

    private fun stopInternal() {
        val w = windowRef
        if (w != null) {
            try { w.removeOnFrameMetricsAvailableListener(frameListener) } catch (ignored: Exception) { }
        }
        windowRef = null
        client.recordRtt = false
        if (isRecording) {
            lastDurationMs = SystemClock.elapsedRealtime() - startElapsedMs
            isRecording = false
        }
    }

    fun stop(window: Window) {
        stopInternal()
    }

    private fun percentile(sorted: List<Float>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = (ceil(p / 100.0 * sorted.size).toInt() - 1).coerceIn(0, sorted.size - 1)
        return sorted[idx].toDouble()
    }

    private fun avgOf(list: List<Float>): Double =
        if (list.isEmpty()) 0.0 else list.sumOf { it.toDouble() } / list.size

    fun snapshot(): ProfSnapshot {
        val sorted: List<Float>
        val mAvg: Double; val lAvg: Double; val dAvg: Double
        synchronized(lock) {
            sorted = totals.sorted()
            mAvg = avgOf(measures); lAvg = avgOf(layouts); dAvg = avgOf(draws)
        }
        val durMs = if (isRecording) SystemClock.elapsedRealtime() - startElapsedMs else lastDurationMs
        val rtt = client.snapshotRttSamples().map { it.toDouble() }
        val rttAvg = if (rtt.isEmpty()) 0.0 else rtt.average()
        var jitter = 0.0
        if (rtt.size > 1) {
            var s = 0.0
            for (i in 1 until rtt.size) s += abs(rtt[i] - rtt[i - 1])
            jitter = s / (rtt.size - 1)
        }
        val cpuDelta = (Process.getElapsedCpuTime() - startCpuMs).coerceAtLeast(0)
        val cpuPct = if (durMs > 0) cpuDelta * 100.0 / durMs else 0.0
        return ProfSnapshot(
            recording = isRecording,
            durationMs = durMs,
            frames = sorted.size,
            fps = if (durMs > 0) sorted.size * 1000.0 / durMs else 0.0,
            p50 = percentile(sorted, 50.0),
            p95 = percentile(sorted, 95.0),
            p99 = percentile(sorted, 99.0),
            jank16 = sorted.count { it > 16.7f },
            jank33 = sorted.count { it > 33f },
            packets = client.packetsSent - startPackets,
            pongs = client.pongCount - startPongs,
            rttAvg = rttAvg,
            rttMax = rtt.maxOrNull() ?: 0.0,
            rttJitter = jitter,
            cpuPct = cpuPct,
            heapKb = heapUsedKb(),
            pssKb = pssKb(),
        ).also { snap ->
            // stash component averages for JSON (not part of live snapshot UI)
            lastMeasureAvg = mAvg; lastLayoutAvg = lAvg; lastDrawAvg = dAvg
            lastRttMin = rtt.minOrNull() ?: 0.0
            lastRttSamples = rtt.size
        }
    }

    @Volatile private var lastMeasureAvg: Double = 0.0
    @Volatile private var lastLayoutAvg: Double = 0.0
    @Volatile private var lastDrawAvg: Double = 0.0
    @Volatile private var lastRttMin: Double = 0.0
    @Volatile private var lastRttSamples: Int = 0

    fun buildJson(): JSONObject {
        val snap = snapshot()
        val pm = appCtx.packageManager
        val pi = try { pm.getPackageInfo(appCtx.packageName, 0) } catch (e: Exception) { null }
        @Suppress("DEPRECATION")
        val versionCode = pi?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } ?: 0L
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        var availKb = -1L
        try {
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            availKb = mi.availMem / 1024
        } catch (ignored: Exception) { }
        val device = JSONObject()
            .put("model", Build.MODEL ?: "")
            .put("manufacturer", Build.MANUFACTURER ?: "")
            .put("androidRelease", Build.VERSION.RELEASE ?: "")
            .put("sdkInt", Build.VERSION.SDK_INT)
            .put("appVersionName", pi?.versionName ?: "")
            .put("appVersionCode", versionCode)
            .put("protocolVersion", Protocol.PROTOCOL_VERSION)
        val link = JSONObject()
            .put("bridgeMode", client.bridgeMode)
            .put("serverProto", client.serverProto ?: JSONObject.NULL)
            .put("serverVersion", client.serverVersion ?: JSONObject.NULL)
            .put("packetsSent", snap.packets)
            .put("pongsReceived", snap.pongs)
            .put("rttMs", JSONObject()
                .put("min", lastRttMin)
                .put("avg", snap.rttAvg)
                .put("max", snap.rttMax)
                .put("jitter", snap.rttJitter)
                .put("samples", lastRttSamples))
        val rendering = JSONObject()
            .put("frames", snap.frames)
            .put("fps", snap.fps)
            .put("frameMs", JSONObject()
                .put("p50", snap.p50).put("p95", snap.p95).put("p99", snap.p99))
            .put("avgMs", JSONObject()
                .put("measure", lastMeasureAvg)
                .put("layout", lastLayoutAvg)
                .put("draw", lastDrawAvg))
            .put("jank16", snap.jank16)
            .put("jank33", snap.jank33)
        val cpuMemory = JSONObject()
            .put("cpuPercent", snap.cpuPct)
            .put("heapUsedKbStart", heapStartKb)
            .put("heapUsedKbEnd", snap.heapKb)
            .put("pssKbStart", pssStartKb)
            .put("pssKbEnd", snap.pssKb)
            .put("availRamKb", availKb)
        return JSONObject()
            .put("reportVersion", 1)
            .put("generatedAt", Instant.now().toString())
            .put("durationMs", snap.durationMs)
            .put("device", device)
            .put("link", link)
            .put("rendering", rendering)
            .put("cpuMemory", cpuMemory)
    }

    fun exportJsonFile(dir: File): File {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        val name = "profiler-" + fmt.format(java.util.Date()) + ".json"
        val f = File(dir, name)
        f.writeText(buildJson().toString(2))
        return f
    }
}
```

- [ ] **Step 2: Compile check (incremental may fail on MainActivity later; this file alone must compile)**

Run: `Push-Location android-app; .\gradlew.bat --no-daemon :app:compileReleaseKotlin`
Expected: success (unused class warnings only, if any). If the SettingsDialog incremental corruption appears, run `clean` first.

- [ ] **Step 3: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/profiler
git commit -m "feat(profiler): session collection + JSON report builder"
```

---

### Task 3: Profiler dialog UI

**Files:**
- Create: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/ProfilerDialog.kt`

**Interfaces:**
- Consumes: `ProfilerSession` (Task 2), `AppColors` (PanelControls.kt).
- Produces: `ProfilerDialog(session, onStart, onStop, onDismiss)` (Shared Interfaces).

- [ ] **Step 1: Write `ProfilerDialog.kt`**

```kotlin
package me.rohandacoder.gyrowheel.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import me.rohandacoder.gyrowheel.profiler.ProfSnapshot
import me.rohandacoder.gyrowheel.profiler.ProfilerSession
import java.io.File
import java.util.Locale

private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = AppColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = AppColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

private fun fmt(v: Double): String = String.format(Locale.US, "%.1f", v)

@Composable
fun ProfilerDialog(
    session: ProfilerSession,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var snap by remember { mutableStateOf(session.snapshot()) }
    var status by remember { mutableStateOf("") }
    var lastFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(session.isRecording) {
        while (session.isRecording) {
            snap = session.snapshot()
            delay(500)
        }
        snap = session.snapshot()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = AppColors.Panel,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.85f),
        ) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Text("PROFILER", color = AppColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (snap.recording) "Recording… ${(snap.durationMs / 1000)}s" else "Idle",
                    color = AppColors.TextSecondary, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                MetricRow("Frames", "${snap.frames} (${fmt(snap.fps)} fps)")
                MetricRow("Frame p50 / p95 / p99 ms", "${fmt(snap.p50)} / ${fmt(snap.p95)} / ${fmt(snap.p99)}")
                MetricRow("Jank >16.7ms / >33ms", "${snap.jank16} / ${snap.jank33}")
                MetricRow("Packets sent", "${snap.packets}")
                MetricRow("PONGs received", "${snap.pongs}")
                MetricRow("RTT avg / max / jitter ms", "${fmt(snap.rttAvg)} / ${fmt(snap.rttMax)} / ${fmt(snap.rttJitter)}")
                MetricRow("CPU %", fmt(snap.cpuPct))
                MetricRow("Heap / PSS KB", "${snap.heapKb} / ${snap.pssKb}")
                if (status.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(status, color = AppColors.Accent, fontSize = 12.sp)
                }
                Spacer(Modifier.height(14.dp))
                Row {
                    TextButton(
                        onClick = { if (snap.recording) onStop() else onStart(); snap = session.snapshot() },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (snap.recording) "STOP" else "START", color = AppColors.Accent) }
                    TextButton(
                        onClick = {
                            try {
                                val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
                                val f = session.exportJsonFile(dir)
                                lastFile = f
                                status = "Saved: ${f.name}"
                            } catch (e: Exception) {
                                status = "Export failed: ${e.message}"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Export file", color = AppColors.TextPrimary) }
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("CLOSE", color = AppColors.TextPrimary)
                    }
                }
                Row {
                    TextButton(
                        onClick = {
                            val f = lastFile
                            if (f != null) {
                                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(intent, "Share profiler report"))
                            } else {
                                status = "Export a file first"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Share", color = AppColors.TextPrimary) }
                    TextButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("profiler-report", session.buildJson().toString(2)))
                            status = "JSON copied to clipboard"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy JSON", color = AppColors.TextPrimary) }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/ui/ProfilerDialog.kt
git commit -m "feat(profiler): dialog UI (live metrics, export/share/copy)"
```

---

### Task 4: Wire into MainActivity + FileProvider manifest

**Files:**
- Modify: `android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/MainActivity.kt`
- Modify: `android-app/app/src/main/AndroidManifest.xml`
- Create: `android-app/app/src/main/res/xml/file_paths.xml`

**Interfaces:**
- Consumes: Tasks 1-3.
- Produces: PROF chip + dialog hosting; session start/stop bound to activity window.

- [ ] **Step 1: Add FileProvider (manifest + paths)**

In `AndroidManifest.xml` inside `<application>`, after the activity element:

```xml
        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>
```

Create `res/xml/file_paths.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<paths>
    <external-files-path name="reports" path="." />
</paths>
```

- [ ] **Step 2: Add session field + init**

In `MainActivity`: import `me.rohandacoder.gyrowheel.profiler.ProfilerSession`; add fields:

```kotlin
    private lateinit var profilerSession: ProfilerSession
    private var showProfilerState by mutableStateOf(false)
```

In `onCreate` after `client.start()`:

```kotlin
        profilerSession = ProfilerSession(applicationContext, client)
```

- [ ] **Step 3: Add PROF chip + dialog host**

In the header Row, after the F5 `ChipButton`:

```kotlin
                    Spacer(Modifier.padding(end = 4.dp))
                    ChipButton(
                        "PROF", contentDesc = "Open profiler",
                        onPress = { haptic(); showProfilerState = true }, onRelease = {},
                    )
```

After the SettingsDialog host block:

```kotlin
        if (showProfilerState) {
            ProfilerDialog(
                session = profilerSession,
                onStart = { profilerSession.start(window) },
                onStop = { profilerSession.stop(window) },
                onDismiss = { showProfilerState = false },
            )
        }
```

- [ ] **Step 4: Clean build release APK**

Run:
```powershell
Push-Location android-app; .\gradlew.bat --no-daemon clean; Pop-Location
.\build_apk.ps1
```
Expected: `BUILD SUCCESSFUL`, apksigner `Verifies` (clean first due to the observed incremental-compile corruption after MainActivity edits).

- [ ] **Step 5: Commit**

```bash
git add android-app/app/src/main/kotlin/me/rohandacoder/gyrowheel/MainActivity.kt android-app/app/src/main/AndroidManifest.xml android-app/app/src/main/res/xml/file_paths.xml ETS2GyroWheel.apk
git commit -m "feat(android): wire profiler (PROF chip, dialog, FileProvider export)"
```

---

### Task 5: On-device verification (emulator)

**Files:** none (verification only; exported JSON pulled to `%TEMP%`).

**Interfaces:**
- Consumes: Tasks 1-4 outputs; first serial from `adb devices -l`.
- Produces: evidence JSON parsed valid + screenshots/dumps in `%TEMP%\opencode\`.

- [ ] **Step 1: Install + launch smoke test**

```powershell
$serial = (adb devices | Select-String "device$" | ForEach-Object { ($_ -split '\s+')[0] } | Select-Object -First 1)
android install --apks="$PWD\ETS2GyroWheel.apk" --device=$serial
adb -s $serial logcat -c
adb -s $serial shell am force-stop me.rohandacoder.gyrowheel
adb -s $serial shell am start -W -n me.rohandacoder.gyrowheel/.MainActivity
Start-Sleep 3
adb -s $serial shell pidof me.rohandacoder.gyrowheel
adb -s $serial logcat -d -v brief | Select-String "FATAL EXCEPTION"
```
Expected: pid non-empty; no FATAL lines. (Avoid `android layout` on emulators — it kills them; uiautomator only.)

- [ ] **Step 2: Drive a profiling session**

Via uiautomator dumps (node bounds by text/content-desc, as in prior verification):
1. Dump; tap `PROF` chip center.
2. Dump; assert dialog text `PROFILER` present; tap `START`.
3. Interact ~10 s: wheel swipe (`input swipe` across wheel node), tap GAIN twice.
4. Tap `STOP`; tap `Export file`; wait 1 s.
Expected: dialog shows `Saved: profiler-<timestamp>.json`; live rows nonzero frames while recording.

- [ ] **Step 3: Validate exported JSON**

```powershell
adb -s $serial shell ls /sdcard/Android/data/me.rohandacoder.gyrowheel/files/
$latest = adb -s $serial shell ls -t /sdcard/Android/data/me.rohandacoder.gyrowheel/files/profiler-*.json | Select-Object -First 1
adb -s $serial pull $latest.Trim() "$env:TEMP\opencode\profiler-report.json"
$j = Get-Content -Raw "$env:TEMP\opencode\profiler-report.json" | ConvertFrom-Json
$j.reportVersion; $j.rendering.frames; $j.rendering.fps; $j.durationMs; $j.device.model
```
Expected: `1`, frames > 0, fps > 0, durationMs > 0, model non-empty. Link section values may be zero on emulator (no bridge) — acceptable; rendering/cpuMemory must be sane.

- [ ] **Step 4: Final status**

```powershell
git status --short
git log --oneline -5
```
Expected: clean tree; profiler commits on top.

---

## Plan Self-Review

- Spec coverage: session lifecycle (Task 2 start/stop), frame metrics (Task 2 listener), RTT sampling (Task 1), CPU/memory (Task 2), JSON schema (Task 2 buildJson), export file/share/copy (Task 3), manifest provider (Task 4), verification incl. JSON parse (Task 5). No spec item without a task.
- Placeholder scan: none; version fallback not needed (no new deps).
- Type consistency: `ProfilerSession.start(window)`/`stop(window)`, `snapshot()`/`buildJson()`/`exportJsonFile(dir)`, `ProfSnapshot` fields, and client hooks (`recordRtt`, `pongCount`, `snapshotRttSamples`, `clearRttSamples`) are defined once in Shared Interfaces/Task 1 and used verbatim in Tasks 2-4.
- Note: `snapshot()` also refreshes the `last*Avg` JSON fields (documented in code); `buildJson()` calls `snapshot()` first so averages are current.
