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

    @Volatile private var lastMeasureAvg: Double = 0.0
    @Volatile private var lastLayoutAvg: Double = 0.0
    @Volatile private var lastDrawAvg: Double = 0.0
    @Volatile private var lastRttMin: Double = 0.0
    @Volatile private var lastRttSamples: Int = 0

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
        lastMeasureAvg = mAvg; lastLayoutAvg = lAvg; lastDrawAvg = dAvg
        lastRttMin = rtt.minOrNull() ?: 0.0
        lastRttSamples = rtt.size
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
        )
    }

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
