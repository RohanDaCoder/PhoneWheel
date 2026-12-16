package me.rohandacoder.gyrowheel;

import me.rohandacoder.gyrowheel.steering.SteeringMath;
import me.rohandacoder.gyrowheel.ui.SteeringView;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.os.SystemClock;
import android.os.Vibrator;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * ETS2 Gyro Wheel (me.rohandacoder.gyrowheel)
 * Gyro steering + touch pedals/buttons -> JSON v2 @60Hz -> Bun bridge -> ETS2.
 * Gyro drift handling: SETTINGS learns gyro bias from a 3s still calibration and
 * the drift guard slowly re-zeros the reference while the phone is truly still.
 */
public class MainActivity extends Activity implements SensorEventListener {

    static final int PC_PORT = 42424;
    static final int SEND_MS = 8;
    static final float SMOOTH = 0.3f;
    float lastRawDeg = 0f;
    int spikeStreak = 0;
    static final String PREFS = "gyrowheel";
    static final long CALIB_MS = 15000;
    static final long STILL_HOLD_MS = 1500;

    SensorManager sensorManager;
    float[] qRef = null, qCur = null;
    float angleDeg = 0f;
    boolean wheelMode = true; // legacy pref mirror
    int steerMode = 0; // 0=WHEEL (gyro yaw) 1=TILT (gyro roll inverted) 2=TOUCH (drag wheel)
    volatile float touchAngleDeg = 0f;
    boolean touchActive = false;
    int touchPointerId = -1;
    float touchStartPointerDeg = 0f, touchStartSteer = 0f;
    boolean streaming = true;
    String targetIp = "127.0.0.1";
    volatile float throttle = 0f, brake = 0f;
    final Map<String, Boolean> btn = new HashMap<>();
    volatile long packetsSent = 0;
    volatile boolean linkOk = false;
    volatile String transport = "-";
    // bridge heartbeat (bidirectional proof the bridge is alive, not just socket writes)
    volatile boolean tcpUp = false;
    volatile Socket currentTcp = null;
    volatile long lastBridgeMsgMs = 0;
    volatile String bridgeMode = "-";
    volatile float rttEmaMs = 0f;
    volatile boolean flushRequested = false;
    boolean udpReaderStarted = false;
    boolean manualIp = false;
    TextView autoStatus;
    boolean resumed = false;
    final Handler uiHandler = new Handler(Looper.getMainLooper());
    final Runnable touchTicker = new Runnable() {
        @Override public void run() {
            if (steerMode != 2 || !resumed) return;
            if (!touchActive) { touchAngleDeg *= speedSpring(); if (Math.abs(touchAngleDeg) < 0.05f) touchAngleDeg = 0f; }
            updateDisp(touchAngleDeg);
            updateStatusUi(SystemClock.elapsedRealtime());
            uiHandler.postDelayed(this, 16);
        }
    };
    long lastUiMs = 0;

    // speed-sensitive wheel hardness (phone side): heavier + stiffer self-center as speed rises
    float speedFrac() { if (!autoHardness) return 0f; float f = speedKmh / 80f; if (f < 0f) f = 0f; if (f > 1f) f = 1f; return f; }
    float touchGain() { return 0.90f * (1f - 0.74f * speedFrac()); } // 0.90 loose at crawl -> 0.23 heavy at 80+ km/h
    float speedSpring() { return 0.88f - 0.18f * speedFrac(); }       // lazy self-center slow -> 0.70 stiff at 80+ km/h

    // ---- gyro bias / drift guard ----
    final float[] gyroBias = {0f, 0f, 0f};       // rad/s, learned in calibration
    final float[] rawGyro = {0f, 0f, 0f};
    float gyroMagSmooth = 1f;                     // EMA of |(gyro - bias)|
    long stillSinceMs = -1;
    boolean driftGuard = true;
    boolean tiltInvert = true;
    boolean autoHardness = true;   // speed-scaled touch-wheel hardness on/off
    float wheelCenterY = 1.02f;    // steering wheel center, fraction of wheel-view height (1.02 = sunk below panel)
    float wheelSize = 0.55f;       // steering wheel rim radius, fraction of wheel-view width
    float stillThreshold = 0.08f;                 // rad/s
    boolean calibrating = false;
    long calibStartMs = 0;
    final double[] calibSum = {0, 0, 0};
    int calibCount = 0;
    // settings dialog live views (null when dialog closed)
    TextView dlgBiasText, dlgStillValue;
    ProgressBar dlgProgress;
    Button dlgCalibBtn;

