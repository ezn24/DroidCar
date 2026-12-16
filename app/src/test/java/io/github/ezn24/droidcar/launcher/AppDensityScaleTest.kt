package io.github.ezn24.droidcar.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppDensityScaleTest {
    @Test fun automaticAndOneHundredPercentRestoreNativeDensity() {
        assertNull(AppDensityScale.desiredDensity(240, null))
        assertNull(AppDensityScale.desiredDensity(240, 1f))
    }

    @Test fun scaleAppliesToNativeAndSupersampledBaselinesIndependently() {
        assertEquals(192, AppDensityScale.desiredDensity(240, 0.8f))
        assertEquals(384, AppDensityScale.desiredDensity(480, 0.8f))
    }

    @Test fun invalidBaselinesAndNonFiniteScalesDoNotWriteOverrides() {
        assertNull(AppDensityScale.desiredDensity(0, 0.9f))
        assertNull(AppDensityScale.desiredDensity(-1, 1.2f))
        assertNull(AppDensityScale.desiredDensity(240, Float.NaN))
        assertNull(AppDensityScale.desiredDensity(240, Float.POSITIVE_INFINITY))
    }

    @Test fun scaleAndDensityAreClampedToSupportedRange() {
        assertEquals(192, AppDensityScale.desiredDensity(240, 0.1f))
        assertEquals(640, AppDensityScale.desiredDensity(600, 4f))
    }
}
