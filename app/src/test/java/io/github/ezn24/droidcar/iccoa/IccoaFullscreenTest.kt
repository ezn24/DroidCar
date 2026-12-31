package io.github.ezn24.droidcar.iccoa

import io.github.ezn24.droidcar.carlife.ProtoReader
import io.github.ezn24.droidcar.carlife.ProtoWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IccoaFullscreenTest {
    private val icon = byteArrayOf(1, 2, 3)

    private fun replies(
        method: Int,
        type: Int,
        body: ByteArray = ByteArray(0),
        category: Int = 1,
    ) = IccoaFullscreen.replies(IccoaControl.Frame(77, category, method, type, 1, body), body, "test.package") { icon }

    private fun config(modes: Int) = ProtoWriter().int32(18, modes).toByteArray()

    @Test fun onlyACarWithoutTheNormalModeNeedsIt() {
        assertTrue("GAC AION i60", IccoaFullscreen.needed(config(4)))
        assertFalse(IccoaFullscreen.needed(config(5)))
        assertFalse(IccoaFullscreen.needed(config(1)))
        assertFalse(IccoaFullscreen.needed(config(8)))
        assertFalse("not reported", IccoaFullscreen.needed(ProtoWriter().int32(7, 30).toByteArray()))
    }

    @Test fun theAppListCountsItsEntriesAndAnswersTheCarsNumber() {
        val reply = replies(26, 1).single()
        assertEquals(27, reply.method)
        assertEquals(2, reply.type)
        assertEquals(77, reply.sequence)
        val list = ProtoReader(reply.body)
        assertEquals(1, list.int(1))
        assertEquals(1, list.messages(2).size)
        assertEquals("DroidCar", list.messages(2)[0].string(2))
    }

    @Test fun theDetailsIncludeTheProductTheCarAsksFor() {
        val reply = replies(28, 1).single()
        assertEquals(29, reply.method)
        val details = ProtoReader(reply.body)
        val entries = details.messages(2)
        assertEquals(entries.size, details.int(1))
        assertEquals(setOf(1, 2), entries.map { it.int(1) }.toSet())
        for (entry in entries) {
            assertEquals("test.package", entry.string(4))
            assertArrayEquals(icon, entry.bytes(5))
        }
    }

    @Test fun openingTheAppIsAcknowledgedAndThenConfirmedWithAcknowledgement() {
        val invoke =
            ProtoWriter()
                .int32(1, 2)
                .int64(3, 3)
                .int64(4, -1)
                .toByteArray()
        val (ack, state) = replies(30, 3, invoke)
        assertEquals(listOf(7, 0, 2, 0), listOf(ack.category, ack.method, ack.type, ack.format))
        assertEquals(77, ack.sequence)
        assertEquals(0, ack.body.size)
        assertEquals(31, state.method)
        assertEquals("the car takes the state only as SEND_SYNC", 3, state.type)
        assertNull(state.sequence)
        val fields = ProtoReader(state.body)
        assertEquals(listOf(2L, 1L, -1L, 3L), (1..4).map { fields.long(it) })
    }

    @Test fun anEmptyInvocationStartsAndAnUnknownOneIsIgnored() {
        val started = ProtoReader(replies(30, 0).single().body)
        assertTrue(started.bool(2))
        assertEquals(0L, started.long(4, -1))
        assertTrue(replies(30, 0, ProtoWriter().int32(3, 9).toByteArray()).isEmpty())
        val updated = ProtoReader(replies(30, 0, ProtoWriter().int32(3, 4).toByteArray()).single().body)
        assertEquals("an update leaves the app resumed", 3L, updated.long(4))
        val paused = ProtoReader(replies(30, 0, ProtoWriter().int32(3, 2).toByteArray()).single().body)
        assertFalse(paused.bool(2))
        assertEquals(2L, paused.long(4))
    }

    @Test fun otherLanesAreOnlyAcknowledged() {
        assertEquals(1, replies(30, 3, category = 4).size)
        assertTrue(replies(1, 0).isEmpty())
    }
}
