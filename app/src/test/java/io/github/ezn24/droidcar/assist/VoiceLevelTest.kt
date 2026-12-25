package io.github.ezn24.droidcar.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelTest {
    @Test
    fun quietCabinIsZeroAndCloseSpeechIsFull() {
        assertEquals(0f, VoiceLevel.normalized(0.0), 0f)
        // -60 dBFS: below the floor
        assertEquals(0f, VoiceLevel.normalized(32768.0 / 1000.0), 0f)
        // -35 dBFS: halfway between -55 and -15
        assertEquals(0.5f, VoiceLevel.normalized(32768.0 * Math.pow(10.0, -35.0 / 20.0)), 0.01f)
        assertEquals(1f, VoiceLevel.normalized(32767.0), 0f)
    }

    @Test
    fun bothByteOrdersReadTheSameLoudness() {
        // A square wave of +-1000, as big-endian and as little-endian bytes
        val big =
            ByteArray(320) { i ->
                if (i % 2 ==
                    0
                ) {
                    (if (i % 4 == 0) 0x03 else 0xFC).toByte()
                } else {
                    (if (i % 4 == 1) 0xE8 else 0x18).toByte()
                }
            }
        val little = ByteArray(320) { i -> big[i xor 1] }
        VoiceLevel.feed(big, bigEndian = true)
        val a = VoiceLevel.current()
        VoiceLevel.feed(little, bigEndian = false)
        val b = VoiceLevel.current()
        assertEquals(a, b, 0.001f)
        assertTrue(a > 0f)
    }
}
