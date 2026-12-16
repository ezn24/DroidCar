package net.prototux.aare.aap

import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import net.prototux.aare.aap.cert.SelfSignedCertificate
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.MediaSinkChannel
import net.prototux.aare.aap.sim.HeadUnitSimulator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AudioChannelReportTest {
    private val simulators = CopyOnWriteArrayList<HeadUnitSimulator>()

    @After
    fun tearDown() {
        simulators.forEach { it.stop() }
    }

    private fun openAllAudioChannels(): Pair<HeadUnitSimulator, List<AudioChannel>> {
        val server = ServerSocket(0)
        val huSocket = Socket("127.0.0.1", server.localPort)
        val phoneSocket = server.accept()
        server.close()
        val hu = HeadUnitSimulator(SocketTransport(huSocket), maxUnacked = 2)
        simulators += hu
        val channels = CopyOnWriteArrayList<AudioChannel>()
        val running = CountDownLatch(1)
        val id = SelfSignedCertificate.generate("phone")
        AapSession(
            SocketTransport(phoneSocket),
            PhoneIdentity(id.certificate, id.keyPair.private),
            PhoneDescription(deviceName = "Test phone", label = "DroidCar", instanceId = "test-audio-report"),
            callbacks = object : AapSession.Callbacks {
                override fun onServiceDiscovery(session: AapSession, response: ServiceDiscoveryResponse): List<ServiceChannel> =
                    response.channelsList.mapNotNull { s ->
                        if (s.hasMediaSinkService() && s.mediaSinkService.videoConfigsCount == 0) {
                            AudioChannel(s).also { channels += it }
                        } else {
                            null
                        }
                    }

                override fun onRunning(session: AapSession) = running.countDown()
                override fun onClosed(session: AapSession, reason: String, error: Throwable?) {}
            },
        ).start()
        hu.start()
        assertTrue("session should reach RUNNING", running.await(10, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 5_000
        while (channels.any { !it.ready } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("all audio channels should become ready", channels.all { it.ready })
        return hu to channels
    }

    @Test
    fun reportLabelsEachStreamTypeAccurately() {
        val (_, channels) = openAllAudioChannels()
        val media = channels.first { it.streamType.name.endsWith("MEDIA") }
        val guidance = channels.first { it.streamType.name.endsWith("GUIDANCE") }
        val system = channels.first { it.streamType.name.endsWith("SYSTEM_AUDIO") }

        assertTrue(media.report().startsWith("media sent "))
        assertTrue(guidance.report().startsWith("guidance sent "))
        assertTrue(system.report().startsWith("system_audio sent "))
    }

    @Test
    fun noteWindowFullIncrementsDropsOncePerCallAndFeedsStallDetection() {
        val (hu, channels) = openAllAudioChannels()
        val media = channels.first { it.streamType.name.endsWith("MEDIA") }
        hu.ackAudio = false
        media.startPlayback()

        val window = media.maxUnacked + AudioChannel.SLACK
        repeat(window) {
            assertTrue(media.sendPcm(ByteArray(3850), 10, 3840, it * 20_000L))
        }
        assertFalse(media.hasRoom)
        // Each successful send already counted as one attempt without an ACK.
        val remaining = 2 * media.maxUnacked + MediaSinkChannel.ACKLESS_AFTER - window
        repeat(remaining) { media.noteWindowFull() }
        assertEquals(remaining.toLong(), media.droppedChunks)
        assertFalse(media.ackless)

        media.noteWindowFull()
        assertTrue(media.ackless)
        assertTrue(media.hasRoom)
        media.noteWindowFull()
        assertEquals(remaining + 1L, media.droppedChunks)
    }

    @Test
    fun staleWindowTimeoutsOutsidePlaybackAreIgnored() {
        val (_, channels) = openAllAudioChannels()
        val media = channels.first { it.streamType.name.endsWith("MEDIA") }
        media.noteWindowFull()
        media.startPlayback()
        media.stopPlayback()
        media.noteWindowFull()
        assertEquals(0L, media.droppedChunks)
        assertFalse(media.hasRoom)
    }
}
