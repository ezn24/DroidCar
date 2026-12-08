package io.github.ezn24.droidcar.bt.capture

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

/**
 * The short HCI record inside `dumpsys bluetooth_manager` (`BTSNOOP_LOG_SUMMARY`, also on an S24 with Android 17): the last
 * packets, control messages whole and the rest cut to a few bytes, without any developer option. Base64 of one version byte,
 * the time of the last packet and deflated records that count back from it (format: AOSP `btsnooz.py`, all little endian,
 * times in microseconds). Turned into the btsnoop form [HciCapture] reads. Unit tested.
 */
internal object HciSummary {
    private const val BEGIN = "--- BEGIN:BTSNOOP_LOG_SUMMARY"
    private const val END = "--- END:BTSNOOP_LOG_SUMMARY"
    private const val PREAMBLE = 9

    /**
     * Null = not there, empty or in an unknown form. [now] = when the dump was made, [zoneOffset] = the phone's offset from UTC:
     * Samsung stores local time as if it were UTC (S24 at UTC+13: every packet 13 h in the future, 2026-12-09).
     */
    fun find(
        dump: String,
        now: Long,
        zoneOffset: Long,
    ): InputStream? {
        val begin = dump.indexOf(BEGIN)
        if (begin < 0) return null
        val start = dump.indexOf('\n', begin)
        val end = dump.indexOf(END, begin)
        if (start < 0 || end < start) return null
        return runCatching {
            val raw =
                java.util.Base64
                    .getMimeDecoder()
                    .decode(dump.substring(start, end).trim())
            decode(raw, now, zoneOffset)
        }.getOrNull()
    }

    /** The last packet is moments old when the dump is made: the reading that comes closer to [now] is the right one. */
    internal fun lastPacketMicros(
        stored: Long,
        now: Long,
        zoneOffset: Long,
    ): Long {
        val local = stored - zoneOffset * 1000
        return if (kotlin.math.abs(now * 1000 - local) < kotlin.math.abs(now * 1000 - stored)) local else stored
    }

    private fun decode(
        raw: ByteArray,
        now: Long,
        zoneOffset: Long,
    ): InputStream? {
        if (raw.size <= PREAMBLE) return null
        val version = raw[0].toInt()
        if (version != 1 && version != 2) return null
        val last = lastPacketMicros(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).getLong(1), now, zoneOffset)
        val records = InflaterInputStream(ByteArrayInputStream(raw, PREAMBLE, raw.size - PREAMBLE)).use { it.readBytes() }
        val input = ByteBuffer.wrap(records).order(ByteOrder.LITTLE_ENDIAN)
        val header = if (version == 1) 7 else 9

        class Packet(
            val original: Int,
            val delta: Long,
            val type: Int,
            val data: ByteArray,
        )
        val packets = ArrayList<Packet>()
        while (input.remaining() >= header) {
            val length = input.short.toInt() and 0xffff
            val original = if (version == 1) length else input.short.toInt() and 0xffff
            val delta = input.int.toLong() and 0xffffffffL
            val type = input.get().toInt() and 0xff
            if (length < 1 || input.remaining() < length - 1) break
            packets += Packet(original, delta, type, ByteArray(length - 1).also { input.get(it) })
        }
        var time = last - packets.sumOf { it.delta }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.write("btsnoop\u0000".toByteArray(Charsets.US_ASCII))
            out.writeInt(1)
            out.writeInt(1002)
            for (p in packets) {
                time += p.delta
                val hci = hciType(p.type) ?: continue
                out.writeInt(p.original)
                out.writeInt(p.data.size + 1)
                out.writeInt(if (p.type and 0xf0 == 0x10) 1 else 0)
                out.writeInt(0)
                out.writeLong(time + HciCapture.EPOCH_MICROS)
                out.write(hci)
                out.write(p.data)
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    /** Received are 0x1_, sent 0x2_. */
    private fun hciType(type: Int): Int? =
        when (type) {
            0x20 -> 1
            0x11, 0x21 -> 2
            0x10 -> 4
            else -> null
        }
}
