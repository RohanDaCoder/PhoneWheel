package me.rohandacoder.gyrowheel

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import me.rohandacoder.gyrowheel.net.DriveControls
import me.rohandacoder.gyrowheel.net.GyroWheelClient
import me.rohandacoder.gyrowheel.net.Protocol
import me.rohandacoder.gyrowheel.ui.AppColors
import me.rohandacoder.gyrowheel.ui.BtnStyle
import me.rohandacoder.gyrowheel.ui.ChipButton
import me.rohandacoder.gyrowheel.ui.HandbrakeButton
import me.rohandacoder.gyrowheel.ui.HoldButton
import me.rohandacoder.gyrowheel.ui.PedalButton
import me.rohandacoder.gyrowheel.ui.SettingsDialog
import me.rohandacoder.gyrowheel.ui.SteeringWheel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/**
 * ETS2 Touch Wheel — touch-only, WiFi-LAN UDP, binary "GW2T" -> C bridge -> vJoy.
 * UI/state lives here; transport is isolated in net/ (see GyroWheelClient).
 */
class MainActivity : ComponentActivity() {
    companion object {
        private const val PREFS = "gyrowheel"
        private const val B_IL = 1
        private const val B_IR = 1 shl 1
        private const val B_HZ = 1 shl 2
        private const val B_HORN = 1 shl 3
        private const val B_LIGHTS = 1 shl 4
        private const val B_DIP = 1 shl 5
        private const val B_CAM1 = 1 shl 6
        private const val B_CAM2 = 1 shl 7
        private const val B_CAM3 = 1 shl 8
        private const val B_HB = 1 shl 9
        private const val B_F5 = 1 shl 10
        private val GAIN = floatArrayOf(1.20f, 1.00f, 0.72f) // LOOSE / NORMAL / HEAVY
        private val GAIN_LBL = arrayOf("LOOSE", "NORMAL", "HEAVY")
        private const val LIMIT_DEG = 90f
    }

    private val controls = DriveControls()
    private lateinit var client: GyroWheelClient

    private var wifiLock: WifiManager.WifiLock? = null
    private var rootView: View? = null

    // UI snapshot state (written by ticker/lifecycle, read by Compose)
    private var resumedState by mutableStateOf(false)
    private var angleState by mutableFloatStateOf(0f)
    private var touchActiveState by mutableStateOf(false)
    private var streamingState by mutableStateOf(true)
    private var gainIdxState by mutableIntStateOf(1)
    private var maxDegState by mutableFloatStateOf(60f)
    private var autoHardnessState by mutableStateOf(true)
    private var centerYState by mutableFloatStateOf(1.02f)
    private var sizeState by mutableFloatStateOf(0.55f)
    private var ipTextState by mutableStateOf("")
    private var ipFocusedState by mutableStateOf(false)
    private var autoTextState by mutableStateOf("AUTO · searching…")
    private var showSettingsState by mutableStateOf(false)
    private var readoutState by mutableStateOf("+0.0°")
    private var readoutColorState by mutableStateOf(AppColors.Accent)
    private var speedState by mutableIntStateOf(0)
    private var linkTextState by mutableStateOf("○ NO LINK")
    private var linkColorState by mutableStateOf(AppColors.Red)

