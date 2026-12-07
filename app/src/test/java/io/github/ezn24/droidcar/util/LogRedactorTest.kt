package io.github.ezn24.droidcar.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test
    fun macKeepsMakerPrefixOnly() {
        val out = LogRedactor.redact("target \"X\" (A4:04:50:96:DD:05) id=20:f0:94:12:4c:b9")
        assertTrue(out, out.contains("A4:04:50:xx:xx:xx"))
        assertTrue(out, out.contains("20:f0:94:xx:xx:xx"))
        assertFalse(out, out.contains("96:DD:05"))
    }

    @Test
    fun timestampsAndIpv6AreNotTakenForAddresses() {
        val line = "[14:53:17.680] CTRL: fd30:e08e:c0e1:103::1 connected 10.173.189.1:7000"
        assertEquals(line, LogRedactor.redact(line))
    }

    @Test
    fun quotedWifiNamesAreFoundInTheLogAndReplacedEverywhere() {
        val log =
            """
            [14:55:22.448] WIFI: removed "My VW 8047 5 GHz" saved by this app
            [14:56:15.395] WiFi: hotspot password copied to clipboard, pick "My VW 8047 5 GHz" and paste it
            [14:56:16.000] >>> [bt] head-unit hotspot My VW 8047 5 GHz already bound
            """.trimIndent()
        val out = LogRedactor.redact(log)
        assertFalse(out, out.contains("8047"))
        assertEquals(3, Regex("<car-wifi-1>").findAll(out).count())
    }

    @Test
    fun differentNetworksGetDifferentNumbers() {
        val out = LogRedactor.redact("WIFI: switched to \"Home Net\"\nWIFI: switched to \"Car Spot\"")
        assertTrue(out, out.contains("<car-wifi-1>") && out.contains("<car-wifi-2>"))
    }

    @Test
    fun bluetoothNamesFromTheCallerAreReplaced() {
        val out =
            LogRedactor.redact(
                "BT-C: connected to the wireless iAP2 service of VW BT 8047 (RFCOMM established)",
                deviceNames = listOf("VW BT 8047"),
            )
        assertEquals("BT-C: connected to the wireless iAP2 service of <bt-name-1> (RFCOMM established)", out)
    }

    @Test
    fun shortOrStatusWordsAreLeftAlone() {
        val line = "WIFI: timed out waiting to switch (current \"none\") on \"Car\""
        assertEquals(line, LogRedactor.redact(line, deviceNames = listOf("Car")))
    }

    @Test
    fun quotedTextOnOtherLinesIsKept() {
        val line = "LAUNCHER: dock \"CarPlayDock\" ready"
        assertEquals(line, LogRedactor.redact(line))
    }
}
