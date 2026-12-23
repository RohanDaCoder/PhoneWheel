package me.rohandacoder.phonewheel.net

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class BeaconInfo(val port: Int, val mode: String, val proto: Int, val version: String?)
data class HelloInfo(
    val mode: String, val speedKmh: Int, val proto: Int, val version: String?,
    val telAvailable: Boolean = false, val telFlags: Int = 0,
    val fuelL: Float = 0f, val fuelCap: Float = 0f, val fuelCons: Float = 0f, val routeM: Float = 0f,
)

/** Wire protocol v3. Both sides must run PROTOCOL_VERSION; mismatches fail closed. */
object Protocol {
    const val PROTOCOL_VERSION = 3
    const val PC_PORT = 42424
    const val BEACON_PORT = 42425
    const val PKT_LEN = 36
    // Telemetry flags (mirror of the plugin's TF bits; meanings frozen since the rev5 era)
    const val TF_PARK = 1
    const val TF_IL = 2
    const val TF_IR = 4
    const val TF_LIGHT_PARK = 8
    const val TF_LIGHT_LOW = 16
    const val TF_LIGHT_HIGH = 32
    const val TF_WIPER = 64
    const val TF_ENGINE = 128
    const val TF_IL_PHASE = 256
    const val TF_IR_PHASE = 512

    // Button bits (packet btnMask; mirror of the bridge's B_* enum)
    const val B_IL = 1
    const val B_IR = 1 shl 1
    const val B_HZ = 1 shl 2
    const val B_HORN = 1 shl 3
    const val B_LIGHTS = 1 shl 4
    const val B_DIP = 1 shl 5
    const val B_CAM1 = 1 shl 6
    const val B_CAM2 = 1 shl 7
    const val B_CAM3 = 1 shl 8
    const val B_HB = 1 shl 9
    const val B_F5 = 1 shl 10

    /** Display names in bit order (matches the plugin's B_* button bits). */
    val BUTTON_NAMES: List<Pair<String, Int>> = listOf(
        "il" to B_IL, "ir" to B_IR, "hz" to B_HZ, "horn" to B_HORN,
        "lights" to B_LIGHTS, "dip" to B_DIP, "cam1" to B_CAM1, "cam2" to B_CAM2,
        "cam3" to B_CAM3, "hb" to B_HB, "f5" to B_F5,
    )
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'W'.code.toByte(), '3'.code.toByte(), 'T'.code.toByte())

    /** 36 B LE: magic | u32 seq | i64 ts_ms | f32 steer thr brk | u32 btn | u16 rtt | u8 flags | u8 proto */
    fun encodePacket(
        seq: Int, tsMs: Long, steer: Float, thr: Float, brk: Float,
        btn: Int, rttMs: Int, flush: Boolean,
    ): ByteArray {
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

    /** `PHONEWHEEL_BRIDGE <port> <mode> <proto> <version>`; missing version => legacy proto 1. */
    fun parseBeacon(msg: String): BeaconInfo? {
        val t = msg.trim().split(Regex("\\s+"))
        if (t.size < 3 || t[0] != "PHONEWHEEL_BRIDGE") return null
        return BeaconInfo(
            port = t[1].toIntOrNull() ?: PC_PORT,
            mode = t[2],
            proto = t.getOrNull(3)?.toIntOrNull() ?: 1,
            version = t.getOrNull(4),
        )
    }

    /** `HELLO <mode> <speedKmh> <proto> <version> [telAvail telFlags fuelL fuelCap fuelConsL100 routeM]`; missing version => legacy proto 1. */
    fun parseHello(msg: String): HelloInfo? {
        val t = msg.trim().split(Regex("\\s+"))
        if (t.size < 3 || t[0] != "HELLO") return null
        val proto = t.getOrNull(3)?.toIntOrNull() ?: 1
        return HelloInfo(
            mode = t[1],
            speedKmh = t[2].toIntOrNull() ?: 0,
            proto = proto,
            version = t.getOrNull(4),
            telAvailable = t.getOrNull(5)?.toIntOrNull() == 1,
            telFlags = t.getOrNull(6)?.toIntOrNull() ?: 0,
            fuelL = t.getOrNull(7)?.toFloatOrNull() ?: 0f,
            fuelCap = t.getOrNull(8)?.toFloatOrNull() ?: 0f,
            fuelCons = t.getOrNull(9)?.toFloatOrNull() ?: 0f,
            routeM = t.getOrNull(10)?.toFloatOrNull() ?: 0f,
        )
    }

    fun parsePongTs(msg: String): Long? {
        val s = msg.trim()
        return if (s.startsWith("PONG")) s.substring(4).trim().toLongOrNull() else null
    }
}