    private fun prefs(): SharedPreferences = getSharedPreferences(PREFS, MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        rootView = window.decorView

        val p = prefs()
        streamingState = p.getBoolean("streaming", true)
        autoHardnessState = p.getBoolean("autoHardness", true)
        centerYState = p.getFloat("wheelCenterY", 1.02f)
        sizeState = p.getFloat("wheelSize", 0.55f)
        maxDegState = p.getFloat("maxDeg", 60f)
        gainIdxState = p.getInt("gainIdx", 1)
        ipTextState = p.getString("ip", "") ?: ""

        client = GyroWheelClient(
            controls = controls,
            maxDegProvider = { maxDegState },
            initialIp = p.getString("ip", "") ?: "",
            initialManual = p.getBoolean("manualIp", false),
            initialStreaming = streamingState,
            onAutoIp = { ip -> prefs().edit().putString("ip", ip).putBoolean("manualIp", false).apply() },
            log = { msg, e -> Log.e("GyroWheel", msg, e) },
        )

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null) {
            try {
                val lock = wm.createWifiLock(
                    if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "gyrowheel",
                )
                lock.setReferenceCounted(false)
                wifiLock = lock
            } catch (ignored: Exception) {
                wifiLock = null
            }
            GyroWheelClient.acquireMulticastLock(wm)
        }
        client.start()

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AppColors.Accent,
                    background = AppColors.Bg,
                    surface = AppColors.Panel,
                ),
            ) {
                GyroWheelApp()
            }
        }
    }

    // ---- steering math (identical to pre-Compose Java) ----
    private fun speedFrac(): Float {
        if (!autoHardnessState) return 0f
        val f = client.speedKmh / 80f
        return f.coerceIn(0f, 1f)
    }

    private fun touchGain(): Float = 0.90f * (1f - 0.74f * speedFrac()) * GAIN[gainIdxState]
    private fun speedSpring(): Float = 0.88f - 0.18f * speedFrac()
    private fun clamp(v: Float, lo: Float, hi: Float) = if (v < lo) lo else minOf(v, hi)

    private fun haptic() {
        try { rootView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } catch (ignored: Exception) { }
    }

    private fun buzz(ms: Long) {
        try {
            val vb = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vb?.hasVibrator() == true) {
                vb.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (ignored: Exception) { }
    }

    private fun saveIp() {
        val t = ipTextState.trim()
        if (t.isNotEmpty()) {
            client.setManualTarget(t)
            prefs().edit().putString("ip", t).putBoolean("manualIp", true).apply()
        }
    }

    private fun resetAll() {
        prefs().edit().clear().apply()
        autoHardnessState = true
        centerYState = 1.02f
        sizeState = 0.55f
        maxDegState = 60f
        gainIdxState = 1
        client.resetTarget()
        controls.throttle = 0f
        controls.brake = 0f
        controls.btnMask = 0
        controls.angleDeg = 0f
        client.requestFlush()
        ipTextState = ""
        buzz(60)
    }

    private fun immersive() {
        val w: Window = window
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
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
    private fun GyroWheelApp() {
        val resumed = resumedState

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
                    controls.angleDeg *= Math.pow(speedSpring().toDouble(), (dt / 16.667f).toDouble()).toFloat()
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
                    if (!ipFocusedState) ipTextState = client.targetIp
                }
                delay(16)
            }
        }

        Row(
            Modifier.fillMaxSize().background(AppColors.Bg).padding(10.dp),
        ) {
            // ===== LEFT: truck functions =====
            Column(
                Modifier.weight(1.35f).fillMaxHeight().padding(end = 8.dp)
                    .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
                    .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
            ) {
                Text(
                    "TRUCK",
                    Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                    color = AppColors.TextSecondary,
                    fontSize = 10.sp,
                    letterSpacing = 0.18.sp,
                    textAlign = TextAlign.Center,
                )
                Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp, vertical = 3.dp)) {
                    HandbrakeButton(
                        Modifier.fillMaxSize(),
                        onPress = { pressBit(B_HB, true); haptic() },
                        onRelease = { pressBit(B_HB, false) },
                    )
                }
                Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp, vertical = 3.dp)) {
                    HoldButton(
                        "LIGHT", Modifier.fillMaxSize(),
                        iconRes = R.drawable.ic_light, fontSize = 11.sp,
                        contentDesc = "Lights, double-click for high beam latch",
                        onPress = { pressBit(B_LIGHTS, true); haptic() },
                        onRelease = { pressBit(B_LIGHTS, false) },
                    )
                }
                SteeringWheel(
                    angle = angleState,
                    active = touchActiveState,
                    centerYFrac = centerYState,
                    sizeFrac = sizeState,
                    texture = painterResource(R.drawable.steering_wheel),
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 6.dp),
                    onDragDelta = { step ->
                        controls.angleDeg = clamp(controls.angleDeg + step * touchGain(), -LIMIT_DEG, LIMIT_DEG)
                        controls.kick()
                    },
                    onTouchStart = { touchActiveState = true; haptic(); controls.kick() },
                    onTouchEnd = { touchActiveState = false; controls.kick() },
                )
            }

            // ===== CENTER: steering =====
            Column(
                Modifier.weight(1.85f).fillMaxHeight().padding(end = 8.dp)
                    .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
                    .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(start = 10.dp, end = 10.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(AppColors.Btn)
                            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(linkTextState, color = linkColorState, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.padding(end = 4.dp))
                    ChipButton(
                        "⚙", fontSize = 16.sp, contentDesc = "Open gyro settings and calibration",
                        onPress = { haptic(); showSettingsState = true }, onRelease = {},
                    )
                    Spacer(Modifier.padding(end = 4.dp))
                    ChipButton(
                        "F5", contentDesc = "F5 route advisor, hold",
                        onPress = { pressBit(B_F5, true); haptic() }, onRelease = { pressBit(B_F5, false) },
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        readoutState, color = readoutColorState, fontSize = 17.sp,
                        fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End,
                    )
                }

                Spacer(Modifier.weight(1f))
                Text(
                    readoutState, Modifier.fillMaxWidth(),
                    color = readoutColorState, fontSize = 46.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                )
                Text(
                    "$speedState km/h", Modifier.fillMaxWidth(),
                    color = AppColors.TextPrimary, fontSize = 17.sp,
                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                )
                Text(
                    "WHEEL · TILT · TOUCH — drag the wheel bottom-left in TOUCH mode",
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    color = AppColors.TextSecondary, fontSize = 11.sp, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.weight(1f))

                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp).padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HoldButton(
                        "◎ CENTER", Modifier.weight(1f).fillMaxHeight(),
                        style = BtnStyle.Primary, fontSize = 14.sp, contentDesc = "Center steering",
                        onPress = { haptic(); controls.angleDeg = 0f; controls.kick() }, onRelease = {},
                    )
                    HoldButton(
                        "GAIN: ${GAIN_LBL[gainIdxState]}", Modifier.weight(1f).fillMaxHeight(),
                        fontSize = 14.sp, contentDesc = "Steering mode wheel or tilt",
                        onPress = {
                            haptic()
                            gainIdxState = (gainIdxState + 1) % 3
                            prefs().edit().putInt("gainIdx", gainIdxState).apply()
                        },
                        onRelease = {},
                    )
                    HoldButton(
                        "STREAM", Modifier.weight(1f).fillMaxHeight(),
                        style = if (streamingState) BtnStyle.Primary else BtnStyle.Normal,
                        fontSize = 14.sp, contentDesc = "Toggle streaming",
                        onPress = {
                            haptic()
                            streamingState = !streamingState
                            prefs().edit().putBoolean("streaming", streamingState).apply()
                            client.updateStreaming(streamingState)
                        },
                        onRelease = {},
                    )
                }

                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PC IP", color = AppColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    BasicTextField(
                        value = ipTextState,
                        onValueChange = { ipTextState = it },
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                            .clip(RoundedCornerShape(6.dp)).background(AppColors.Btn)
                            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(6.dp))
                            .onFocusChanged { st ->
                                ipFocusedState = st.isFocused
                                if (!st.isFocused) saveIp()
                            }
                            .semantics { contentDescription = "PC IP" }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        textStyle = TextStyle(color = AppColors.Accent, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                        singleLine = true,
                        cursorBrush = SolidColor(AppColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveIp() }),
                    )
                    Text(
                        autoTextState, Modifier.padding(start = 8.dp),
                        color = AppColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            // ===== RIGHT: pedals + driveline =====
            Column(
                Modifier.weight(1.15f).fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
                    .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
            ) {
                HoldButton(
                    "CAM 1", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 9.dp, bottom = 4.dp),
                    fontSize = 16.sp, contentDesc = "Camera 1, hold",
                    onPress = { pressBit(B_CAM1, true); haptic() }, onRelease = { pressBit(B_CAM1, false) },
                )
                HoldButton(
                    "CAM 2", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
                    fontSize = 16.sp, contentDesc = "Camera 2, hold",
                    onPress = { pressBit(B_CAM2, true); haptic() }, onRelease = { pressBit(B_CAM2, false) },
                )
                HoldButton(
                    "CAM 3", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
                    fontSize = 16.sp, contentDesc = "Camera 3, hold",
                    onPress = { pressBit(B_CAM3, true); haptic() }, onRelease = { pressBit(B_CAM3, false) },
                )
                Row(
                    Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HoldButton(
                        "DIP", Modifier.weight(1f).fillMaxHeight(),
                        iconRes = R.drawable.ic_dip, fontSize = 11.sp, contentDesc = "Dipper flash, hold",
                        onPress = { pressBit(B_DIP, true); haptic() }, onRelease = { pressBit(B_DIP, false) },
                    )
                    HoldButton(
                        "HORN", Modifier.weight(1f).fillMaxHeight(),
                        iconRes = R.drawable.ic_horn, fontSize = 11.sp, contentDesc = "Horn, hold",
                        onPress = { pressBit(B_HORN, true); haptic() }, onRelease = { pressBit(B_HORN, false) },
                    )
                }
                Row(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HoldButton(
                        "", Modifier.weight(1f).fillMaxHeight(),
                        iconRes = R.drawable.ic_indicator_left, contentDesc = "Left indicator, hold",
                        onPress = { pressBit(B_IL, true); haptic() }, onRelease = { pressBit(B_IL, false) },
                    )
                    HoldButton(
                        "", Modifier.weight(1f).fillMaxHeight(),
                        iconRes = R.drawable.ic_hazard, contentDesc = "Hazard warning lights, hold",
                        onPress = { pressBit(B_HZ, true); haptic() }, onRelease = { pressBit(B_HZ, false) },
                    )
                    HoldButton(
                        "", Modifier.weight(1f).fillMaxHeight(),
                        iconRes = R.drawable.ic_indicator_right, contentDesc = "Right indicator, hold",
                        onPress = { pressBit(B_IR, true); haptic() }, onRelease = { pressBit(B_IR, false) },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().height(68.dp).padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PedalButton(
                        R.drawable.brake, "BRAKE", Modifier.weight(1f).fillMaxHeight(),
                        contentDesc = "Brake, hold to brake",
                        onPress = { controls.brake = 1f; haptic(); controls.kick() },
                        onRelease = { controls.brake = 0f; controls.kick() },
                    )
                    PedalButton(
                        R.drawable.accelerator, "THROTTLE", Modifier.weight(1f).fillMaxHeight(),
                        contentDesc = "Throttle, hold to accelerate",
                        onPress = { controls.throttle = 1f; haptic(); controls.kick() },
                        onRelease = { controls.throttle = 0f; controls.kick() },
                    )
                }
            }
        }

        if (showSettingsState) {
            SettingsDialog(
                autoHardness = autoHardnessState,
                maxDeg = maxDegState,
                centerYFrac = centerYState,
                sizeFrac = sizeState,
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
                onReset = { resetAll(); showSettingsState = false },
                onDismiss = { showSettingsState = false },
            )
        }
    }

    private fun pressBit(bit: Int, down: Boolean) {
        controls.btnMask = if (down) controls.btnMask or bit else controls.btnMask and bit.inv()
        controls.kick()
    }

    private fun updateLinkUi() {
        autoTextState = when {
            client.manualIp -> "MANUAL"
            client.targetIp.isEmpty() -> "AUTO · searching…"
            else -> "AUTO · ${client.targetIp}"
        }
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
