package io.github.ezn24.droidcar.video

import io.github.ezn24.droidcar.airplay.VisibleArea
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** HEVC as an iPhone sends it to the CFMOTO 1000MT-X; values from the capture described in cfraz89/slipstream. */
class IphoneHevcFormTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val captured =
        hex(
            "010160000000b0000000000078f000fcfdf8f800000b03a00001001840010c01ffff016000000300b000000300000300780cc090" +
                "a10001003e420101016000000300b00000030000030078a006420050162033b914862e7f13f0bfa1bf50ffaa08fd5413faaa0afd" +
                "55417faaaa0cfd5554a6e021a02010a2000100074401c072f05b24",
        )

    /** Parameter sets out of a record: 23 bytes, then per array type, u16 count (1), u16 length, data. */
    private fun sets(record: ByteArray): List<ByteArray> {
        var at = 23
        return List(record[22].toInt()) {
            val length = ((record[at + 3].toInt() and 0xFF) shl 8) or (record[at + 4].toInt() and 0xFF)
            record.copyOfRange(at + 5, at + 5 + length).also { at += 5 + length }
        }
    }

    @Test
    fun ourRecordMatchesTheIphonesForItsOwnParameterSets() {
        val (vps, sps, pps) = sets(captured)
        val ours = HevcConfig.record(vps, sps, pps)!!
        assertEquals(captured.size, ours.size)
        // Byte 21: layer count / nesting bits; the rest of the fixed part and the parameter sets must agree. The arrays'
        // "complete" bit follows hvc1 (parameter sets only here).
        assertArrayEquals(captured.copyOfRange(0, 21), ours.copyOfRange(0, 21))
        assertEquals(sets(captured).map { it.toList() }, sets(ours).map { it.toList() })
    }

    @Test
    fun sampleEntryHasTheCapturedLayoutAndLength() {
        val body = HevcConfig.sampleEntryBody(captured, 800, 1280)
        val b = ByteBuffer.wrap(body)
        assertEquals(body.size, b.getInt(0))
        assertEquals(86 + 8 + captured.size + 18, body.size)
        assertEquals("hvc1", String(body, 4, 4, Charsets.US_ASCII))
        assertEquals(0x200, b.getInt(28))
        assertEquals(800, b.getShort(32).toInt())
        assertEquals(1280, b.getShort(34).toInt())
        assertEquals(4, body[50].toInt())
        assertEquals("HEVC", String(body, 51, 4, Charsets.US_ASCII))
        assertEquals(0x18, b.getShort(82).toInt())
        assertEquals("hvcC", String(body, 90, 4, Charsets.US_ASCII))
        assertArrayEquals(hex("00000012636f6c726e636c630001000d0001"), body.copyOfRange(body.size - 18, body.size))
    }

    @Test
    fun headerCarriesFlagsSizeAndVisibleArea() {
        val h = VideoSender.buildIphoneHevcConfigHeader(247, 800, 1280, VisibleArea.Rect(0, 224, 800, 1056))
        val f = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(128, h.size)
        assertEquals(247, f.getInt(0))
        assertArrayEquals(byteArrayOf(0x1E, 0x01), h.copyOfRange(6, 8))
        assertEquals(800f, f.getFloat(16))
        assertEquals(1280f, f.getFloat(20))
        for (at in listOf(32, 48)) {
            assertEquals(listOf(0f, 224f, 800f, 1056f), List(4) { f.getFloat(at + 4 * it) })
        }
    }

    @Test
    fun framesKeepOnlySlices() {
        val start = hex("00000001")
        val idr = hex("2601aabbcc")
        val frame = start + hex("40010c") + start + hex("420101") + start + hex("4401c0") + start + hex("4e0105") + start + idr
        assertArrayEquals(
            hex("00000005") + idr,
            annexBToLengthPrefixed(frame, patchH264Level = false, hevcSlicesOnly = true),
        )
        assertNull(annexBToLengthPrefixed(start + hex("40010c"), patchH264Level = false, hevcSlicesOnly = true))
    }

    @Test
    fun onlyTheKnownHeadUnitGetsTheIphoneVideoForm() {
        assertTrue(HevcConfig.needsIphoneForm("GUANGZHOU CHUANGRUI ELECTRIC PARTS FOR VEHICLE CO.,LTD.", "FA85"))
        assertFalse(HevcConfig.needsIphoneForm("DELPHI", "FA85"))
        assertFalse(HevcConfig.needsIphoneForm(null, null))
    }
}
