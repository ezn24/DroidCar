package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RfcommChannelScanTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun echoedMarkerIsIap2() {
        assertTrue(RfcommChannelScan.looksLikeIap2(RfcommChannelScan.DETECT))
        assertTrue(RfcommChannelScan.looksLikeIap2(bytes(0x00, 0xFF, 0x55, 0x02, 0x00, 0xEE, 0x10)))
    }

    @Test
    fun linkPacketIsIap2() {
        assertTrue(RfcommChannelScan.looksLikeIap2(bytes(0xFF, 0x5A, 0x00, 0x1A, 0x80)))
    }

    @Test
    fun handsFreeAndPartialMarkerAreNot() {
        assertFalse(RfcommChannelScan.looksLikeIap2("\r\nAT+BRSF=63\r".toByteArray()))
        assertFalse(RfcommChannelScan.looksLikeIap2(bytes(0xFF, 0x55, 0x02)))
        assertFalse(RfcommChannelScan.looksLikeIap2(ByteArray(0)))
    }

    @Test
    fun lengthLimitsTheScan() {
        val buf = ByteArray(64)
        RfcommChannelScan.DETECT.copyInto(buf)
        assertFalse(RfcommChannelScan.looksLikeIap2(buf, 4))
        assertTrue(RfcommChannelScan.looksLikeIap2(buf, 6))
    }

    @Test
    fun rememberedChannelGoesFirst() {
        val order = RfcommChannelScan.order(7)
        assertEquals(7, order.first())
        assertEquals(30, order.size)
        assertEquals((1..30).toSet(), order.toSet())
        assertEquals((1..30).toList(), RfcommChannelScan.order(null))
        assertEquals((1..30).toList(), RfcommChannelScan.order(99))
    }
}
