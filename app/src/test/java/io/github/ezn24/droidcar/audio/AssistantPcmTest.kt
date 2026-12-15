package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantPcmTest {
    @Test
    fun monoVoiceIsAveragedAndSentOnceInWireOrder() {
        val pcm = AssistantPcm(48000)
        pcm.put(byteArrayOf(0, 1, 0, 3, 0, -1, 0, -3))
        val voice = ByteArray(4)
        assertTrue(pcm.mix(voice, 24000))
        assertArrayEquals(byteArrayOf(2, 0, -2, 0), voice)
        assertFalse(pcm.mix(ByteArray(8)))
    }

    @Test
    fun mediaMixSaturatesAndPreservesOtherFrames() {
        val pcm = AssistantPcm(44100)
        val media = byteArrayOf(-1, 127, 0, 0, 0, -128, 0, 0, 1, 2, 3, 4)
        pcm.put(byteArrayOf(1, 0, -1, -1))
        assertTrue(pcm.mix(media))
        assertArrayEquals(byteArrayOf(-1, 127, 1, 0, 0, -128, -1, -1, 1, 2, 3, 4), media)
    }

    @Test
    fun fractionalResamplingConsumesOneTwentyMillisecondPacket() {
        val pcm = AssistantPcm(44100)
        pcm.put(ByteArray(882 * 2) { 1 })
        assertTrue(pcm.mix(ByteArray(480 * 2), 24000))
        assertFalse(pcm.mix(ByteArray(4)))
    }
}
