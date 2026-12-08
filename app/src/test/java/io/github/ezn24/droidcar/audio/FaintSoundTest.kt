package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaintSoundTest {
    private fun pcm(vararg samples: Int) =
        ByteArray(samples.size * 2) { i -> (if (i % 2 == 0) samples[i / 2] else samples[i / 2] shr 8).toByte() }

    @Test
    fun onlySoundNobodyWouldHearIsFaint() {
        val quiet = pcm(0, 137, -133, 60)
        assertTrue(AudioSender.isFaint(quiet, quiet.size))
        val music = pcm(0, 137, -8628, 60)
        assertFalse(AudioSender.isFaint(music, music.size))
    }
}
