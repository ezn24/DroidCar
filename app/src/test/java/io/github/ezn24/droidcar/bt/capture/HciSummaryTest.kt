package io.github.ezn24.droidcar.bt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.DeflaterOutputStream

class HciSummaryTest {
    private val carLe = byteArrayOf(0x22, 0x11, 0, 0xB5.toByte(), 0x4C, 0x61)
    private val end = 1_700_000_000_000L // ms

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun dump(
        version: Int,
        vararg packets: Triple<Int, Int, ByteArray>,
    ): String {
        val body = ByteArrayOutputStream()
        DeflaterOutputStream(body).use { out ->
            for ((type, deltaMs, data) in packets) {
                val head = ByteBuffer.allocate(if (version == 1) 7 else 9).order(ByteOrder.LITTLE_ENDIAN)
                head.putShort((data.size + 1).toShort())
                if (version == 2) head.putShort((data.size + 40).toShort())
                head.putInt(deltaMs * 1000).put(type.toByte())
                out.write(head.array() + data)
            }
        }
        val preamble =
            ByteBuffer
                .allocate(9)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put(version.toByte())
                .putLong(end * 1000)
        val text = Base64.getMimeEncoder().encodeToString(preamble.array() + body.toByteArray())
        return "x\n--- BEGIN:BTSNOOP_LOG_SUMMARY (99 bytes in) ---\n$text\n--- END:BTSNOOP_LOG_SUMMARY ---\ny"
    }

    private fun find(text: String) = HciSummary.find(text, now = end + 2_000, zoneOffset = 0L)

    private val linkUp = Triple(0x10, 0, b(0x03, 11, 0, 0x0B, 0) + carLe + b(1, 0))
    private val linkDown = Triple(0x10, 250, b(0x05, 4, 0, 0x0B, 0, 0x13))

    @Test
    fun bothVersionsWithTheirTimes() {
        for (version in 1..2) {
            val capture = HciCapture("61:4C:B5:00:11:22")
            assertTrue(capture.read(find(dump(version, linkUp, linkDown))!!))
            assertEquals(
                listOf(
                    HciCapture.Line(end - 250, "Bluetooth link up, opened by the car"),
                    HciCapture.Line(end, "Bluetooth link down: closed by the car"),
                ),
                capture.lines,
            )
        }
    }

    @Test
    fun localTimeStoredAsUtcIsCorrected() {
        val hour = 3_600_000L
        // New Zealand: the S24's packets were 13 h in the future; America: they would be 5 h old and filtered out
        for (zone in listOf(13 * hour, -5 * hour)) {
            val now = end - zone + 2_000
            assertEquals((end - zone) * 1000, HciSummary.lastPacketMicros(end * 1000, now, zone))
            // A phone that stores UTC as it should
            assertEquals(end * 1000, HciSummary.lastPacketMicros(end * 1000, end + 60_000, zone))
        }
    }

    @Test
    fun nothingUsable() {
        assertNull(find("no such section"))
        assertNull(find("--- BEGIN:BTSNOOP_LOG_SUMMARY (0 bytes in) ---\n--- END:BTSNOOP_LOG_SUMMARY ---"))
        assertNull(find(dump(7, linkUp)))
        assertNull(find("--- BEGIN:BTSNOOP_LOG_SUMMARY ---\nAgAAAAAAAAAAAAAA\n--- END:BTSNOOP_LOG_SUMMARY ---"))
    }
}
