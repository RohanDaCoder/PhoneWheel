package me.rohandacoder.phonewheel.net

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class BeaconInfo(val port: Int, val mode: String, val proto: Int, val version: String?)
data class HelloInfo(val mode: String, val speedKmh: Int, val proto: Int, val version: String?)

/** Wire protocol v2. Both sides must run PROTOCOL_VERSION; mismatches fail closed. */
object Protocol {
    const val PROTOCOL_VERSION = 2
    const val PC_PORT = 42424
    const val BEACON_PORT = 42425
    const val PKT_LEN = 36
    private val MAGIC = byteArrayOf('G'.code.toByte(), 'W'.code.toByte(), '2'.code.toByte(), 'T'.code.toByte())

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

    /** `HELLO <mode> <speedKmh> <proto> <version>`; missing version => legacy proto 1. */
    fun parseHello(msg: String): HelloInfo? {
        val t = msg.trim().split(Regex("\\s+"))
        if (t.size < 3 || t[0] != "HELLO") return null
        return HelloInfo(
            mode = t[1],
            speedKmh = t[2].toIntOrNull() ?: 0,
            proto = t.getOrNull(3)?.toIntOrNull() ?: 1,
            version = t.getOrNull(4),
        )
    }

    fun parsePongTs(msg: String): Long? {
        val s = msg.trim()
        return if (s.startsWith("PONG")) s.substring(4).trim().toLongOrNull() else null
    }
}
