package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpusGuidanceTest {
    /** /info of a BMW MGU-35-P, 2026-12-26. */
    private val bmw =
        mapOf(
            "audioFormats" to
                listOf(
                    mapOf("type" to 102L, "audioType" to "media", "audioOutputFormats" to 0x800000L),
                    mapOf("type" to 101L, "audioType" to "default", "audioOutputFormats" to 0x40000000L),
                ),
        )

    @Test
    fun theBmwNavigationTierIsOpusOnly() {
        assertNull(CarPlayGuidance.pickProfile(bmw) { 96L })
        val pick = CarPlayGuidance.pickProfile(bmw, opus = true) { 96L }!!
        assertEquals(AudioCodec.OPUS, pick.profile.codec)
        assertEquals(listOf(1, 48_000), listOf(pick.channels, pick.profile.sampleRate))
        assertEquals(960, AudioSender.samplesPerPacket(pick.profile.codec))
    }

    @Test
    fun pcmIsPreferredWhereOffered() {
        val vw = mapOf("audioFormats" to listOf(mapOf("type" to 101L, "audioType" to "default", "audioOutputFormats" to 0x40008800L)))
        assertEquals(AudioCodec.PCM, CarPlayGuidance.pickProfile(vw, opus = true) { 0L }!!.profile.codec)
    }
}