    TextView steerReadout, linkStatus, centerAngle, speedReadout;
    volatile int speedKmh = 0;
    SteeringView wheelView;
    Button indLBtn, indRBtn, hazardBtn;
    EditText ipEdit;
    Thread sendThread;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        targetIp = p.getString("ip", "127.0.0.1");
        manualIp = p.getBoolean("manualIp", false);
        wheelMode = p.getBoolean("wheelMode", true);
        steerMode = p.getInt("modeIdx", wheelMode ? 0 : 1);
        streaming = p.getBoolean("streaming", true);
        throttle = p.getFloat("thr", 0f); brake = p.getFloat("brk", 0f);
        driftGuard = p.getBoolean("driftGuard", true);
        tiltInvert = p.getBoolean("tiltInvert", true);
        autoHardness = p.getBoolean("autoHardness", true);
        wheelCenterY = p.getFloat("wheelCenterY", 1.02f);
        wheelSize = p.getFloat("wheelSize", 0.55f);
        stillThreshold = p.getFloat("stillThresh", 0.08f);
        gyroBias[0] = p.getFloat("biasX", 0f); gyroBias[1] = p.getFloat("biasY", 0f); gyroBias[2] = p.getFloat("biasZ", 0f);
        for (String k : new String[]{"hb","il","ir","hz","horn","lights","dip","cam1","cam2","cam3","f5"}) btn.put(k, false);

        steerReadout = findViewById(R.id.steerReadout);
        linkStatus = findViewById(R.id.linkStatus);
        centerAngle = findViewById(R.id.centerAngle);
        speedReadout = findViewById(R.id.speedReadout);
        wheelView = findViewById(R.id.wheelView);
        wheelView.centerYFrac = wheelCenterY;
        wheelView.sizeFrac = wheelSize;
        indLBtn = findViewById(R.id.btnIndL);
        indRBtn = findViewById(R.id.btnIndR);
        hazardBtn = findViewById(R.id.btnHazard);
        ipEdit = findViewById(R.id.ipEdit);
        ipEdit.setText(targetIp);
        autoStatus = findViewById(R.id.autoStatus);
        autoStatus.setText(manualIp ? "MANUAL" : "AUTO · searching…");

        bindMomentary(R.id.btnIndL, "il"); // momentary: on while held, off on release (no toggle)
        bindMomentary(R.id.btnIndR, "ir");
        bindMomentary(R.id.btnHazard, "hz");
        bindPedalButton(R.id.btnThrottle, true);
        bindPedalButton(R.id.btnBrake, false);
        bindMomentary(R.id.btnLights, "lights"); // momentary press; ETS2 toggles its own lights
        bindMomentary(R.id.btnDipper, "dip");    // momentary flash while held
        bindMomentary(R.id.btnHorn, "horn");
        bindMomentary(R.id.btnHandbrake, "hb");
        bindMomentary(R.id.btnCam1, "cam1");
        bindMomentary(R.id.btnCam2, "cam2");
        bindMomentary(R.id.btnCam3, "cam3");
        bindMomentary(R.id.btnF5, "f5");

