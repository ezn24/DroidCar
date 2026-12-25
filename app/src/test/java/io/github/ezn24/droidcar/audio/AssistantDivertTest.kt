package io.github.ezn24.droidcar.audio

import io.github.ezn24.droidcar.audio.SpeechSorter.Playing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantDivertTest {
    private fun tone(
        samples: Int,
        channels: Int,
        value: Int,
    ) = ByteArray(samples * channels * 2) { if (it % 2 == 0) value.toByte() else (value shr 8).toByte() }

    private fun samples(pcm: ByteArray) = (pcm.indices step 2).map { (pcm[it].toInt() and 255) or (pcm[it + 1].toInt() shl 8) }

    @Test
    fun `a reply is the assistant's to its last sound`() {
        val sorter = SpeechSorter()
        assertTrue(sorter.isAssistant(true, 0) { Playing.ASSISTANT })
        assertTrue(sorter.isAssistant(false, 100) { error("silence asks nothing") })
        assertTrue(sorter.isAssistant(true, 300) { Playing.NEITHER })
    }

    @Test
    fun `a navigation prompt stays one, also right after a reply or during it`() {
        val sorter = SpeechSorter()
        assertFalse(sorter.isAssistant(true, 0) { Playing.NAVIGATION })
        assertTrue(sorter.isAssistant(true, 1_000) { Playing.ASSISTANT })
        assertFalse(sorter.isAssistant(true, 1_000 + SpeechSorter.CHECK_MS) { Playing.NAVIGATION })
    }

    @Test
    fun `an unknown sound after a pause is not taken for the assistant`() {
        val sorter = SpeechSorter()
        assertTrue(sorter.isAssistant(true, 0) { Playing.ASSISTANT })
        assertFalse(sorter.isAssistant(true, SpeechSorter.QUIET_MS + 1) { Playing.NEITHER })
    }

    @Test
    fun `sound crosses at full level once there is a lead`() {
        val bridge = PcmBridge(48_000)
        val out = ByteArray(960 * 2)
        bridge.put(tone(960, 1, 8_000), 1920, 48_000, 1)
        bridge.mixInto(out, out.size)
        assertTrue(out.all { it.toInt() == 0 })
        bridge.put(tone(960, 1, 8_000), 1920, 48_000, 1)
        bridge.mixInto(out, out.size)
        assertEquals(8_000, samples(out).last())
    }

    @Test
    fun `stereo and another rate keep the length and the level`() {
        val bridge = PcmBridge(48_000)
        repeat(10) { bridge.put(tone(320, 2, 5_000), 1280, 16_000, 2) }
        val out = ByteArray(9_600 * 2)
        bridge.mixInto(out, out.size)
        val heard = samples(out).count { it == 5_000 }
        assertTrue("heard $heard", heard in 9_500..9_600)
    }

    @Test
    fun `the voice stream waits for the reply and lasts through it`() {
        assertFalse("never used", assistantReplyPending(now = 50_000, listenedAt = 0, spokeAt = 0))
        assertTrue("thinking", assistantReplyPending(now = 14_300, listenedAt = 10_000, spokeAt = 9_000))
        assertTrue("speaking", assistantReplyPending(now = 30_000, listenedAt = 10_000, spokeAt = 29_500))
        assertFalse("answered", assistantReplyPending(now = 32_000, listenedAt = 10_000, spokeAt = 29_500))
        assertFalse("no answer came", assistantReplyPending(now = 18_001, listenedAt = 10_000, spokeAt = 9_000))
    }

    @Test
    fun `a ringtone reaches both sides of its own media sender only`() {
        val owner = Any()
        PhoneSoundMix.attach(owner, 48_000)
        repeat(3) { PhoneSoundMix.put(PhoneSoundMix.Kind.RINGTONE, tone(960, 1, 6_000), 48_000, 1) }
        val out = tone(960, 2, 1_000)
        assertFalse(PhoneSoundMix.mixMedia(Any(), out, 2))
        assertTrue(PhoneSoundMix.mixMedia(owner, out, 2))
        assertEquals(listOf(7_000, 7_000), samples(out).takeLast(2))
        // A notification on top of the ringtone
        repeat(3) { PhoneSoundMix.put(PhoneSoundMix.Kind.PROMPT, tone(960, 1, 500), 48_000, 1) }
        val both = tone(960, 2, 1_000)
        assertTrue(PhoneSoundMix.mixMedia(owner, both, 2))
        assertEquals(listOf(7_500, 7_500), samples(both).takeLast(2))
        PhoneSoundMix.detach(owner)
        assertFalse(PhoneSoundMix.mixMedia(owner, out, 2))
    }
}
