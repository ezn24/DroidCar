package io.github.ezn24.droidcar.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class PcmLevelTest {
    @Test
    fun nothingSilenceAndSound() {
        val level = PcmLevel()
        assertEquals("the car sent nothing", level.describe())
        level.add(ByteArray(2048), 0, 2048)
        assertEquals("2 KB from the car, peak 0 of 32767", level.describe())
        // -1000 = 0xFC18 little endian, behind an offset that must not be read
        level.add(byteArrayOf(0x7f, 0x7f, 0x18, 0xFC.toByte()), 2, 2)
        assertEquals("2 KB from the car, peak 1000 of 32767", level.describe())
    }
}
