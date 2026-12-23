package me.rohandacoder.phonewheel

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import me.rohandacoder.phonewheel.net.DriveControls
import me.rohandacoder.phonewheel.net.PhoneWheelClient
import me.rohandacoder.phonewheel.net.Protocol
import me.rohandacoder.phonewheel.net.TelemetrySnapshot
import me.rohandacoder.phonewheel.hud.HudConfig
import me.rohandacoder.phonewheel.hud.HudData
import me.rohandacoder.phonewheel.hud.HudStore
import me.rohandacoder.phonewheel.hud.defaultHudConfig
import me.rohandacoder.phonewheel.profiler.ControlContext
import me.rohandacoder.phonewheel.profiler.ProfilerSession
import me.rohandacoder.phonewheel.update.UpdateController
import me.rohandacoder.phonewheel.ui.AppColors
import me.rohandacoder.phonewheel.ui.CenterPanel
import me.rohandacoder.phonewheel.ui.HudEditorDialog
import me.rohandacoder.phonewheel.ui.HudOverlay
import me.rohandacoder.phonewheel.ui.ProfilerDialog
import me.rohandacoder.phonewheel.ui.RightPanel
import me.rohandacoder.phonewheel.ui.SettingsDialog
import me.rohandacoder.phonewheel.ui.TruckPanel
import java.util.Locale
import kotlin.math.abs

/**
 * PhoneWheel — touch-only, WiFi-LAN UDP, binary "GW3T" -> SCS game plugin.
 * Activity shell + hoisted UI state and wiring; transport is isolated in net/
 * (PhoneWheelClient), panels in ui/, steering math in Steering, button pulses
 * in BitPulses, the update flow in update/UpdateController.
 */
class MainActivity : ComponentActivity() {
    companion object {
        private const val PREFS = "phonewheel"
    }

    private val controls = DriveControls()
    private lateinit var client: PhoneWheelClient
    private lateinit var updateController: UpdateController
    private lateinit var profilerSession: ProfilerSession
    private lateinit var hudStore: HudStore
    private val pulses = BitPulses(controls)

    private var wifiLock: WifiManager.WifiLock? = null
    private var rootView: View? = null

    // UI snapshot state (written by ticker/lifecycle, read by Compose)
    private var resumedState by mutableStateOf(false)
    private var angleState by mutableFloatStateOf(0f)
    private var touchActiveState by mutableStateOf(false)
    private var streamingState by mutableStateOf(true)
    private var ilHeldState by mutableStateOf(false)
    private var irHeldState by mutableStateOf(false)
    private var hzHeldState by mutableStateOf(false)
    private var gainIdxState by mutableIntStateOf(1)
    private var maxDegState by mutableFloatStateOf(60f)
    private var autoHardnessState by mutableStateOf(true)
    private var centerYState by mutableFloatStateOf(1.02f)
    private var sizeState by mutableFloatStateOf(0.55f)
    private var showSettingsState by mutableStateOf(false)
    private var showProfilerState by mutableStateOf(false)
    private var handbrakeOnState by mutableStateOf(false)
    private var readoutState by mutableStateOf("+0.0°")
    private var readoutColorState by mutableStateOf(AppColors.Accent)
    private var speedState by mutableIntStateOf(0)
    private var linkTextState by mutableStateOf("○ NO LINK")
    private var linkColorState by mutableStateOf(AppColors.Red)
    private var telState by mutableStateOf(TelemetrySnapshot(false, 0, 0f, 0f, 0f, 0f))
    private var blinkClockState by mutableStateOf(true)
    private var currentVersionText: String = "?"

    // HUD state (config edited live by the editor; data built per frame by the ticker)
    private var hudConfigState by mutableStateOf(defaultHudConfig())
    private var hudEnabledState by mutableStateOf(true)
    private var showHudEditorState by mutableStateOf(false)
    private var hudEditorMsgState by mutableStateOf<String?>(null)
    private var hudDataState by mutableStateOf(HudData.ZERO)

