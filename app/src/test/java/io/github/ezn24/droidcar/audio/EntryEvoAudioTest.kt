package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryEvoAudioTest {
    private val low = AudioProfile("media", 1L shl 22, 44_100, 250, 102, AudioCodec.AAC_LC)
    private val high = AudioProfile("media", 1L shl 23, 48_000, 250, 102, AudioCodec.AAC_LC)

    @Test
    fun exactReceiverOnly() {
        assertTrue(EntryEvoAudio.matches(" G01-EntryEVO-0317 "))
        assertFalse(EntryEvoAudio.matches("MGU-35-P"))
        assertFalse(EntryEvoAudio.matches("G01-EntryEVO-0318"))
        assertFalse(EntryEvoAudio.matches(null))
    }

    @Test
    fun oldSuccessfulSessionDoesNotMaskAlternative() {
        val old = AudioProfileMemory.Entry(working = low.key)
        val ordered = AudioProfileMemory.order(listOf(high, low), old)
        assertEquals(listOf(high, low), EntryEvoAudio.prefer48(ordered, old.rejected))
    }

    @Test
    fun respectsRejectionAndAdvertisedFormats() {
        val both = listOf(low, high)
        assertEquals(both, EntryEvoAudio.prefer48(both, setOf(high.key)))
        assertEquals(listOf(low), EntryEvoAudio.prefer48(listOf(low), emptySet()))
        assertTrue(EntryEvoAudio.prefer48(emptyList(), emptySet()).isEmpty())
        val other = listOf(low, high.copy(streamType = 100), high.copy(audioType = "compatibility"))
        assertEquals(other, EntryEvoAudio.prefer48(other, emptySet()))
    }

    @Test
    fun clockLimitsBurstJitterAtBothRates() {
        for (rate in listOf(44_100, 48_000)) {
            val clock = EntryEvoClock(rate)
            val step = rate.toLong()
            assertEquals(1_000_000_000L, clock.anchor(0, 1_000_000_000L))
            assertEquals(2_001_000_000L, clock.anchor(step, 2_040_000_000L))
            assertEquals(2_001_000_000L, clock.anchor(step, 2_100_000_000L))
            assertEquals(3_000_000_000L, clock.anchor(2 * step, 2_950_000_000L))
            assertEquals(8_100_000_000L, clock.anchor(7 * step, 8_100_000_000L))
        }
    }
}
