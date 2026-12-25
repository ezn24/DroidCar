package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarPlayGuidanceTest {
    private fun tier(
        type: Long,
        audioType: String,
        formats: Long,
    ) = mapOf("type" to type, "audioType" to audioType, "audioOutputFormats" to formats)

    @Test
    fun picksTheDefaultNavigationTierAt48k() {
        val info =
            mapOf(
                "audioFormats" to
                    listOf(
                        tier(100, "default", 1L shl 15),
                        tier(101, "compatibility", 1L shl 11),
                        tier(101, "default", (1L shl 15) or (1L shl 11)),
                    ),
            )
        val p = CarPlayGuidance.pickProfile(info) { 250L }!!
        assertEquals(101L, p.profile.streamType)
        assertEquals("default", p.profile.audioType)
        assertEquals(48_000, p.profile.sampleRate)
        assertEquals(2, p.channels)
    }

    @Test
    fun audiMhi2OffersOnly16kMono() {
        val p = CarPlayGuidance.pickProfile(mapOf("audioFormats" to listOf(tier(101, "default", 0x10)))) { 250L }!!
        assertEquals(16_000, p.profile.sampleRate)
        assertEquals(1, p.channels)
        // Where 48 kHz mono is offered it wins over stereo, as an iPhone picks it
        val q = CarPlayGuidance.pickProfile(mapOf("audioFormats" to listOf(tier(101, "default", 0xC000)))) { 250L }!!
        assertEquals(1, q.channels)
        assertEquals(48_000, q.profile.sampleRate)
    }

    @Test
    fun noNavigationTierOrOnlyAacMeansNone() {
        assertNull(CarPlayGuidance.pickProfile(mapOf("audioFormats" to listOf(tier(100, "media", 1L shl 15)))) { 250L })
        // AAC-ELD only (CarPlayStation's AAC advert): we send PCM only
        assertNull(CarPlayGuidance.pickProfile(mapOf("audioFormats" to listOf(tier(101, "default", 0x02000000)))) { 250L })
        assertNull(CarPlayGuidance.pickProfile(null) { 250L })
    }

    @Test
    fun aPromptShorterThanTheSetupIsStillPlayedAndClosed() {
        val gate = PromptGate(1_200L)
        assertEquals(
            PromptGate.Step(hold = true, open = true, close = false),
            gate.next(true, 0, idle = true, open = false, drained = true),
        )
        // The car takes 2.5 s to answer; the prompt was over after 0.5 s
        assertEquals(PromptGate.Step(hold = true, open = false, close = false), gate.next(true, 500, false, false, false))
        assertEquals(PromptGate.Step(hold = false, open = false, close = false), gate.next(false, 2_000, false, false, false))
        // Open now, but what was held is still playing
        assertEquals(false, gate.next(false, 2_600, false, true, false).close)
        assertEquals(true, gate.next(false, 3_200, false, true, true).close)
        // Nothing more until somebody speaks again
        assertEquals(PromptGate.Step(false, false, false), gate.next(false, 3_300, true, false, true))
        assertEquals(true, gate.next(true, 3_400, true, false, true).open)
    }

    @Test
    fun ringtonesTakeOnlyTheAlertTierOfMainAudio() {
        // ChairPlay's list (2026-12-24)
        val info =
            mapOf(
                "audioFormats" to
                    listOf(tier(100, "default", 0x7000c3fc), tier(100, "alert", 0x7000c3fc), tier(101, "default", 0x7000c3fc)),
            )
        val p = CarPlayGuidance.pickProfile(info, CarPlayGuidance.Lane.RINGTONE) { 250L }!!
        assertEquals(100L, p.profile.streamType)
        assertEquals("alert", p.profile.audioType)
        assertEquals(1, p.channels)
        val noAlert = mapOf("audioFormats" to listOf(tier(100, "default", 0xC000), tier(101, "alert", 0xC000)))
        assertNull(CarPlayGuidance.pickProfile(noAlert, CarPlayGuidance.Lane.RINGTONE) { 250L })
    }

    @Test
    fun anUnansweredRingtoneMovesToTheMediaStream() {
        val backup = RingBackup()
        assertEquals(false, backup.due(false, 0))
        assertEquals(false, backup.due(true, 1_000))
        assertEquals(false, backup.due(false, 4_000)) // the pause between two rounds
        assertEquals(true, backup.due(true, 7_000))
        assertEquals(true, backup.due(false, 9_000))
        // The next call starts on the alert stream again
        assertEquals(false, backup.due(false, 13_000))
        assertEquals(false, backup.due(true, 60_000))
    }

    @Test
    fun aRingtoneThatWentAnotherWayOpensNothingLater() {
        val gate = PromptGate(2_500L)
        gate.next(true, 0, idle = true, open = false, drained = true)
        gate.reset()
        assertEquals(PromptGate.Step(false, false, false), gate.next(false, 100, true, false, true))
    }
}