        Button modeBtn = findViewById(R.id.btnMode);
        modeBtn.setText(modeLabel());
        modeBtn.setOnClickListener(v -> {
            tap(v);
            steerMode = (steerMode + 1) % 3;
            wheelMode = steerMode == 0;
            modeBtn.setText(modeLabel());
            p.edit().putInt("modeIdx", steerMode).putBoolean("wheelMode", wheelMode).apply();
            center();
            applySteerMode();
        });
        wheelView.setOnTouchListener((v, e) -> {
            if (steerMode != 2) return false; // touch steering only in TOUCH mode
            float cx = v.getWidth() / 2f, cy = v.getHeight() * wheelCenterY; // match SteeringView center
            int idx = e.getActionIndex();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touchActive = true;
                    touchPointerId = e.getPointerId(idx);
                    // grab anywhere (rim, corner, center): wheel pivots around sunk center from this exact point
                    touchStartPointerDeg = (float) Math.toDegrees(Math.atan2(e.getY(idx) - cy, e.getX(idx) - cx));
                    tap(v);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        if (e.getPointerId(i) != touchPointerId) continue;
                        float cur = (float) Math.toDegrees(Math.atan2(e.getY(i) - cy, e.getX(i) - cx));
                        float step = SteeringMath.wrap180(cur - touchStartPointerDeg); // incremental, follows finger exactly
                        touchStartPointerDeg = cur;
                        touchAngleDeg = Math.max(-90f, Math.min(90f, touchAngleDeg + step * touchGain()));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    touchActive = false; touchPointerId = -1;
                    return true;
            }
            return false;
        });

        Button streamBtn = findViewById(R.id.btnStream);
        streamBtn.setSelected(streaming);
        streamBtn.setOnClickListener(v -> {
            tap(v);
            streaming = !streaming;
            streamBtn.setSelected(streaming);
            p.edit().putBoolean("streaming", streaming).apply();
            if (!streaming) flushRequested = true; // sender thread: send flush, close sockets, drop queue
        });

        findViewById(R.id.btnCenter).setOnClickListener(v -> { tap(v); center(); });
        findViewById(R.id.btnSettings).setOnClickListener(v -> { tap(v); showSettings(); });

        ipEdit.setOnEditorActionListener((v, a, e) -> { saveIp(); return true; });
        ipEdit.setOnFocusChangeListener((v, has) -> { if (!has) saveIp(); });

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        startDiscovery();
        startSender();
    }

    void saveIp() {
        String t = ipEdit.getText().toString().trim();
        if (!t.isEmpty()) {
            targetIp = t; manualIp = true;
            if (autoStatus != null) autoStatus.setText("MANUAL");
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("ip", t).putBoolean("manualIp", true).apply();
        }
        ipEdit.clearFocus();
    }

    /** LAN auto-discovery: listen for bridge beacons on UDP/42425, auto-fill PC IP unless manually set. */
    void startDiscovery() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                android.net.wifi.WifiManager.MulticastLock lock = wm.createMulticastLock("gyrowheel-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (Exception ignored) {}
        Thread t = new Thread(() -> {
            DatagramSocket sock = null;
            try {
                sock = new DatagramSocket(null);
                sock.setReuseAddress(true);
                sock.setBroadcast(true);
                sock.setSoTimeout(3000);
                sock.bind(new java.net.InetSocketAddress(42425));
                // actively solicit a reply (bridge also broadcasts every 1s)
                try { sock.send(new DatagramPacket("DISCOVER".getBytes("UTF-8"), 8, InetAddress.getByName("255.255.255.255"), 42425)); } catch (Exception ignored) {}
                byte[] buf = new byte[256];
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        sock.receive(pkt);
                        String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), "UTF-8").trim();
                        if (!msg.startsWith("GYROWHEEL_BRIDGE")) continue;
                        String src = pkt.getAddress().getHostAddress();
                        if (src == null || manualIp || src.equals(targetIp)) {
                            if (!manualIp && autoStatus != null) runOnUiThread(() -> autoStatus.setText("AUTO · " + src));
                            continue;
                        }
                        targetIp = src;
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("ip", src).putBoolean("manualIp", false).apply();
                        runOnUiThread(() -> {
                            ipEdit.setText(src);
                            if (autoStatus != null) autoStatus.setText("AUTO · " + src);
                            Log.e("GyroWheel", "auto-discovered bridge at " + src);
                        });
                    } catch (java.net.SocketTimeoutException e) {
                        try { sock.send(new DatagramPacket("DISCOVER".getBytes("UTF-8"), 8, InetAddress.getByName("255.255.255.255"), 42425)); } catch (Exception ignored) {}
                    } catch (Exception e) {
                        if (sock.isClosed()) break;
                    }
                }
            } catch (Exception e) {
                Log.e("GyroWheel", "discovery failed", e);
            }
        });
        t.setDaemon(true); t.start();
    }
    void tap(View v) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }
    void buzz(long ms) {
        try {
            Vibrator vb = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vb != null && vb.hasVibrator()) vb.vibrate(ms);
        } catch (Exception ignored) { /* haptics are cosmetic; never crash */ }
    }

    /** Hold-to-press pedal button: down = 100%, release = 0. */
    void bindPedalButton(int id, boolean isThrottle) {
        Button b = findViewById(id);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                if (isThrottle) throttle = 1f; else brake = 1f;
                b.setSelected(true); tap(v);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (isThrottle) throttle = 0f; else brake = 0f;
                b.setSelected(false);
            }
            return false;
        });
    }
    void bindToggle(int id, String key) {
        Button b = findViewById(id);
        b.setOnClickListener(v -> {
            tap(v);
            boolean on = !btn.getOrDefault(key, false);
            btn.put(key, on); b.setSelected(on);
        });
    }
    void bindMomentary(int id, String key) {
        Button b = findViewById(id);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { btn.put(key, true); b.setSelected(true); tap(v); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { btn.put(key, false); b.setSelected(false); }
            return false;
        });
    }

    String modeLabel() { return steerMode == 0 ? "MODE: WHEEL" : steerMode == 1 ? "MODE: TILT" : "MODE: TOUCH"; }

    void center() {
        synchronized (this) { if (qCur != null) qRef = qCur.clone(); angleDeg = 0f; lastRawDeg = 0f; spikeStreak = 0; }
        touchAngleDeg = 0f;
    }

    // ---------------- settings + calibration ----------------
    String biasText() {
        return String.format(Locale.US, "bias  x:%+.4f  y:%+.4f  z:%+.4f rad/s   |ω−bias|: %.3f (still < %.2f)",
                gyroBias[0], gyroBias[1], gyroBias[2], gyroMagSmooth, stillThreshold);
    }

    void showSettings() {
        View root = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null);
        dlgBiasText = root.findViewById(R.id.biasText);
        dlgStillValue = root.findViewById(R.id.stillValue);
        dlgProgress = root.findViewById(R.id.calibProgress);
        dlgCalibBtn = root.findViewById(R.id.btnCalibrate);
        Switch sw = root.findViewById(R.id.switchDriftGuard);
        Switch tiltSw = root.findViewById(R.id.switchTiltInvert);
        Switch hardSw = root.findViewById(R.id.switchHardness);
        SeekBar seek = root.findViewById(R.id.seekStill);
        SeekBar wheelYSeek = root.findViewById(R.id.seekWheelY);
        TextView wheelYValue = root.findViewById(R.id.wheelYValue);
        SeekBar wheelSizeSeek = root.findViewById(R.id.seekWheelSize);
        TextView wheelSizeValue = root.findViewById(R.id.wheelSizeValue);
        sw.setChecked(driftGuard);
        tiltSw.setChecked(tiltInvert);
        hardSw.setChecked(autoHardness);
        wheelYSeek.setProgress(Math.round(wheelCenterY * 100));
        wheelYValue.setText(Math.round(wheelCenterY * 100) + "%");
        wheelSizeSeek.setProgress(Math.round(wheelSize * 100));
        wheelSizeValue.setText(Math.round(wheelSize * 100) + "%");
        seek.setProgress(Math.round(stillThreshold * 1000));
        dlgStillValue.setText(String.format(Locale.US, "%.2f rad/s", stillThreshold));
        dlgBiasText.setText(biasText());

        AlertDialog dlg = new AlertDialog.Builder(this).setView(root).create();
        sw.setOnCheckedChangeListener((b, on) -> {
            driftGuard = on;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("driftGuard", on).apply();
        });
        tiltSw.setOnCheckedChangeListener((b, on) -> {
            tiltInvert = on;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("tiltInvert", on).apply();
            center(); // re-zero so flipping direction doesn't jump
        });
        hardSw.setOnCheckedChangeListener((b, on) -> {
            autoHardness = on;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("autoHardness", on).apply();
        });
        wheelYSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int pr, boolean fromUser) {
                wheelCenterY = pr / 100f;
                wheelView.centerYFrac = wheelCenterY;
                wheelView.postInvalidate();
                wheelYValue.setText(pr + "%");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat("wheelCenterY", wheelCenterY).apply();
            }
        });
        wheelSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int pr, boolean fromUser) {
                wheelSize = pr / 100f;
                wheelView.sizeFrac = wheelSize;
                wheelView.postInvalidate();
                wheelSizeValue.setText(pr + "%");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat("wheelSize", wheelSize).apply();
            }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int pr, boolean fromUser) {
                stillThreshold = pr / 1000f;
                dlgStillValue.setText(String.format(Locale.US, "%.2f rad/s", stillThreshold));
                if (dlgBiasText != null) dlgBiasText.setText(biasText());
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat("stillThresh", stillThreshold).apply();
            }
        });
        dlgCalibBtn.setOnClickListener(v -> startCalibration());
        root.findViewById(R.id.btnClose).setOnClickListener(v -> dlg.dismiss());
        root.findViewById(R.id.btnReset).setOnClickListener(v -> {
            calibrating = false;
            btn.put("dip", false);
            btn.put("lights", false);
            ((Button) findViewById(R.id.btnLights)).setSelected(false);
            ((Button) findViewById(R.id.btnDipper)).setSelected(false);
            gyroBias[0] = gyroBias[1] = gyroBias[2] = 0f;
            driftGuard = true; stillThreshold = 0.08f; wheelMode = true;
            autoHardness = true; wheelCenterY = 1.02f; wheelView.centerYFrac = wheelCenterY;
            wheelSize = 0.55f; wheelView.sizeFrac = wheelSize; wheelView.postInvalidate();
            targetIp = "127.0.0.1"; manualIp = false; throttle = brake = 0f;
            if (autoStatus != null) autoStatus.setText("AUTO · searching…");
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply();
            sw.setChecked(true); tiltSw.setChecked(true); tiltInvert = true; seek.setProgress(80);
            hardSw.setChecked(true); wheelYSeek.setProgress(102); wheelYValue.setText("102%");
            wheelSizeSeek.setProgress(55); wheelSizeValue.setText("55%");
            throttle = brake = 0f;
            ipEdit.setText(targetIp);
            if (dlgBiasText != null) dlgBiasText.setText(biasText());
            center();
            buzz(60);
        });
        dlg.setOnDismissListener(d -> { dlgBiasText = null; dlgProgress = null; dlgCalibBtn = null; calibrating = false; });
        dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dlg.show();
        // landscape phones are short: cap dialog at 92% x 85% of screen (content scrolls)
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            w.setLayout((int) (dm.widthPixels * 0.92), (int) (dm.heightPixels * 0.85));
        }
    }

    void startCalibration() {
        calibrating = true;
        calibStartMs = SystemClock.elapsedRealtime();
        calibSum[0] = calibSum[1] = calibSum[2] = 0;
        calibCount = 0;
        if (dlgCalibBtn != null) dlgCalibBtn.setText("CALIBRATING… KEEP PHONE PERFECTLY STILL");
        if (dlgProgress != null) dlgProgress.setProgress(0);
        buzz(40);
    }

    void onGyroSample(float x, float y, float z) {
        rawGyro[0] = x; rawGyro[1] = y; rawGyro[2] = z;
        float cx = x - gyroBias[0], cy = y - gyroBias[1], cz = z - gyroBias[2];
        float mag = (float) Math.sqrt(cx*cx + cy*cy + cz*cz);
        gyroMagSmooth += 0.15f * (mag - gyroMagSmooth);

        long now = SystemClock.elapsedRealtime();
        if (calibrating) {
            // moved too much? restart the 3s window instead of learning garbage
            if (mag > 0.35f) {
                calibStartMs = now; calibSum[0] = calibSum[1] = calibSum[2] = 0; calibCount = 0;
                if (dlgCalibBtn != null) dlgCalibBtn.setText("MOVED — KEEP STILL…");
            } else {
                calibSum[0] += x; calibSum[1] += y; calibSum[2] += z; calibCount++;
            }
            long elapsed = now - calibStartMs;
            if (dlgProgress != null) dlgProgress.setProgress((int) Math.min(100, elapsed * 100 / CALIB_MS));
            if (elapsed >= CALIB_MS && calibCount > 20) {
                gyroBias[0] = (float) (calibSum[0] / calibCount);
                gyroBias[1] = (float) (calibSum[1] / calibCount);
                gyroBias[2] = (float) (calibSum[2] / calibCount);
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putFloat("biasX", gyroBias[0]).putFloat("biasY", gyroBias[1]).putFloat("biasZ", gyroBias[2]).apply();
                calibrating = false;
                center(); // zero steering against the now-stable phone
                if (dlgCalibBtn != null) dlgCalibBtn.setText("✓ CALIBRATED — BIAS SAVED");
                buzz(150);
            }
        }
        if (dlgBiasText != null) dlgBiasText.setText(biasText());
    }

    // ---------------- sensors (quaternion math in steering/SteeringMath) ----------------

    /** nlerp qRef toward qCur by small alpha (drift guard slew toward zero). */
    void slewRefTowardCur(float alpha) {
        if (qRef == null || qCur == null) return;
        float dot = 0; for (int i = 0; i < 4; i++) dot += qRef[i] * qCur[i];
        float s = dot < 0 ? -1f : 1f;
        float n = 0;
        for (int i = 0; i < 4; i++) { qRef[i] += alpha * (s * qCur[i] - qRef[i]); n += qRef[i] * qRef[i]; }
        n = (float) Math.sqrt(n); if (n > 1e-9) for (int i = 0; i < 4; i++) qRef[i] /= n;
    }

    void registerSensors() {
        Sensor rv = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (rv == null) rv = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (rv != null) sensorManager.registerListener(this, rv, SensorManager.SENSOR_DELAY_FASTEST);
        else steerReadout.setText("NO SENSOR");
        Sensor gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro != null) sensorManager.registerListener(this, gyro, SensorManager.SENSOR_DELAY_FASTEST);
    }
    void unregisterSensors() { if (sensorManager != null) sensorManager.unregisterListener(this); }
    /** TOUCH mode: gyro fully disabled (no sensors, no deadzone/calibration/drift-guard); ticker drives UI. */
    void applySteerMode() {
        uiHandler.removeCallbacks(touchTicker);
        if (steerMode == 2) {
            unregisterSensors();
            if (resumed) uiHandler.post(touchTicker);
        } else if (resumed) {
            registerSensors();
        }
    }
    void updateDisp(float disp) {
        wheelView.setAngle(disp);
        steerReadout.setText(String.format(Locale.US, "%+.1f°", disp));
        steerReadout.setTextColor(Math.abs(disp) > 40 ? 0xFFEF4444 : 0xFF34D399);
        if (centerAngle != null) {
            centerAngle.setText(String.format(Locale.US, "%+.1f°", disp));
            centerAngle.setTextColor(Math.abs(disp) > 40 ? 0xFFEF4444 : 0xFF34D399);
        }
    }
    void updateStatusUi(long now) {
        if (now - lastUiMs <= 250) return;
        lastUiMs = now;
        if (speedReadout != null) speedReadout.setText(speedKmh + " km/h");
        // status tiers: PAUSED > LIVE (fresh bridge heartbeat) > CONNECTING/SENT > NO LINK
        if (!streaming) {
            linkStatus.setText("[paused]");
            linkStatus.setTextColor(0xFFEF4444);
        } else {
            long age = lastBridgeMsgMs > 0 ? now - lastBridgeMsgMs : Long.MAX_VALUE;
            if (age < 2000) {
                linkStatus.setText("● LIVE " + bridgeMode + " " + (rttEmaMs > 0 ? Math.round(rttEmaMs) + "ms" : packetsSent));
                linkStatus.setTextColor(0xFF34D399);
            } else if (tcpUp) {
                linkStatus.setText("◌ TCP · NO HB");
                linkStatus.setTextColor(0xFFFBBF24);
            } else if (linkOk) {
                linkStatus.setText("◌ SENT · NO REPLY");
                linkStatus.setTextColor(0xFFFBBF24);
            } else {
                linkStatus.setText("○ NO LINK");
                linkStatus.setTextColor(0xFFEF4444);
            }
        }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (steerMode == 2) return; // TOUCH mode: gyro disabled, ignore sensor events entirely
        if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            onGyroSample(e.values[0], e.values[1], e.values[2]);
            return;
        }
        float[] q = SteeringMath.quatFromRotationVector(e.values);
        float a;
        long now = SystemClock.elapsedRealtime();
        synchronized (this) {
            qCur = q;
            if (qRef == null) qRef = q.clone();
            // drift guard: phone genuinely still for a while -> creep the reference to current pose
            boolean still = gyroMagSmooth < stillThreshold;
            if (still) { if (stillSinceMs < 0) stillSinceMs = now; } else stillSinceMs = -1;
            if (driftGuard && !calibrating && still && stillSinceMs > 0 && now - stillSinceMs > STILL_HOLD_MS) {
                slewRefTowardCur(0.008f);
            }
            float roll = SteeringMath.rollX(SteeringMath.qMul(q, SteeringMath.qConj(qRef)));
            float raw = SteeringMath.wrap180(steerMode == 0 ? SteeringMath.yawZ(SteeringMath.qMul(q, SteeringMath.qConj(qRef))) : (tiltInvert ? -roll : roll));
            // spike rejection: magnetic/fusion jumps show as huge one-sample leaps; hold last good angle.
            float jump = Math.abs(SteeringMath.wrap180(raw - lastRawDeg));
            if (jump > 45f && spikeStreak < 10) {
                spikeStreak++;
                a = angleDeg;
            } else {
                spikeStreak = 0;
                lastRawDeg = raw;
                float stepped = angleDeg + SMOOTH * (raw - angleDeg);
                float delta = Math.max(-3f, Math.min(3f, stepped - angleDeg)); // max slew per sample
                angleDeg += delta;
                a = angleDeg;
            }
        }
        updateDisp(a);
        updateStatusUi(now);
    }
    @Override public void onAccuracyChanged(Sensor s, int accuracy) {}

    // ---------------- transport ----------------
    String buildJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("v", 2);
            if (steerMode == 2) o.put("mode", "touch"); // bridge skips deadzone/center-offset for touch
            float a; synchronized (this) { a = steerMode == 2 ? touchAngleDeg : angleDeg; }
            o.put("steer", (double) a);
            o.put("thr", (double) throttle);
            o.put("brk", (double) brake);
            o.put("ts", SystemClock.elapsedRealtime());
            o.put("rtt", Math.round(rttEmaMs));
            JSONObject b = new JSONObject();
            for (Map.Entry<String, Boolean> en : new HashMap<>(btn).entrySet()) b.put(en.getKey(), en.getValue() ? 1 : 0);
            o.put("btn", b);
            return o.toString() + "\n";
        } catch (Exception ex) { return null; }
    }

    void noteBridgeMsg(String line) {
        if (line == null) return;
        line = line.trim();
        if (line.startsWith("HELLO") || line.startsWith("HB")) {
            String[] p = line.split("\\s+");
            if (p.length > 1 && !p[1].equals(bridgeMode)) Log.e("GyroWheel", "bridge msg: " + line);
            if (p.length > 1) bridgeMode = p[1];
            if (p.length > 2) { try { speedKmh = Integer.parseInt(p[2]); } catch (Exception ignored) {} }
            lastBridgeMsgMs = SystemClock.elapsedRealtime();
        } else if (line.startsWith("PONG")) {
            lastBridgeMsgMs = SystemClock.elapsedRealtime(); // PONGs prove bridge liveness too
            try {
                long sentAt = Long.parseLong(line.substring(4).trim());
                float sample = SystemClock.elapsedRealtime() - sentAt;
                if (sample >= 0 && sample < 5000) rttEmaMs = rttEmaMs == 0 ? sample : rttEmaMs * 0.8f + sample * 0.2f;
            } catch (Exception ignored) {}
        }
    }
    void startTcpReader(Socket s) {
        Thread t = new Thread(() -> {
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) noteBridgeMsg(line);
                Log.e("GyroWheel", "tcp reader EOF");
            } catch (Exception e) {
                Log.e("GyroWheel", "tcp reader died", e);
            }
            if (currentTcp == s) tcpUp = false; // don't clobber a newer connection
        });
        t.setDaemon(true); t.start();
    }
    void startUdpReader(DatagramSocket s) {
        // one reader per socket instance: after a flush closes the socket, the re-enabled
        // sender creates a fresh socket and must get a fresh reader (guard flag was the bug)
        udpReaderStarted = true;
        Thread t = new Thread(() -> {
            byte[] buf = new byte[128];
            while (true) {
                if (targetIp.startsWith("127.")) { try { Thread.sleep(200); } catch (Exception ignored) {} continue; }
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    s.receive(p);
                    noteBridgeMsg(new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8"));
                } catch (java.net.SocketTimeoutException e) {
                    // loop again; freshness judged by timestamp in UI
                } catch (Exception e) {
                    if (s.isClosed()) break;
                }
            }
        });
        t.setDaemon(true); t.start();
    }

    void startSender() {
        sendThread = new Thread(() -> {
            Socket tcp = null; OutputStream tcpOut = null; DatagramSocket udp = null;
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    if (!streaming) {
                        linkOk = false; tcpUp = false;
                        if (flushRequested) {
                            flushRequested = false;
                            // best-effort flush marker, then close sockets to drop queued/OS-buffered packets
                            try {
                                String fm = "{\"v\":2,\"ctrl\":\"flush\",\"ts\":" + SystemClock.elapsedRealtime() + "}\n";
                                byte[] fd = fm.getBytes("UTF-8");
                                if (tcpOut != null && tcp != null && !tcp.isClosed()) { tcpOut.write(fd); tcpOut.flush(); }
                                else if (udp != null) udp.send(new DatagramPacket(fd, fd.length, InetAddress.getByName(targetIp), PC_PORT));
                            } catch (Exception ignored) {}
                            try { if (tcp != null) tcp.close(); } catch (Exception ignored) {}
                            try { if (udp != null) udp.close(); } catch (Exception ignored) {}
                            tcp = null; tcpOut = null; udp = null;
                            lastBridgeMsgMs = 0;
                        }
                        Thread.sleep(SEND_MS); continue;
                    }
                    String msg = buildJson();
                    if (msg == null) continue;
                    byte[] data = msg.getBytes("UTF-8");
                    if (targetIp.startsWith("127.")) {
                        transport = "TCP";
                        if (tcp == null || tcp.isClosed()) {
                            tcp = new Socket(InetAddress.getByName(targetIp), PC_PORT);
                            tcp.setTcpNoDelay(true); tcpOut = tcp.getOutputStream();
                            tcpUp = true; currentTcp = tcp;
                            startTcpReader(tcp);
                        }
                        tcpOut.write(data); tcpOut.flush();
                    } else {
                        transport = "UDP";
                        if (udp == null) {
                            udp = new DatagramSocket();
                            udp.setSoTimeout(300);
                            startUdpReader(udp);
                        }
                        udp.send(new DatagramPacket(data, data.length, InetAddress.getByName(targetIp), PC_PORT));
                    }
                    linkOk = true; packetsSent++;
                    Thread.sleep(SEND_MS); // pace to ~60 Hz (was missing on success path)
                } catch (Exception ex) {
                    linkOk = false; tcpUp = false;
                    Log.e("GyroWheel", "send failed, reconnecting", ex);
                    try { if (tcp != null) tcp.close(); } catch (Exception ignored) {}
                    tcp = null; tcpOut = null;
                    try { Thread.sleep(300); } catch (Exception ignored) {}
                }
            }
        });
        sendThread.setDaemon(true); sendThread.start();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        applySteerMode(); // TOUCH: sensors stay off, ticker drives UI; WHEEL/TILT: register sensors
    }
    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        uiHandler.removeCallbacks(touchTicker);
        unregisterSensors();
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putFloat("thr", throttle).putFloat("brk", brake).apply();
    }
}
