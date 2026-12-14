package io.github.ezn24.droidcar.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelSamplingTest {
    @Test
    fun onlyNativeUncroppedPixelsCanSkipFiltering() {
        val m = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        assertTrue(nativePixelGrid(800, 480, 60f, 860f, 0f, 480f, 0f, 1f, m))
        m[5] = -1f
        m[13] = 1f
        assertTrue(nativePixelGrid(800, 480, 0f, 800f, 0f, 480f, 0f, 1f, m))
        assertFalse(nativePixelGrid(1600, 960, 0f, 800f, 0f, 480f, 0f, 1f, m))
        assertFalse(nativePixelGrid(800, 480, 0.5f, 800.5f, 0f, 480f, 0f, 1f, m))
        assertFalse(nativePixelGrid(800, 480, 0f, 800f, 0f, 480f, 0.1f, 0.9f, m))
        m[12] = 0.01f
        assertFalse(nativePixelGrid(800, 480, 0f, 800f, 0f, 480f, 0f, 1f, m))
    }
}
