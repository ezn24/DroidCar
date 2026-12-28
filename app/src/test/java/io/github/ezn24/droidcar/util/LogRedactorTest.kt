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

    @Test
    fun aWifiNameWithSpacesIsFoundWhole() {
        val out = LogRedactor.redact("iap2 rx=0x5703 ssid=DIRECT-CAR 12345 channel=157 security=2 psk=***")
        assertEquals("iap2 rx=0x5703 ssid=<car-wifi-1> channel=157 security=2 psk=***", out)
    }

    @Test
    fun addressesAndNamesAreHiddenInByteDumpsToo() {
        val out =
            LogRedactor.redact(
                "AUTO: car (AA:BB:CC:12:34:56)\nIAPLINK: x hex=00 01 aa bb cc 12 34 56 56 57 20 42 54 20 38 30 34 37 00",
                deviceNames = listOf("VW BT 8047"),
            )
        assertFalse(out, out.contains("12 34 56") || out.contains("38 30 34 37"))
        assertTrue(out, out.contains("AA:BB:CC:xx:xx:xx#1"))
    }

    @Test
    fun twoUnitsOfOneMakerStayApart() {
        val out = LogRedactor.redact("a AA:BB:CC:00:00:01 b aa:bb:cc:00:00:02 c AA:BB:CC:00:00:01")
        assertEquals("a AA:BB:CC:xx:xx:xx#1 b aa:bb:cc:xx:xx:xx#2 c AA:BB:CC:xx:xx:xx#1", out)
    }

    @Test
    fun titlesOfOlderLogsAndVehicleNumbersAreHidden() {
        val out =
            LogRedactor.redact(
                "[t] MEDIA: Some Song - Some Artist playing=true\n" +
                    "[t] MEDIA-CAR: Wi-Fi tunnel <- \"Some Song\" / \"Some Artist\" status=2 pos=38s/264s app=Player\n" +
                    "[t] MEDIA: no active session\nvin WBATEST1234567890 end",
            )
        assertFalse(out, out.contains("Some") || out.contains("WBATEST"))
        assertTrue(out, out.contains("playing=true") && out.contains("status=2 pos=38s/264s") && out.contains("no active session"))
    }
}