    // SAF pickers for HUD layout JSON files (registered before onStart as required).
    private val hudExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null && ::hudStore.isInitialized) {
            val err = hudStore.exportTo(uri, hudConfigState)
            hudEditorMsgState = err ?: "exported ${uri.lastPathSegment ?: "file"}"
        }
    }
    private val hudImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && ::hudStore.isInitialized) {
            val res = hudStore.importFrom(uri)
            val cfg = res.config
            if (cfg != null) {
                hudConfigState = cfg
                hudStore.saveActive(cfg)
                hudEditorMsgState = "imported \"${cfg.name}\"" +
                    (if (res.skipped > 0) " (${res.skipped} elements skipped)" else "")
            } else {
                hudEditorMsgState = res.error ?: "import failed"
            }
        }
    }

    private fun prefs(): SharedPreferences = getSharedPreferences(PREFS, MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        rootView = window.decorView
        currentVersionText = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }
        updateController = UpdateController(this, currentVersionText)

        val p = prefs()
        streamingState = p.getBoolean("streaming", true)
        autoHardnessState = p.getBoolean("autoHardness", true)
        centerYState = p.getFloat("wheelCenterY", 1.02f)
        sizeState = p.getFloat("wheelSize", 0.55f)
        maxDegState = p.getFloat("maxDeg", 60f)
        gainIdxState = p.getInt("gainIdx", 1)

        hudStore = HudStore(this)
        hudConfigState = hudStore.loadActive()
        hudEnabledState = hudStore.loadEnabled()

        client = PhoneWheelClient(
            controls = controls,
            maxDegProvider = { maxDegState },
            initialIp = p.getString("ip", "") ?: "",
            initialManual = p.getBoolean("manualIp", false),
            initialStreaming = streamingState,
            onAutoIp = { ip -> prefs().edit().putString("ip", ip).putBoolean("manualIp", false).apply() },
            log = { msg, e -> Log.e("PhoneWheel", msg, e) },
        )

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null) {
            try {
                val lock = wm.createWifiLock(
                    if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "phonewheel",
                )
                lock.setReferenceCounted(false)
                wifiLock = lock
            } catch (ignored: Exception) {
                wifiLock = null
            }
            PhoneWheelClient.acquireMulticastLock(wm)
        }
        client.start()
        profilerSession = ProfilerSession(applicationContext, client) {
            ControlContext(
                angleDeg = controls.angleDeg,
                throttle = controls.throttle,
                brake = controls.brake,
                buttons = activeButtonNames(),
                streaming = streamingState,
                resumed = resumedState,
                speedKmh = client.speedKmh,
                bridgeMode = client.bridgeMode,
                packetsSent = client.packetsSent,
            )
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AppColors.Accent,
                    background = AppColors.Bg,
                    surface = AppColors.Panel,
                ),
            ) {
                PhoneWheelApp()
            }
        }
    }

    private fun clamp(v: Float, lo: Float, hi: Float) = if (v < lo) lo else minOf(v, hi)

    private fun haptic() {
        try { rootView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } catch (ignored: Exception) { }
    }

    private fun buzz(ms: Long) {
        try {
            val vb: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vb?.hasVibrator() == true) {
                vb.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (ignored: Exception) { }
    }

    private fun resetAll() {
        prefs().edit().clear().apply()
        autoHardnessState = true
        centerYState = 1.02f
        sizeState = 0.55f
        maxDegState = 60f
        gainIdxState = 1
        hudConfigState = defaultHudConfig()
        hudEnabledState = true
        hudStore.saveActive(hudConfigState)
        hudStore.saveEnabled(true)
        client.resetTarget()
        controls.throttle = 0f
        controls.brake = 0f
        controls.btnMask = 0
        handbrakeOnState = false
        ilHeldState = false; irHeldState = false; hzHeldState = false
        pulses.cancelAll()
        controls.angleDeg = 0f
        client.requestFlush()
        buzz(60)
    }

    private fun immersive() {
        val w: Window = window
        if (Build.VERSION.SDK_INT >= 30) {
            WindowCompat.setDecorFitsSystemWindows(w, false)
            val c = w.insetsController
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars())
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)
            }
        } else {
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onResume() {
        super.onResume()
        resumedState = true
        immersive()
        try { wifiLock?.acquire() } catch (ignored: Exception) { }
        if (::client.isInitialized) client.updateResumed(true)
    }

    override fun onPause() {
        super.onPause()
        resumedState = false
        if (::client.isInitialized) client.updateResumed(false)
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (ignored: Exception) { }
    }

    // ---------------- Compose UI ----------------
    @Composable
    private fun PhoneWheelApp() {
        val resumed = resumedState
        val tel = telState
        val ilDisplay = if (tel.available) (tel.flags and Protocol.TF_IL) != 0 else ilHeldState
        val irDisplay = if (tel.available) (tel.flags and Protocol.TF_IR) != 0 else irHeldState
        val hzDisplay = if (tel.available) ilDisplay && irDisplay else hzHeldState
        val anyBlink = ilDisplay || irDisplay || hzDisplay
        LaunchedEffect(anyBlink) {
            if (anyBlink) {
                blinkClockState = true
                while (true) { delay(450); blinkClockState = !blinkClockState }
            }
        }
        // Blink phase: game's own lamp phase when telemetry is present, else the shared local clock (all buttons in sync).
        val ilPhase = if (tel.available) (tel.flags and Protocol.TF_IL_PHASE) != 0 else blinkClockState
        val irPhase = if (tel.available) (tel.flags and Protocol.TF_IR_PHASE) != 0 else blinkClockState

        LaunchedEffect(Unit) { updateController.checkOnce() }

        LaunchedEffect(resumed) {
            if (!resumed) return@LaunchedEffect
            var lastTick = SystemClock.elapsedRealtime()
            var lastReadout = 0L
            var lastUi = 0L
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val dt = maxOf(1f, (now - lastTick).toFloat())
                lastTick = now
                if (!touchActiveState && controls.angleDeg != 0f) {
                    controls.angleDeg *= Math.pow(Steering.speedSpring(autoHardnessState, client.speedKmh).toDouble(), (dt / 16.667f).toDouble()).toFloat()
                    if (abs(controls.angleDeg) < 0.05f) controls.angleDeg = 0f
                    controls.kick()
                }
                angleState = controls.angleDeg
                if (now - lastReadout > 100) {
                    lastReadout = now
                    val a = controls.angleDeg
                    readoutState = String.format(Locale.US, "%+.1f°", a)
                    readoutColorState = if (abs(a) > 40f) AppColors.Red else AppColors.Accent
                }
                if (now - lastUi > 250) {
                    lastUi = now
                    speedState = client.speedKmh
                    updateLinkUi()
                }
                hudDataState = hudSnapshot()
                delay(16)
            }
        }

        Box(Modifier.fillMaxSize().background(AppColors.Bg)) {
            Row(
                Modifier.fillMaxSize().padding(10.dp),
            ) {
            // ===== LEFT: truck functions =====
            TruckPanel(
                handbrakeLatched = if (telState.available) (telState.flags and Protocol.TF_PARK) != 0 else handbrakeOnState,
                lightsExternalPressed = telState.available && (telState.flags and (Protocol.TF_LIGHT_PARK or Protocol.TF_LIGHT_LOW or Protocol.TF_LIGHT_HIGH)) != 0,
                wheelAngle = angleState,
                wheelActive = touchActiveState,
                centerYFrac = centerYState,
                sizeFrac = sizeState,
                onHandbrakePress = {
                    handbrakeOnState = !handbrakeOnState
                    pulses.pulse(Protocol.B_HB)
                    haptic()
                },
                onLightsPress = { pressBit(Protocol.B_LIGHTS, true); haptic() },
                onLightsRelease = { pressBit(Protocol.B_LIGHTS, false) },
                onWheelDragDelta = { step ->
                    controls.angleDeg = clamp(controls.angleDeg + step * Steering.touchGain(autoHardnessState, client.speedKmh, gainIdxState), -Steering.LIMIT_DEG, Steering.LIMIT_DEG)
                    controls.kick()
                },
                onWheelTouchStart = { touchActiveState = true; haptic(); controls.kick() },
                onWheelTouchEnd = { touchActiveState = false; controls.kick() },
                modifier = Modifier.weight(1.35f),
            )

            // ===== CENTER: steering =====
            CenterPanel(
                linkText = linkTextState,
                linkColor = linkColorState,
                readoutText = readoutState,
                readoutColor = readoutColorState,
                speedKmh = speedState,
                tel = telState,
                gainLabel = Steering.GAIN_LBL[gainIdxState],
                streaming = streamingState,
                onSettingsPress = { haptic(); showSettingsState = true },
                onF5Press = { pressBit(Protocol.B_F5, true); haptic() },
                onF5Release = { pressBit(Protocol.B_F5, false) },
                onProfilerPress = { haptic(); showProfilerState = true },
                onGainPress = {
                    haptic()
                    gainIdxState = (gainIdxState + 1) % 3
                    prefs().edit().putInt("gainIdx", gainIdxState).apply()
                },
                onStreamToggle = {
                    haptic()
                    streamingState = !streamingState
                    prefs().edit().putBoolean("streaming", streamingState).apply()
                    client.updateStreaming(streamingState)
                    profilerSession.logEvent(if (streamingState) "stream_on" else "stream_off", "")
                },
                hudEnabled = hudEnabledState,
                onHudEditorPress = { haptic(); showHudEditorState = true },
                modifier = Modifier.weight(1.85f),
            )

            // ===== RIGHT: pedals + driveline =====
            RightPanel(
                ilExternal = ilHeldState || (telState.available && (telState.flags and Protocol.TF_IL) != 0),
                ilBlink = ilDisplay,
                ilPhase = ilPhase,
                hzBlink = hzDisplay,
                irExternal = irHeldState || (telState.available && (telState.flags and Protocol.TF_IR) != 0),
                irBlink = irDisplay,
                irPhase = irPhase,
                dipExternal = telState.available && (telState.flags and Protocol.TF_LIGHT_HIGH) != 0,
                onCam1Press = { pressBit(Protocol.B_CAM1, true); haptic() }, onCam1Release = { pressBit(Protocol.B_CAM1, false) },
                onCam2Press = { pressBit(Protocol.B_CAM2, true); haptic() }, onCam2Release = { pressBit(Protocol.B_CAM2, false) },
                onCam3Press = { pressBit(Protocol.B_CAM3, true); haptic() }, onCam3Release = { pressBit(Protocol.B_CAM3, false) },
                onDipPress = { pressBit(Protocol.B_DIP, true); haptic() }, onDipRelease = { pressBit(Protocol.B_DIP, false) },
                onHornPress = { pressBit(Protocol.B_HORN, true); haptic() }, onHornRelease = { pressBit(Protocol.B_HORN, false) },
                onIndicatorLeft = { ilHeldState = !ilHeldState; pulses.pulse(Protocol.B_IL); haptic() },
                onHazard = { hzHeldState = !hzHeldState; pulses.pulse(Protocol.B_HZ); haptic() },
                onIndicatorRight = { irHeldState = !irHeldState; pulses.pulse(Protocol.B_IR); haptic() },
                onBrakePress = { controls.brake = 1f; haptic(); controls.kick() },
                onBrakeRelease = { controls.brake = 0f; controls.kick() },
                onThrottlePress = { controls.throttle = 1f; haptic(); controls.kick() },
                onThrottleRelease = { controls.throttle = 0f; controls.kick() },
                modifier = Modifier.weight(1.15f),
            )
            }

            // Custom HUD overlay: floats over every panel, consumes no touch input.
            if (hudEnabledState) {
                HudOverlay(config = hudConfigState, data = hudDataState, modifier = Modifier.fillMaxSize())
            }
        }

        if (showSettingsState) {
            SettingsDialog(
                autoHardness = autoHardnessState,
                maxDeg = maxDegState,
                centerYFrac = centerYState,
                sizeFrac = sizeState,
                hudEnabled = hudEnabledState,
                onHudEnabled = {
                    hudEnabledState = it
                    hudStore.saveEnabled(it)
                },
                onAutoHardness = {
                    autoHardnessState = it
                    prefs().edit().putBoolean("autoHardness", it).apply()
                },
                onMaxDeg = {
                    maxDegState = it
                    prefs().edit().putFloat("maxDeg", it).apply()
                },
                onCenterY = {
                    centerYState = it
                    prefs().edit().putFloat("wheelCenterY", it).apply()
                },
                onSize = {
                    sizeState = it
                    prefs().edit().putFloat("wheelSize", it).apply()
                },
                updateVersionText = currentVersionText,
                updateStatusText = updateController.statusText,
                updateProgressPct = updateController.progressPct,
                updateActionLabel = updateController.actionLabel,
                onUpdateAction = {
                    haptic()
                    updateController.onAction()
                },
                onReset = { resetAll(); showSettingsState = false },
                onDismiss = { showSettingsState = false },
            )
        }

        if (showProfilerState) {
            ProfilerDialog(
                session = profilerSession,
                onStart = { profilerSession.start(window) },
                onStop = { profilerSession.stop(window) },
                onDismiss = { showProfilerState = false },
            )
        }

        if (showHudEditorState) {
            HudEditorDialog(
                config = hudConfigState,
                store = hudStore,
                message = hudEditorMsgState,
                onChange = { cfg: HudConfig ->
                    hudConfigState = cfg
                    hudStore.saveActive(cfg)
                },
                onExport = {
                    val safe = hudConfigState.name.replace(Regex("[^A-Za-z0-9._-]"), "-")
                    hudExportLauncher.launch("phonewheel-hud-$safe.json")
                },
                onImport = { hudImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onReset = {
                    hudConfigState = defaultHudConfig()
                    hudStore.saveActive(hudConfigState)
                },
                onDismiss = { showHudEditorState = false },
            )
        }
    }

    private fun activeButtonNames(): List<String> =
        Protocol.BUTTON_NAMES.filter { controls.btnMask and it.second != 0 }.map { it.first }

    /** One frame of HUD data: link telemetry when available, local latch/state fallbacks
     *  (same semantics the classic strip uses). Read by the drive overlay each tick. */
    private fun hudSnapshot(): HudData {
        val tel = telState
        val flags = tel.flags
        val available = tel.available
        val il = if (available) (flags and Protocol.TF_IL) != 0 else ilHeldState
        val ir = if (available) (flags and Protocol.TF_IR) != 0 else irHeldState
        return HudData(
            angleDeg = controls.angleDeg,
            speedKmh = client.speedKmh,
            telAvailable = available,
            fuelL = tel.fuelL,
            fuelCap = tel.fuelCap,
            fuelCons = tel.fuelCons,
            routeM = tel.routeM,
            throttle = controls.throttle,
            brake = controls.brake,
            parkOn = if (available) (flags and Protocol.TF_PARK) != 0 else handbrakeOnState,
            ilOn = il,
            irOn = ir,
            hzOn = if (available) il && ir else hzHeldState,
            ilPhase = if (available) (flags and Protocol.TF_IL_PHASE) != 0 else blinkClockState,
            irPhase = if (available) (flags and Protocol.TF_IR_PHASE) != 0 else blinkClockState,
            engineOn = available && (flags and Protocol.TF_ENGINE) != 0,
            lightsOn = available && (flags and (Protocol.TF_LIGHT_PARK or Protocol.TF_LIGHT_LOW or Protocol.TF_LIGHT_HIGH)) != 0,
            highBeamOn = available && (flags and Protocol.TF_LIGHT_HIGH) != 0,
            wiperOn = available && (flags and Protocol.TF_WIPER) != 0,
        )
    }

    private fun pressBit(bit: Int, down: Boolean) {
        controls.btnMask = if (down) controls.btnMask or bit else controls.btnMask and bit.inv()
        controls.kick()
    }

    /** Volume rocker toggles indicators (VOL+ left, VOL- right), same latch as the on-screen buttons.
     *  Keys are consumed so system volume never changes while driving. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val bit = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> Protocol.B_IL
            KeyEvent.KEYCODE_VOLUME_DOWN -> Protocol.B_IR
            else -> return super.dispatchKeyEvent(event)
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                when (bit) {
                    Protocol.B_IL -> ilHeldState = !ilHeldState
                    Protocol.B_IR -> irHeldState = !irHeldState
                }
                pulses.pulse(bit)
                haptic()
            }
            KeyEvent.ACTION_UP -> Unit // latched: releasing the rocker keeps the toggled blink state
        }
        return true
    }

    private fun updateLinkUi() {
        telState = client.telemetrySnapshot()
        if (!streamingState) {
            linkTextState = "[paused]"
            linkColorState = AppColors.Red
            return
        }
        if (client.incompatible) {
            linkTextState = "INCOMPATIBLE v${client.serverProto}≠v${Protocol.PROTOCOL_VERSION}"
            linkColorState = AppColors.Red
            return
        }
        val now = SystemClock.elapsedRealtime()
        val age = if (client.lastBridgeMsgMs > 0) now - client.lastBridgeMsgMs else Long.MAX_VALUE
        if (age < 2000) {
            val tail = if (client.rttEmaMs > 0f) "${client.rttEmaMs.roundToIntCompat()}ms" else "${client.packetsSent}"
            linkTextState = "● LIVE ${client.bridgeMode} $tail"
            linkColorState = AppColors.Accent
        } else if (client.linkOk) {
            linkTextState = "◌ SENT · NO REPLY"
            linkColorState = AppColors.Amber
        } else {
            linkTextState = "○ NO LINK"
            linkColorState = AppColors.Red
        }
    }

    private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()
}
