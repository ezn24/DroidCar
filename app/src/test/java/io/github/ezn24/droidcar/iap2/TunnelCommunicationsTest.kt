package io.github.ezn24.droidcar.iap2

import io.github.ezn24.droidcar.airplay.VirtualIap2Link
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TunnelCommunicationsTest {
    private fun request(vararg ids: Int) = ids.fold(ByteArray(0)) { out, id -> out + Iap2Csm.param(id, ByteArray(0)) }

    @Test
    fun vwAskingForEverythingGetsTheCapturedBytes() {
        // The VW3263 of issue #14 asked for 0-17 without 3, which is exactly what the capture holds
        val ids = (0..17).filter { it != 3 }.toIntArray()
        val reply = StatusReplies.replyTo(0x4157, request(*ids), VirtualIap2Link.MIB3_COMMUNICATIONS_UPDATE_IDLE, null)
        assertArrayEquals(VirtualIap2Link.MIB3_COMMUNICATIONS_UPDATE_IDLE, reply)
    }

    @Test
    fun anOlderStackAskingForFewerGetsOnlyThose() {
        val reply = StatusReplies.replyTo(0x4157, request(0, 1, 2, 4), VirtualIap2Link.MIB3_COMMUNICATIONS_UPDATE_IDLE, null)!!
        val ids = Iap2Csm.parseParams(reply.copyOfRange(6, reply.size)).map { it.id }
        assertEquals(listOf(0, 1, 2, 4), ids)
    }
}
