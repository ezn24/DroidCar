package io.github.ezn24.droidcar.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterModeTest {
    @Test
    fun knownAdaptersMatch() {
        for (name in listOf("smartBox-136F", "Carlinkit-ABCD", "AutoKit 1234", "CPC200-CCPA", "Auto_Link-D34D", "Auto Link", "Heyincar+")) {
            assertTrue(name, AdapterMode.looksLikeAdapter(name))
        }
    }

    @Test
    fun headUnitsDoNotMatch() {
        for (name in listOf("BMW 12345", "CAR MULTIMEDIA", "MMI 3315", "Automobile", null)) {
            assertFalse(name.toString(), AdapterMode.looksLikeAdapter(name))
        }
    }
}
