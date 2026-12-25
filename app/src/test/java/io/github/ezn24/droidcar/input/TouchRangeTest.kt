package io.github.ezn24.droidcar.input

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchRangeTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** Digitizer, one finger: tip switch, then X and Y each with their own 16-bit logical maximum. */
    private fun descriptor(
        maxX: Int,
        maxY: Int,
    ) = bytes(
        0x05,
        0x0D,
        0x09,
        0x04,
        0xA1,
        0x01,
        0x09,
        0x22,
        0xA1,
        0x02,
        0x09,
        0x42,
        0x15,
        0x00,
        0x25,
        0x01,
        0x75,
        0x01,
        0x95,
        0x01,
        0x81,
        0x02,
        0x75,
        0x07,
        0x95,
        0x01,
        0x81,
        0x03,
        0x05,
        0x01,
        0x09,
        0x30,
        0x15,
        0x00,
        0x26,
        maxX and 0xFF,
        maxX shr 8,
        0x75,
        0x10,
        0x95,
        0x01,
        0x81,
        0x02,
        0x09,
        0x31,
        0x26,
        maxY and 0xFF,
        maxY shr 8,
        0x81,
        0x02,
        0xC0,
        0xC0,
    )

    @Test
    fun readsXAndYMaximaFromTheDescriptor() {
        assertArrayEquals(intArrayOf(3792, 1108), TouchReports.logicalRange(descriptor(3792, 1108)))
    }

    @Test
    fun noGenericDesktopAxesGiveNoRange() {
        assertNull(TouchReports.logicalRange(bytes(0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x25, 0x01, 0x81, 0x02, 0xC0)))
    }

    @Test
    fun aDoubledRangeIsScaledToTheView() {
        val c = TouchReports.Contact(0, 3600, 973, true)
        val v = TouchReports.toView(c, intArrayOf(3792, 1108), 1896, 554)
        assertEquals(1800, v.xPixels)
        assertEquals(486, v.yPixels)
    }

    @Test
    fun aPixelRangeIsLeftAsItIs() {
        val c = TouchReports.Contact(0, 1100, 500, true)
        assertEquals(c, TouchReports.toView(c, intArrayOf(1160, 540), 1160, 540))
    }

    @Test
    fun aNominalHugeRangeIsLeftAsItIs() {
        val c = TouchReports.Contact(0, 1100, 500, true)
        assertEquals(c, TouchReports.toView(c, intArrayOf(32767, 32767), 1160, 540))
    }

    @Test
    fun aHugeRangeIsScaledOnceAValueProvesIt() {
        // CarlinKit UC2W (Magic-Car-Link): 0..32767 on both axes
        val range = intArrayOf(32767, 32767)
        val centre = TouchReports.toView(TouchReports.Contact(0, 16384, 16384, true), range, 1280, 720)
        assertEquals(640, centre.xPixels)
        assertEquals(360, centre.yPixels)
        // From then on small values are scaled too
        val corner = TouchReports.toView(TouchReports.Contact(0, 512, 256, true), range, 1280, 720)
        assertEquals(20, corner.xPixels)
        assertEquals(5, corner.yPixels)
        // The end of the range stays on the screen
        assertEquals(1279, TouchReports.toView(TouchReports.Contact(0, 32767, 0, true), range, 1280, 720).xPixels)
        // Another session's range has learned nothing yet
        val fresh = TouchReports.Contact(0, 512, 256, true)
        assertEquals(fresh, TouchReports.toView(fresh, intArrayOf(32767, 32767), 1280, 720))
    }
}
