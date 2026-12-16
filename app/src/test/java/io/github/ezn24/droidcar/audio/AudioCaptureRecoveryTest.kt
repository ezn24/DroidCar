package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AudioCaptureRecoveryTest {
    @Test
    fun partialPcmIsDiscardedOnReopen() {
        var opens = 0
        val tap =
            AudioCaptureRecovery({}, {
                ByteArrayInputStream(if (opens++ == 0) byteArrayOf(1) else byteArrayOf(2, 3))
            }, {}, {})
        tap.use {
            assertTrue(it.begin())
            val frame = ByteArray(2)
            assertEquals(2, it.read(frame))
            assertTrue(frame.contentEquals(byteArrayOf(2, 3)))
        }
    }

    @Test
    fun failedReopensAreBoundedAndStopIsIdempotent() {
        var opens = 0
        var stops = 0
        val tap =
            AudioCaptureRecovery({}, {
                if (opens++ == 0) ByteArrayInputStream(byteArrayOf()) else null
            }, { stops++ }, {})
        assertTrue(tap.begin())
        assertEquals(-1, tap.read(ByteArray(2)))
        tap.close()
        assertEquals(6, opens)
        assertEquals(1, stops)
    }

    @Test
    fun aNewSessionOwnsThePipeEvenDuringBackoff() {
        var opens = 0
        var stops = 0

        fun open() = ByteArrayInputStream(byteArrayOf()).also { opens++ }
        val next = AudioCaptureRecovery({}, ::open, { stops++ })
        val old = AudioCaptureRecovery({}, ::open, { stops++ }, { next.begin() })
        assertTrue(old.begin())
        assertEquals(-1, old.read(ByteArray(2)))
        old.close()
        assertEquals(0, stops)
        next.close()
        assertEquals(1, stops)
        assertEquals(2, opens)
    }
}
