package io.github.ezn24.droidcar.iap2

import io.github.ezn24.droidcar.replay.SmartBoxCapture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The car opens the link ([Iap2LinkEngine.startListening]), as the CFMOTO 1000MT-X does. */
class ListeningLinkEngineTest {
    /** The bike's parameters: window 1, 4096 bytes, 1000 / 500 ms, 15 retries, control session 2. */
    private val bikePayload =
        Iap2LinkEngine
            .SynchronizationPayload(
                maxOutgoing = 1,
                maxLength = 4096,
                retransmissionTimeoutMillis = 1000,
                acknowledgementTimeoutMillis = 500,
                maxRetransmissions = 15,
                maxAcknowledgements = 0,
                sessions = listOf(Iap2LinkEngine.SessionDescriptor(2, 0, 2)),
            ).encode()
    private val bikeSyn = SmartBoxCapture.frame(0x80, 0x78, 0, 0, bikePayload)

    @Test
    fun staysSilentThenAnswersMarkerAndEchoesTheSyn() {
        val engine = Iap2LinkEngine()
        engine.startListening(0, 12_000)
        engine.advanceTime(6_000)
        assertTrue("not a byte before the car spoke", engine.takeOutput().isEmpty())

        engine.feed(Iap2LinkEngine.MARKER, 6_100)
        assertArrayEquals(Iap2LinkEngine.MARKER, engine.takeOutput())
        engine.advanceTime(7_000)
        assertTrue("the marker is answered, not repeated", engine.takeOutput().isEmpty())

        engine.feed(bikeSyn, 7_100)
        val reply = SmartBoxCapture.parse(engine.takeOutput()).single()
        assertEquals(0xC0, reply.control)
        assertArrayEquals(bikePayload, reply.payload)

        engine.feed(SmartBoxCapture.frame(0x40, 0x78, reply.sequence, 0, null), 7_200)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertTrue(engine.answeredPeer)
        assertFalse(engine.listenFellBack)

        engine.sendControl(byteArrayOf(1), 7_300)
        engine.sendControl(byteArrayOf(2), 7_300)
        val data = SmartBoxCapture.parse(engine.takeOutput()).single()
        assertEquals("the car's control session", 2, data.session)
        engine.advanceTime(30_000)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
    }

    @Test
    fun speaksFirstWhenNobodyElseDoes() {
        val engine = Iap2LinkEngine()
        engine.startListening(0, 3_000)
        assertEquals(3_000L, engine.nextDeadlineMillis())
        engine.advanceTime(3_000)
        assertTrue(engine.listenFellBack)
        val out = engine.takeOutput()
        assertArrayEquals(Iap2LinkEngine.MARKER, out.copyOf(Iap2LinkEngine.MARKER.size))
        assertEquals(listOf(-1, 0x80), SmartBoxCapture.parse(out).map { it.control })
    }

    @Test
    fun markersWithoutASynFallBackToOurSyn() {
        val engine = Iap2LinkEngine()
        engine.startListening(0, 12_000)
        for (t in 100L..3_000L step 1_000) engine.feed(Iap2LinkEngine.MARKER, t)
        engine.takeOutput()
        engine.advanceTime(100 + Iap2LinkEngine.LISTEN_SYN_MILLIS)
        assertTrue(engine.listenFellBack)
        assertEquals(listOf(-1, 0x80), SmartBoxCapture.parse(engine.takeOutput()).map { it.control })
    }
}
