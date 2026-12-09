package io.github.ezn24.droidcar.iap2

import io.github.ezn24.droidcar.airplay.VirtualIap2Link
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusRepliesTest {
    private val idle = VirtualIap2Link.MIB3_COMMUNICATIONS_UPDATE_IDLE
    private val battery = StatusReplies.Battery(plugged = true, state = 1, percent = 83)

    private fun ask(vararg ids: Int) = ids.fold(ByteArray(0)) { out, id -> out + Iap2Csm.param(id, ByteArray(0)) }

    private fun reply(
        id: Int,
        request: ByteArray,
    ) = Iap2Csm.Parser().offer(StatusReplies.replyTo(id, request, idle, battery)!!).single()

    @Test
    fun powerAnswersOnlyWhatWasAsked() {
        val all = reply(0xAE00, ask(0, 1, 4, 5, 6))
        assertEquals(0xAE01, all.messageId)
        val params = Iap2Csm.parseParams(all.body)
        assertEquals(listOf(4, 5, 6), params.map { it.id })
        assertArrayEquals(byteArrayOf(0, 83), params.last().value)
        assertEquals(listOf(6), Iap2Csm.parseParams(reply(0xAE00, ask(6)).body).map { it.id })
        assertNull("no battery reading: no answer", StatusReplies.replyTo(0xAE00, ask(6), idle, null))
    }

    @Test
    fun networkStateIsTheCapturedOneCutToTheRequest() {
        assertArrayEquals(idle, StatusReplies.replyTo(0x4157, ByteArray(0), idle, battery))
        assertEquals(listOf(0, 4), Iap2Csm.parseParams(reply(0x4157, ask(0, 4, 99)).body).map { it.id })
    }

    @Test
    fun callsAndListsAreEmpty() {
        assertEquals(listOf(2), Iap2Csm.parseParams(reply(0x4154, ask(0, 1)).body).map { it.id })
        assertEquals(listOf(0, 2), Iap2Csm.parseParams(reply(0x4170, ask(1, 3)).body).map { it.id })
        assertEquals(listOf(5, 7), Iap2Csm.parseParams(reply(0x4170, ask(6, 8)).body).map { it.id })
        assertEquals(listOf(0, 2, 5, 7), Iap2Csm.parseParams(reply(0x4170, ByteArray(0)).body).map { it.id })
        assertNull(StatusReplies.replyTo(0x5000, ByteArray(0), idle, battery))
    }

    @Test
    fun capturedBurstMessagesGoOnlyToTheGroupTheyWereCapturedOn() {
        val list = setOf(0x4E0C, 0x4E09)
        assertFalse(VirtualIap2Link.burstMaySend(0xA100, list, "BMW 12345 HARMAN"))
        // Declaring them is not enough: the CT5 lists 0xA100 and 0xFFFA and restarted the link after them (issue #4)
        assertFalse(VirtualIap2Link.burstMaySend(0xA100, list + 0xA100, "BMW"))
        assertFalse(VirtualIap2Link.burstMaySend(0xFFFA, list + 0xFFFA, "CADILLAC_4911 A2LL General Motors"))
        assertTrue(VirtualIap2Link.burstMaySend(0xFFF0, list, "MMI AUDI DELPHI"))
        assertTrue(VirtualIap2Link.burstMaySend(0xFFFA, list, "Volkswagen VW3260_"))
        assertTrue(VirtualIap2Link.burstMaySend(0xFFF0, null, "BMW"))
        // iDrive 6 projected with the captured burst (issue #3): it keeps it
        assertTrue(VirtualIap2Link.burstMaySend(0xFFFA, list + 0xFFFA, "BMW 12345 F20-NBTEvo-0716 BMW"))
        assertTrue(VirtualIap2Link.burstAsCaptured(list, "BMW 12345 F20-NBTEvo-0716 BMW"))
    }
}
