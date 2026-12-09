package io.github.ezn24.droidcar.iap2

import io.github.ezn24.droidcar.transport.DuplexStream
import io.github.ezn24.droidcar.transport.Iap2LinkChannel
import io.github.ezn24.droidcar.transport.InMemoryStreamPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * Cadillac CT5 (issue #4): the car speaks first, throws the link away 0.2 s after 0x4300 and opens a new one with markers
 * and a SYN. The car simulated here sends 0x4301 only to a phone that identifies and authenticates again; that the real
 * one does too is the assumption under test on the car.
 */
class LinkRestartTest {
    private val start =
        Iap2Csm.group(
            1,
            Iap2Csm.string(0, "CarAP"),
            Iap2Csm.string(1, "passphrase"),
            Iap2Csm.u8(2, 36),
            Iap2Csm.string(3, "192.168.49.1"),
            Iap2Csm.u8(4, 2),
        ) + Iap2Csm.u32(2, 7000L)

    @Test(timeout = 40_000)
    fun theWholeHandshakeIsRepeatedAfterTheCarRestartsTheLink() {
        val car = run(restarts = 1)
        assertEquals("CarAP", car.endpoint.ssid)
        assertEquals(7000, car.endpoint.airPlayPort)
        assertEquals(2, car.received.count { it == Iap2MessageIds.START_IDENTIFICATION })
        assertEquals(2, car.received.count { it == Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED })
        assertEquals(2, car.received.count { it == Iap2MessageIds.DEVICE_UUID_UPDATE })
        assertEquals(2, car.received.count { it == Iap2MessageIds.CARPLAY_AVAILABILITY })
        // General Motors gets only the notices it lists
        assertTrue(Iap2MessageIds.WIRELESS_CARPLAY_UPDATE !in car.received)
        assertTrue(Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER !in car.received)
        // Both links run with the car's own parameters
        assertEquals(2, car.echoes.size)
        assertTrue(car.echoes.all { it.contentEquals(FakeCar.SYN) })
    }

    @Test(timeout = 40_000)
    fun aCarThatKeepsTheLinkIsIdentifiedOnce() {
        val car = run(restarts = 0)
        assertEquals("CarAP", car.endpoint.ssid)
        assertEquals(1, car.received.count { it == Iap2MessageIds.START_IDENTIFICATION })
    }

    @Test(timeout = 60_000)
    fun aCarThatNeverSettlesIsNotIdentifiedForEver() {
        val car = run(restarts = 100)
        assertEquals("", car.endpoint.ssid)
        assertEquals(4, car.received.count { it == Iap2MessageIds.START_IDENTIFICATION })
    }

    private class Result(
        val endpoint: Iap2SenderSession.CarPlayEndpoint,
        val received: List<Int>,
        val echoes: List<ByteArray>,
    )

    private fun run(restarts: Int): Result {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA, name = "phone", adapterMode = false, carLink = true, listenMillis = 5_000L)
        val car = FakeCar(pair.sideB, restarts, start)
        Thread({ runCatching { car.run() } }, "fake-car").apply { isDaemon = true }.start()
        val endpoint = Iap2SenderSession(phone, log = {}, bluetoothMac = "02:11:22:33:44:55").run(timeoutMillis = 30_000L)
        Thread.sleep(200) // anything sent after 0x4301
        phone.close()
        return Result(endpoint, car.received.toList(), car.echoes.toList())
    }

    /** The car's end, frame by frame: no engine of ours, so it cannot share a mistake with the phone side. */
    private class FakeCar(
        private val stream: DuplexStream,
        private var restarts: Int,
        private val startSession: ByteArray,
    ) {
        val received: MutableList<Int> = Collections.synchronizedList(ArrayList())
        val echoes: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
        private var buffer = ByteArray(0)
        private var parser = Iap2Csm.Parser()
        private var sequence = 179
        private var synSent = false
        private var up = false

        fun run() {
            stream.write(Iap2LinkEngine.MARKER)
            val chunk = ByteArray(4096)
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) return
                buffer += chunk.copyOf(count)
                while (take()) Unit
            }
        }

        private fun take(): Boolean {
            if (buffer.size < 6) return false
            if (buffer[1] == 0x55.toByte()) {
                buffer = buffer.copyOfRange(6, buffer.size)
                if (!up && !synSent) {
                    synSent = true
                    write(0x80, 0, 0, SYN)
                }
                return true
            }
            val length = ((buffer[2].toInt() and 0xFF) shl 8) or (buffer[3].toInt() and 0xFF)
            if (buffer.size < length) return false
            val frame = buffer.copyOf(length)
            buffer = buffer.copyOfRange(length, buffer.size)
            val control = frame[4].toInt() and 0xFF
            val peer = frame[5].toInt() and 0xFF
            val payload = if (length > 9) frame.copyOfRange(9, length - 1) else null
            when {
                control == 0xC0 -> {
                    echoes += payload!!
                    up = true
                    write(0x40, peer, 0, null)
                }

                // The phone's own SYN, bare ACKs and data of the old link
                control == 0x80 || !up || payload == null -> Unit

                else -> {
                    write(0x40, peer, 0, null)
                    parser.offer(payload).forEach { answer(it.messageId, peer) }
                }
            }
            return true
        }

        private fun answer(
            id: Int,
            peer: Int,
        ) {
            received += id
            when (id) {
                Iap2MessageIds.START_IDENTIFICATION ->
                    send(
                        peer,
                        Iap2MessageIds.IDENTIFICATION_INFORMATION,
                        Iap2Csm.string(0, "CADILLAC_0000") + Iap2Csm.string(1, "A2LL") + Iap2Csm.string(2, "General Motors") +
                            Iap2Csm.u16List(
                                6,
                                intArrayOf(0xaa06, 0x6802, 0x6803, 0x4c00, 0x4c02, 0x4c03, 0x4c05, 0x5000, 0x5002, 0x4301),
                            ) +
                            Iap2Csm.u16List(7, intArrayOf(0x6801, 0x4c01, 0x4c04, 0x5001, 0x4e09, 0x4e0a, 0x4e0b, 0x4e0c, 0x4300)),
                    )

                Iap2MessageIds.MFI_REQUEST_CERTIFICATE ->
                    send(peer, Iap2MessageIds.MFI_CERTIFICATE, Iap2Csm.param(0, ByteArray(64)))

                Iap2MessageIds.MFI_REQUEST_CHALLENGE ->
                    send(peer, Iap2MessageIds.MFI_RESPONSE, Iap2Csm.param(0, ByteArray(64)))

                Iap2MessageIds.CARPLAY_AVAILABILITY ->
                    if (restarts > 0) {
                        restarts--
                        up = false
                        synSent = false
                        parser = Iap2Csm.Parser()
                        sequence = (sequence + 50) and 0xFF
                        repeat(2) {
                            Thread.sleep(50)
                            stream.write(Iap2LinkEngine.MARKER)
                        }
                    } else {
                        send(peer, Iap2MessageIds.CARPLAY_START_SESSION, startSession)
                    }
            }
        }

        private fun send(
            peer: Int,
            id: Int,
            body: ByteArray,
        ) {
            sequence = (sequence + 1) and 0xFF
            write(0x40, peer, 1, Iap2Csm.encode(id, body))
        }

        private fun write(
            control: Int,
            ack: Int,
            session: Int,
            payload: ByteArray?,
        ) {
            val length = if (payload == null) 9 else payload.size + 10
            val head = intArrayOf(0xFF, 0x5A, length shr 8, length and 0xFF, control, sequence, ack, session)
            val header = ByteArray(9) { if (it < 8) head[it].toByte() else (-head.sum()).toByte() }
            stream.write(if (payload == null) header else header + payload + (-payload.sumOf { it.toInt() }).toByte())
        }

        companion object {
            /** The CT5's SYN parameters: window 5, 2048 bytes, control session 1. */
            val SYN = "0105080005dc00491e03010002020102".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }
    }
}
