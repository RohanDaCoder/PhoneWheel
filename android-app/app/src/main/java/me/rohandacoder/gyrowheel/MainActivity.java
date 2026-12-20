package me.rohandacoder.gyrowheel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Vibrator;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

import me.rohandacoder.gyrowheel.ui.SteeringView;

/**
 * ETS2 Touch Wheel — touch-only, WiFi-LAN UDP, binary "GW1T" -> C bridge -> vJoy.
 * Wire: "GW1T" u32 seq | i64 ts_ms | f32 steer[-1,1] thr brk | u32 btn | u16 rtt | u8 flags | u8 pad (36 B)
 */
public class MainActivity extends Activity {
    static final int PC_PORT = 42424, BEACON_PORT = 42425, PKT_LEN = 36;
    static final long KEEPALIVE_MS = 50;
    static final float LIMIT_DEG = 90f;                 // mechanical stop
    static final String PREFS = "gyrowheel";
    static final byte[] MAGIC = {'G', 'W', '1', 'T'};
    static final float[] GAIN = {1.20f, 1.00f, 0.72f};  // LOOSE / NORMAL / HEAVY
    static final String[] GAIN_LBL = {"LOOSE", "NORMAL", "HEAVY"};

    // button bits — bridge order: il ir hz horn lights dip cam1 cam2 cam3 hb f5
    static final int B_IL = 1, B_IR = 1 << 1, B_HZ = 1 << 2, B_HORN = 1 << 3, B_LIGHTS = 1 << 4,
            B_DIP = 1 << 5, B_CAM1 = 1 << 6, B_CAM2 = 1 << 7, B_CAM3 = 1 << 8, B_HB = 1 << 9, B_F5 = 1 << 10;

    // ---- shared state (UI writes, sender reads) ----
    volatile float touchAngleDeg, throttle, brake;
    volatile int btnMask;
    volatile boolean touchActive, streaming = true, resumed, linkOk, dirty, addrDirty;
    volatile int flushPending;
    volatile String targetIp = "";
    volatile InetAddress addr;
    volatile long packetsSent, lastBridgeMsgMs;
    volatile String bridgeMode = "-";
    volatile float rttEma;
    volatile int speedKmh;
    volatile float maxDeg = 60f;                        // full-lock angle
    volatile int gainIdx = 1;
    volatile Thread sendThread;
    int touchPointerId = -1;
    float touchStartPointerDeg;
    boolean manualIp, autoHardness = true;
    float wheelCenterY = 1.02f, wheelSize = 0.55f;

    // ---- sender-only (no sync needed) ----
    final ByteBuffer buf = ByteBuffer.allocate(PKT_LEN).order(ByteOrder.LITTLE_ENDIAN);
    final DatagramPacket pkt = new DatagramPacket(buf.array(), PKT_LEN);
    int seq;

    final Handler ui = new Handler(Looper.getMainLooper());
    long lastTick, lastReadout, lastUiMs;
    TextView steerReadout, linkStatus, centerAngle, speedReadout, autoStatus;
    SteeringView wheelView;
    EditText ipEdit;
    Button modeBtn, streamBtn;
    WifiManager.WifiLock wifiLock;

