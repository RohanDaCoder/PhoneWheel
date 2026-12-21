package me.rohandacoder.phonewheel.net

import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.locks.LockSupport
import kotlin.math.roundToInt

/** ETS2 telemetry subset synced from the bridge (SimTelemetryETS2 rev5). */
data class TelemetrySnapshot(
    val available: Boolean,
    val flags: Int,
    val fuelL: Float,
    val fuelCap: Float,
    val fuelCons: Float,
    val routeM: Float,
)

/** Mutable drive inputs written by the UI layer, read by [PhoneWheelClient]. No UI types. */
class DriveControls {
    @Volatile var angleDeg: Float = 0f
    @Volatile var throttle: Float = 0f
    @Volatile var brake: Float = 0f
    @Volatile var btnMask: Int = 0
    /** Wired by the client: mark dirty + wake the sender thread. */
    @Volatile var kickAction: (() -> Unit)? = null
    fun kick() { kickAction?.invoke() }
}

/**
 * UDP transport for protocol v3: LAN discovery (beacon 42425), sender
 * (GW3T packets to PC port 42424), reader (HELLO/PONG).
 * Version gate: once the server protocol is known (beacon/HELLO) and does
 * not match [Protocol.PROTOCOL_VERSION], nothing is transmitted.
 */
class PhoneWheelClient(
    private val controls: DriveControls,
    private val maxDegProvider: () -> Float,
    initialIp: String,
    initialManual: Boolean,
    initialStreaming: Boolean,
    private val onAutoIp: (String) -> Unit,
    private val log: (String, Throwable?) -> Unit,
) {
    @Volatile var targetIp: String = initialIp
    @Volatile var manualIp: Boolean = initialManual
    @Volatile var streaming: Boolean = initialStreaming
    @Volatile var resumed: Boolean = false

    @Volatile var linkOk: Boolean = false
    @Volatile var packetsSent: Long = 0
    @Volatile var bridgeMode: String = "-"
    @Volatile var speedKmh: Int = 0
    @Volatile var rttEmaMs: Float = 0f
    @Volatile var recordRtt: Boolean = false
    @Volatile var pongCount: Long = 0
    private val rttLock = Any()
    private val rttRing = ArrayDeque<Pair<Long, Float>>(600)

    /** (elapsedRealtimeMs, rttMs) pairs, oldest first. */
    fun snapshotRttSamples(): List<Pair<Long, Float>> = synchronized(rttLock) { rttRing.toList() }

    fun clearRttSamples() {
        synchronized(rttLock) { rttRing.clear() }
    }

    /** Link/server event sink for the profiler: (type, detail). */
    @Volatile var onEvent: ((String, String) -> Unit)? = null
    @Volatile private var lastServerKey: String = ""
    private fun emitEvent(type: String, detail: String) {
        try { onEvent?.invoke(type, detail) } catch (ignored: Exception) { }
    }
    @Volatile var serverProto: Int? = null
    @Volatile var serverVersion: String? = null
    @Volatile var telAvailable: Boolean = false
    @Volatile var telFlags: Int = 0
    @Volatile var telFuelL: Float = 0f
    @Volatile var telFuelCap: Float = 0f
    @Volatile var telFuelCons: Float = 0f
    @Volatile var telRouteM: Float = 0f

    fun telemetrySnapshot(): TelemetrySnapshot = TelemetrySnapshot(
        available = telAvailable, flags = telFlags,
        fuelL = telFuelL, fuelCap = telFuelCap, fuelCons = telFuelCons, routeM = telRouteM,
    )
    @Volatile var lastBridgeMsgMs: Long = 0

    val incompatible: Boolean
        get() = serverProto != null && serverProto != Protocol.PROTOCOL_VERSION

    @Volatile private var addr: InetAddress? = null
    @Volatile private var addrDirty: Boolean = true
    @Volatile private var dirty: Boolean = true
    @Volatile private var flushPending: Int = 0
    @Volatile private var sendThread: Thread? = null
    private var seq: Int = 0

    init {
        controls.kickAction = {
            dirty = true
            sendThread?.let { LockSupport.unpark(it) }
        }
    }

    fun start() {
        startDiscovery()
        startSender()
    }

    fun updateResumed(v: Boolean) {
        resumed = v
        if (!v) flushPending = 3 else controls.kick()
    }

    fun updateStreaming(v: Boolean) {
        streaming = v
        if (!v) flushPending = 3 else controls.kick()
    }

    fun setManualTarget(ip: String) {
        targetIp = ip
        manualIp = true
        addr = null
        addrDirty = true
        controls.kick()
    }

    /** Forget any target (settings RESET): back to auto-discovery, flush outputs. */
    fun resetTarget() {
        targetIp = ""
        manualIp = false
        addr = null
        addrDirty = true
        flushPending = 3
        controls.kick()
    }

    fun requestFlush() {
        flushPending = 3
        controls.kick()
    }

    private fun noteServer(proto: Int, version: String?) {
        val was = incompatible
        serverProto = proto
        if (version != null) serverVersion = version
        val now = incompatible
        if (now && !was) emitEvent("incompatible_on", "proto=$proto")
        if (!now && was) emitEvent("incompatible_off", "proto=$proto")
    }

    // ---------------- discovery (UDP beacon 42425) ----------------
    private fun startDiscovery() {
        val t = Thread {
            try {
                val sock = DatagramSocket(null)
                sock.use {
                    it.setReuseAddress(true)
                    it.setBroadcast(true)
                    it.setSoTimeout(3000)
                    it.bind(InetSocketAddress(Protocol.BEACON_PORT))
                    val bc = InetAddress.getByName("255.255.255.255")
                    val disc = "DISCOVER".toByteArray(Charsets.UTF_8)
                    it.send(DatagramPacket(disc, disc.size, bc, Protocol.BEACON_PORT))
                    val buf = ByteArray(256)
                    while (!Thread.currentThread().isInterrupted) {
                        try {
                            val p = DatagramPacket(buf, buf.size)
                            it.receive(p)
                            val msg = String(p.data, p.offset, p.length, Charsets.UTF_8).trim()
                            val info = Protocol.parseBeacon(msg) ?: continue
                            noteServer(info.proto, info.version)
                            val src = p.address.hostAddress ?: continue
                            val key = "$src/${info.proto}/${info.version}"
                            if (key != lastServerKey) {
                                lastServerKey = key
                                emitEvent("server_found", "$src proto=${info.proto} v=${info.version ?: "?"}")
                            }
                            if (manualIp || src == targetIp) continue
                            targetIp = src
                            addrDirty = true
                            onAutoIp(src)
                        } catch (e: SocketTimeoutException) {
                            it.send(DatagramPacket(disc, disc.size, bc, Protocol.BEACON_PORT))
                        } catch (e: Exception) {
                            if (it.isClosed) break
                        }
                    }
                }
            } catch (e: Exception) {
                log("discovery failed", e)
            }
        }
        t.isDaemon = true
        t.name = "phonewheel-discovery"
        t.start()
    }

    // ---------------- reader ----------------
    private fun noteBridgeMsg(lineIn: String) {
        val line = lineIn.trim()
        if (line.startsWith("HELLO") || line.startsWith("HB")) {
            val parts = line.split(Regex("\\s+"))
            if (parts.size > 1) bridgeMode = parts[1]
            if (parts.size > 2) parts[2].toIntOrNull()?.let { speedKmh = it }
            val hello = Protocol.parseHello(line)
            if (hello != null) {
                noteServer(hello.proto, hello.version)
                telAvailable = hello.telAvailable
                telFlags = hello.telFlags
                telFuelL = hello.fuelL
                telFuelCap = hello.fuelCap
                telFuelCons = hello.fuelCons
                telRouteM = hello.routeM
            }
            lastBridgeMsgMs = SystemClock.elapsedRealtime()
        } else if (line.startsWith("PONG")) {
            val nowMs = SystemClock.elapsedRealtime()
            lastBridgeMsgMs = nowMs
            pongCount++
            val ts = Protocol.parsePongTs(line) ?: return
            val sample = (nowMs - ts).toFloat()
            if (sample >= 0 && sample < 5000f) {
                rttEmaMs = if (rttEmaMs == 0f) sample else rttEmaMs * 0.8f + sample * 0.2f
                if (recordRtt) {
                    synchronized(rttLock) {
                        if (rttRing.size >= 600) rttRing.removeFirst()
                        rttRing.addLast(nowMs to sample)
                    }
                }
            }
        }
    }

    private fun startReader(udp: DatagramSocket) {
        val t = Thread {
            val b = ByteArray(128)
            while (!udp.isClosed) {
                try {
                    val p = DatagramPacket(b, b.size)
                    udp.receive(p)
                    noteBridgeMsg(String(p.data, p.offset, p.length, Charsets.UTF_8))
                } catch (e: SocketTimeoutException) {
                    // idle tick
                } catch (e: Exception) {
                    if (udp.isClosed) break
                }
            }
        }
        t.isDaemon = true
        t.name = "phonewheel-reader"
        t.start()
    }

    // ---------------- sender ----------------
    private fun clamp(v: Float, lo: Float, hi: Float) = if (v < lo) lo else minOf(v, hi)

    private fun packSend(udp: DatagramSocket, flush: Boolean) {
        val maxDeg = maxDegProvider().coerceAtLeast(1f)
        val bytes = Protocol.encodePacket(
            seq = seq++,
            tsMs = SystemClock.elapsedRealtime(),
            steer = clamp(controls.angleDeg / maxDeg, -1f, 1f),
            thr = controls.throttle,
            brk = controls.brake,
            btn = controls.btnMask,
            rttMs = rttEmaMs.roundToInt(),
            flush = flush,
        )
        val a = addr ?: return
        udp.send(DatagramPacket(bytes, bytes.size, a, Protocol.PC_PORT))
    }

    private fun startSender() {
        val t = Thread {
            var udp: DatagramSocket? = null
            var lastSend = 0L
            var lastLinkOk = false
            while (!Thread.currentThread().isInterrupted) {
                try {
                    if (udp == null) {
                        udp = DatagramSocket()
                        udp.setSoTimeout(500)
                        startReader(udp)
                    }
                    if (addrDirty || addr == null) {
                        addrDirty = false
                        val ip = targetIp
                        addr = if (ip.isEmpty()) null else InetAddress.getByName(ip)
                    }
                    val now = SystemClock.elapsedRealtime()
                    // Version gate: a known-mismatched server receives nothing.
                    if (addr != null && !incompatible && flushPending > 0) {
                        packSend(udp, flush = true)
                        flushPending--
                        lastSend = now
                    } else if (addr != null && !incompatible && resumed && streaming &&
                        (dirty || now - lastSend >= 50L)
                    ) {
                        dirty = false
                        packSend(udp, flush = false)
                        lastSend = now
                        linkOk = true
                        packetsSent++
                    }
                    LockSupport.parkNanos(20_000_000L) // wake on kick or <=20 ms
                } catch (e: Exception) {
                    linkOk = false
                    log("send failed", e)
                    try { Thread.sleep(300) } catch (_: InterruptedException) { }
                }
                if (linkOk != lastLinkOk) {
                    lastLinkOk = linkOk
                    emitEvent(if (linkOk) "link_up" else "link_lost", "")
                }
            }
        }
        t.isDaemon = true
        t.name = "phonewheel-sender"
        t.start()
        sendThread = t
    }

    companion object {
        /** Acquire a multicast lock so beacon broadcasts are delivered. Best effort. */
        fun acquireMulticastLock(wm: WifiManager?) {
            try {
                if (wm != null) {
                    val ml = wm.createMulticastLock("phonewheel-disc")
                    ml.setReferenceCounted(false)
                    ml.acquire()
                }
            } catch (ignored: Exception) {
                Log.d("PhoneWheel", "multicast lock unavailable", ignored)
            }
        }
    }
}