    final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            long now = SystemClock.elapsedRealtime();
            float dt = Math.max(1f, now - lastTick); lastTick = now;
            if (!touchActive && touchAngleDeg != 0f) {
                touchAngleDeg *= (float) Math.pow(speedSpring(), dt / 16.667f); // dt-correct spring
                if (Math.abs(touchAngleDeg) < 0.05f) touchAngleDeg = 0f;
                kick();
            }
            wheelView.active = touchActive;
            wheelView.setAngle(touchAngleDeg);
            if (now - lastReadout > 100) { lastReadout = now; updateDisp(touchAngleDeg); }
            if (now - lastUiMs > 250) updateStatusUi(now);
            ui.postDelayed(this, 16);
        }
    };

    float speedFrac() { if (!autoHardness) return 0f; float f = speedKmh / 80f; return f < 0 ? 0 : Math.min(f, 1); }
    float touchGain() { return 0.90f * (1f - 0.74f * speedFrac()) * GAIN[gainIdx]; }
    float speedSpring() { return 0.88f - 0.18f * speedFrac(); }
    static float clamp(float v, float lo, float hi) { return v < lo ? lo : Math.min(v, hi); }
    static float wrap180(float a) { while (a > 180) a -= 360; while (a < -180) a += 360; return a; }
    SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }
    void kick() { dirty = true; Thread t = sendThread; if (t != null) LockSupport.unpark(t); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);

        SharedPreferences p = prefs();
        targetIp = p.getString("ip", ""); manualIp = p.getBoolean("manualIp", false);
        streaming = p.getBoolean("streaming", true);
        autoHardness = p.getBoolean("autoHardness", true);
        wheelCenterY = p.getFloat("wheelCenterY", 1.02f); wheelSize = p.getFloat("wheelSize", 0.55f);
        maxDeg = p.getFloat("maxDeg", 60f); gainIdx = p.getInt("gainIdx", 1);

        steerReadout = findViewById(R.id.steerReadout); linkStatus = findViewById(R.id.linkStatus);
        centerAngle = findViewById(R.id.centerAngle); speedReadout = findViewById(R.id.speedReadout);
        autoStatus = findViewById(R.id.autoStatus); ipEdit = findViewById(R.id.ipEdit);
        wheelView = findViewById(R.id.wheelView);
        wheelView.centerYFrac = wheelCenterY; wheelView.sizeFrac = wheelSize;
        ipEdit.setText(targetIp);
        autoStatus.setText(manualIp ? "MANUAL" : "AUTO · searching…");

        bindMomentary(R.id.btnIndL, B_IL); bindMomentary(R.id.btnIndR, B_IR); bindMomentary(R.id.btnHazard, B_HZ);
        bindPedal(R.id.btnThrottle, true); bindPedal(R.id.btnBrake, false);
        bindMomentary(R.id.btnLights, B_LIGHTS); bindMomentary(R.id.btnDipper, B_DIP);
        bindMomentary(R.id.btnHorn, B_HORN); bindMomentary(R.id.btnHandbrake, B_HB);
        bindMomentary(R.id.btnCam1, B_CAM1); bindMomentary(R.id.btnCam2, B_CAM2); bindMomentary(R.id.btnCam3, B_CAM3);
        bindMomentary(R.id.btnF5, B_F5);

        modeBtn = findViewById(R.id.btnMode);
        modeBtn.setText("GAIN: " + GAIN_LBL[gainIdx]);
        modeBtn.setOnClickListener(v -> {
            tap(v); gainIdx = (gainIdx + 1) % 3;
            modeBtn.setText("GAIN: " + GAIN_LBL[gainIdx]);
            prefs().edit().putInt("gainIdx", gainIdx).apply();
        });

        wheelView.setOnTouchListener((v, e) -> {
            float cx = v.getWidth() / 2f, cy = v.getHeight() * wheelCenterY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.requestUnbufferedDispatch(e);                 // un-batch MOVE events from vsync
                    touchActive = true; touchPointerId = e.getPointerId(e.getActionIndex());
                    touchStartPointerDeg = (float) Math.toDegrees(Math.atan2(e.getY() - cy, e.getX() - cx));
                    tap(v); kick(); return true;
                case MotionEvent.ACTION_MOVE: {
                    int i = e.findPointerIndex(touchPointerId); if (i < 0) return true;
                    float cur = (float) Math.toDegrees(Math.atan2(e.getY(i) - cy, e.getX(i) - cx));
                    float step = wrap180(cur - touchStartPointerDeg);
                    touchStartPointerDeg = cur;
                    touchAngleDeg = clamp(touchAngleDeg + step * touchGain(), -LIMIT_DEG, LIMIT_DEG);
                    kick(); return true;
                }
                case MotionEvent.ACTION_POINTER_UP:
                    if (e.getPointerId(e.getActionIndex()) == touchPointerId) { touchActive = false; touchPointerId = -1; kick(); }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    touchActive = false; touchPointerId = -1; kick(); return true;
            }
            return false;
        });

        streamBtn = findViewById(R.id.btnStream);
        streamBtn.setSelected(streaming);
        streamBtn.setOnClickListener(v -> {
            tap(v); streaming = !streaming; streamBtn.setSelected(streaming);
            prefs().edit().putBoolean("streaming", streaming).apply();
            if (!streaming) flushPending = 3; else kick();
        });
        findViewById(R.id.btnCenter).setOnClickListener(v -> { tap(v); touchAngleDeg = 0f; kick(); });
        findViewById(R.id.btnSettings).setOnClickListener(v -> { tap(v); showSettings(); });
        ipEdit.setOnEditorActionListener((v, a, e) -> { saveIp(); return true; });
        ipEdit.setOnFocusChangeListener((v, has) -> { if (!has) saveIp(); });

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifiLock = wm.createWifiLock(Build.VERSION.SDK_INT >= 29
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "gyrowheel");
            wifiLock.setReferenceCounted(false);
        }
        startDiscovery();
        startSender();
    }

    void saveIp() {
        String t = ipEdit.getText().toString().trim();
        if (!t.isEmpty()) {
            targetIp = t; manualIp = true; addr = null; addrDirty = true;
            autoStatus.setText("MANUAL");
            prefs().edit().putString("ip", t).putBoolean("manualIp", true).apply();
            kick();
        }
        ipEdit.clearFocus();
    }

    void tap(View v) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }
    void buzz(long ms) { try { Vibrator vb = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE); if (vb != null && vb.hasVibrator()) vb.vibrate(ms); } catch (Exception ignored) {} }

    void bindPedal(int id, boolean isThr) {
        Button b = findViewById(id);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { if (isThr) throttle = 1f; else brake = 1f; b.setSelected(true); tap(v); kick(); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { if (isThr) throttle = 0f; else brake = 0f; b.setSelected(false); kick(); }
            return false;
        });
    }
    void bindMomentary(int id, int bit) {
        Button b = findViewById(id);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { btnMask |= bit; b.setSelected(true); tap(v); kick(); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { btnMask &= ~bit; b.setSelected(false); kick(); }
            return false;
        });
    }

    // ---------------- UI ----------------
    void updateDisp(float a) {
        int col = Math.abs(a) > 40 ? 0xFFEF4444 : 0xFF34D399;
        String s = String.format(Locale.US, "%+.1f°", a);
        steerReadout.setText(s); steerReadout.setTextColor(col);
        if (centerAngle != null) { centerAngle.setText(s); centerAngle.setTextColor(col); }
    }
    void updateStatusUi(long now) {
        lastUiMs = now;
        speedReadout.setText(speedKmh + " km/h");
        if (!streaming) { linkStatus.setText("[paused]"); linkStatus.setTextColor(0xFFEF4444); return; }
        long age = lastBridgeMsgMs > 0 ? now - lastBridgeMsgMs : Long.MAX_VALUE;
        if (age < 2000) {
            linkStatus.setText("● LIVE " + bridgeMode + " " + (rttEma > 0 ? Math.round(rttEma) + "ms" : packetsSent));
            linkStatus.setTextColor(0xFF34D399);
        } else if (linkOk) { linkStatus.setText("◌ SENT · NO REPLY"); linkStatus.setTextColor(0xFFFBBF24); }
        else { linkStatus.setText("○ NO LINK"); linkStatus.setTextColor(0xFFEF4444); }
    }

    void immersive() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }
    @Override public void onWindowFocusChanged(boolean has) { super.onWindowFocusChanged(has); if (has) immersive(); }

    // ---------------- settings (built in code; dialog_settings.xml no longer used) ----------------
    interface OnVal { void accept(int v); }
    int dp(float d) { return (int) (d * getResources().getDisplayMetrics().density); }

    void addSeek(LinearLayout root, String title, int min, int max, int cur, String unit, OnVal cb) {
        TextView tv = new TextView(this); tv.setTextColor(0xFFB7C3D0); tv.setTextSize(13);
        tv.setText(title + "  " + cur + unit);
        SeekBar sb = new SeekBar(this); sb.setMax(max - min); sb.setProgress(cur - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int pr, boolean u) { int v = min + pr; tv.setText(title + "  " + v + unit); cb.accept(v); }
            public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(tv); root.addView(sb);
    }
    void addSwitch(LinearLayout root, String title, boolean on, CompoundButton.OnCheckedChangeListener l) {
        Switch sw = new Switch(this); sw.setText(title); sw.setTextColor(0xFFE6EDF3); sw.setTextSize(14);
        sw.setChecked(on); sw.setOnCheckedChangeListener(l); root.addView(sw);
    }

    void showSettings() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF121821); box.setPadding(dp(20), dp(18), dp(20), dp(14));
        TextView head = new TextView(this); head.setText("SETTINGS"); head.setTextColor(0xFF34D399);
        head.setTextSize(16); head.setPadding(0, 0, 0, dp(12)); box.addView(head);

        addSwitch(box, "Speed-sensitive hardness", autoHardness, (b, on) -> {
            autoHardness = on; prefs().edit().putBoolean("autoHardness", on).apply();
        });
        addSeek(box, "Full-lock angle", 30, 90, Math.round(maxDeg), "°", v -> {
            maxDeg = v; prefs().edit().putFloat("maxDeg", v).apply();
        });
        addSeek(box, "Wheel center Y", 80, 130, Math.round(wheelCenterY * 100), "%", v -> {
            wheelCenterY = v / 100f; wheelView.centerYFrac = wheelCenterY; wheelView.postInvalidate();
            prefs().edit().putFloat("wheelCenterY", wheelCenterY).apply();
        });
        addSeek(box, "Wheel size", 35, 80, Math.round(wheelSize * 100), "%", v -> {
            wheelSize = v / 100f; wheelView.sizeFrac = wheelSize; wheelView.postInvalidate();
            prefs().edit().putFloat("wheelSize", wheelSize).apply();
        });

        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(16), 0, 0);
        Button reset = new Button(this); reset.setText("RESET"); reset.setTextColor(0xFFEF4444);
        Button close = new Button(this); close.setText("CLOSE"); close.setTextColor(0xFFE6EDF3);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(reset, lp); row.addView(close, lp); box.addView(row);

        ScrollView sc = new ScrollView(this); sc.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this).setView(sc).create();
        reset.setOnClickListener(v -> { resetAll(); dlg.dismiss(); });
        close.setOnClickListener(v -> dlg.dismiss());
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF121821));
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            w.setLayout((int) (dm.widthPixels * 0.92), (int) (dm.heightPixels * 0.85));
        }
    }

    void resetAll() {
        prefs().edit().clear().apply();
        autoHardness = true; wheelCenterY = 1.02f; wheelSize = 0.55f; maxDeg = 60f; gainIdx = 1;
        wheelView.centerYFrac = wheelCenterY; wheelView.sizeFrac = wheelSize; wheelView.postInvalidate();
        modeBtn.setText("GAIN: " + GAIN_LBL[gainIdx]);
        targetIp = ""; manualIp = false; addr = null; addrDirty = true;
        throttle = brake = 0f; btnMask = 0; touchAngleDeg = 0f; flushPending = 3;
        autoStatus.setText("AUTO · searching…"); ipEdit.setText("");
        for (int id : new int[]{R.id.btnIndL, R.id.btnIndR, R.id.btnHazard, R.id.btnLights, R.id.btnDipper,
                R.id.btnHorn, R.id.btnHandbrake, R.id.btnCam1, R.id.btnCam2, R.id.btnCam3, R.id.btnF5,
                R.id.btnThrottle, R.id.btnBrake}) findViewById(id).setSelected(false);
        buzz(60);
    }

    // ---------------- discovery (UDP beacon 42425) ----------------
    void startDiscovery() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { WifiManager.MulticastLock ml = wm.createMulticastLock("gyrowheel-disc"); ml.setReferenceCounted(false); ml.acquire(); }
        } catch (Exception ignored) {}
        Thread t = new Thread(() -> {
            try (DatagramSocket sock = new DatagramSocket(null)) {
                sock.setReuseAddress(true); sock.setBroadcast(true); sock.setSoTimeout(3000);
                sock.bind(new InetSocketAddress(BEACON_PORT));
                byte[] disc = "DISCOVER".getBytes("UTF-8");
                byte[] buf = new byte[256];
                InetAddress bc = InetAddress.getByName("255.255.255.255");
                sock.send(new DatagramPacket(disc, disc.length, bc, BEACON_PORT));
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        sock.receive(p);
                        String msg = new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8").trim();
                        if (!msg.startsWith("GYROWHEEL_BRIDGE")) continue;
                        String src = p.getAddress().getHostAddress();
                        if (manualIp || src.equals(targetIp)) {
                            if (!manualIp) runOnUiThread(() -> autoStatus.setText("AUTO · " + src));
                            continue;
                        }
                        targetIp = src; addrDirty = true;
                        prefs().edit().putString("ip", src).putBoolean("manualIp", false).apply();
                        runOnUiThread(() -> { ipEdit.setText(src); autoStatus.setText("AUTO · " + src); });
                    } catch (java.net.SocketTimeoutException e) {
                        sock.send(new DatagramPacket(disc, disc.length, bc, BEACON_PORT));
                    } catch (Exception e) { if (sock.isClosed()) break; }
                }
            } catch (Exception e) { Log.e("GyroWheel", "discovery failed", e); }
        });
        t.setDaemon(true); t.start();
    }

    // ---------------- transport (single sender + reader) ----------------
    void noteBridgeMsg(String line) {
        line = line.trim();
        if (line.startsWith("HELLO") || line.startsWith("HB")) {
            String[] p = line.split("\\s+");
            if (p.length > 1) bridgeMode = p[1];
            if (p.length > 2) try { speedKmh = Integer.parseInt(p[2]); } catch (Exception ignored) {}
            lastBridgeMsgMs = SystemClock.elapsedRealtime();
        } else if (line.startsWith("PONG")) {
            lastBridgeMsgMs = SystemClock.elapsedRealtime();
            try {
                float sample = SystemClock.elapsedRealtime() - Long.parseLong(line.substring(5).trim());
                if (sample >= 0 && sample < 5000) rttEma = rttEma == 0 ? sample : rttEma * 0.8f + sample * 0.2f;
            } catch (Exception ignored) {}
        }
    }

    void startReader(DatagramSocket udp) {
        Thread t = new Thread(() -> {
            byte[] b = new byte[128];
            while (!udp.isClosed()) {
                try {
                    DatagramPacket p = new DatagramPacket(b, b.length);
                    udp.receive(p);
                    noteBridgeMsg(new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8"));
                } catch (java.net.SocketTimeoutException ignored) {
                } catch (Exception e) { if (udp.isClosed()) break; }
            }
        });
        t.setDaemon(true); t.start();
    }

    void packSend(DatagramSocket udp, boolean flush) throws Exception {
        buf.clear();
        buf.put(MAGIC).putInt(seq++).putLong(SystemClock.elapsedRealtime());
        buf.putFloat(flush ? 0f : clamp(touchAngleDeg / maxDeg, -1f, 1f));
        buf.putFloat(flush ? 0f : throttle).putFloat(flush ? 0f : brake);
        buf.putInt(flush ? 0 : btnMask);
        buf.putShort((short) Math.min(65535, Math.round(rttEma)));
        buf.put((byte) (flush ? 1 : 0)).put((byte) 0);
        pkt.setAddress(addr); pkt.setPort(PC_PORT); pkt.setLength(PKT_LEN);
        udp.send(pkt);
    }

    void startSender() {
        Thread t = new Thread(() -> {
            DatagramSocket udp = null; long lastSend = 0;
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    if (udp == null) { udp = new DatagramSocket(); udp.setSoTimeout(500); startReader(udp); }
                    if (addrDirty || addr == null) {
                        addrDirty = false; String ip = targetIp;
                        addr = ip.isEmpty() ? null : InetAddress.getByName(ip);
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (addr != null && flushPending > 0) {
                        packSend(udp, true); flushPending--; lastSend = now;
                    } else if (addr != null && resumed && streaming && (dirty || now - lastSend >= KEEPALIVE_MS)) {
                        dirty = false; packSend(udp, false); lastSend = now; linkOk = true; packetsSent++;
                    }
                    LockSupport.parkNanos(20_000_000L); // wake on kick or ≤20 ms
                } catch (Exception ex) {
                    linkOk = false; Log.e("GyroWheel", "send failed", ex);
                    try { Thread.sleep(300); } catch (Exception ignored) {}
                }
            }
        });
        t.setDaemon(true); t.start(); sendThread = t;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true; immersive();
        if (wifiLock != null) { try { wifiLock.acquire(); } catch (Exception ignored) {} } // latency opt only; never crash onResume
        lastTick = SystemClock.elapsedRealtime();
        ui.removeCallbacks(ticker); ui.post(ticker);
        kick();
    }
    @Override protected void onPause() {
        super.onPause();
        resumed = false; ui.removeCallbacks(ticker);
        flushPending = 3;                       // bridge releases controls immediately
        if (wifiLock != null) { try { if (wifiLock.isHeld()) wifiLock.release(); } catch (Exception ignored) {} }
    }
}