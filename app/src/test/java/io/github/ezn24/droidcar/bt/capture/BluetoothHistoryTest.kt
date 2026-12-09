package io.github.ezn24.droidcar.bt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formats from AOSP (btm_main.cc, shim/acl.cc, port_api.cc), times and addresses made up. */
class BluetoothHistoryTest {
    private val car = "02:00:5E:10:83:B0"
    private val dump =
        """
        Bonded devices:
          XX:XX:XX:XX:83:B0 [BR/EDR] CFMOTO-test
        ----- shim::btm -----
         2026-12-09 14:23:33.100 ACL    Connection successful    : xx:xx:xx:xx:83:b0 classic Remote initiated
         2026-12-09 14:23:33.763 RFCOMM Server started           : xx:xx:xx:xx:83:b0 handle:3 scn:5 dlci:10 mtu:990
         2026-12-09 14:23:33.798 RFCOMM Connection closed        : xx:xx:xx:xx:83:b0 handle:3 scn:5 dlci:10 is_server:true
         2026-12-09 14:23:34.000 ACL    Connection successful    : xx:xx:xx:xx:11:22 classic Local initiated
        ----- shim::acl -----
        peer:xx:xx:xx:xx:83:b0 handle:0x000b is_locally_initiated:false creation_time:2026-12-09 14:23:33.100 teardown_time:2026-12-09 14:23:35.900 disconnect_reason:REMOTE_USER_TERMINATED_CONNECTION(0x13)
          12-09 14:24:01 connected 02:00:5E:10:83:B0 name: Somebody
          12-09 14:24:02 connected 02:00:5E:10:83:B0 "My bike" +15551234567
        """.trimIndent()

    @Test
    fun theCarsConnections() {
        val lines = BluetoothHistory.lines(dump, car)
        assertEquals("2026-12-09 14:23:33.100 ACL Connection successful : car classic Remote initiated", lines[0])
        assertTrue(lines[1], "is_locally_initiated:false" in lines[1] && "REMOTE_USER_TERMINATED" in lines[1])
        assertTrue(lines[3].endsWith("is_server:true"))
        assertEquals("12-09 14:24:02 connected car \"\" #", lines[4])
        assertEquals(5, lines.size)
        assertEquals(2, BluetoothHistory.initiatorLines(lines))
        assertTrue(lines.none { "CFMOTO" in it || "83:b0" in it.lowercase() || "Somebody" in it })
    }

    @Test
    fun samsungsOwnHistory() {
        val samsung =
            """
            12-08 14:10:05.528--[BluetoothSocket]{connect}(27::CONNECTED)(13::00000000-deca-fade-deca-deafdecacaff)(type::1)(01::XX:XX:XX:XX:83:B0)
            12-09 09:43:21.037--BluetoothRemoteDevices -- ACTION_ACL_DISCONNECTED, device is XX:XX:XX:XX:83:B0, reason is 22, transport is 1
            12-09 09:29:46.185--BluetoothSocket -- connect() for dev XX:XX:XX:XX:83:B0 / 4de17a00-52cb-11e6-bdf4-0800200c9a66 / 1
            """.trimIndent()
        val lines = BluetoothHistory.lines(samsung, car)
        assertTrue(lines[0], "<iAP2 in the car>" in lines[0])
        assertTrue(lines[1], "car / <Android Auto> / 1" in lines[1])
        assertTrue(lines[2], "reason is 22 (closed by the phone)" in lines[2])
        assertEquals("yesterday's are left out", 2, BluetoothHistory.lines(samsung, car, since = "12-09 00:00:00").size)
    }

    @Test
    fun manyChannelsDoNotPushOutWhoOpenedTheLink() {
        val noise =
            (0 until 500).joinToString("\n") {
                "12-09 15:%02d:%02d.000--BTD-connect to XX:XX:XX:XX:83:B0".format(
                    it / 60,
                    it % 60,
                ) +
                    " $it"
            }
        val lines = BluetoothHistory.lines("$dump\n$noise", car)
        assertTrue(lines[0].contains("Remote initiated"))
        assertTrue(lines.size < 150)
    }

    @Test
    fun otherDevicesAreNumbered() {
        val lines = BluetoothHistory.lines(dump, null)
        assertTrue(lines[0].contains(": device 1 classic"))
        assertTrue(lines.any { it.contains(": device 2 classic Local initiated") })
        assertEquals(emptyList<String>(), BluetoothHistory.lines(dump, "AA:AA:AA:AA:AA:AA"))
    }

    @Test
    fun callsAndMusicAreLeftOut() {
        val mixed =
            """
            rec[4]: time=12-09 14:59:20.051 processed=Connecting STACK_EVENT: obj=EVENT_TYPE_BRSF[300], device=XX:XX:XX:XX:83:B0
            12-09 14:59:19.899--A2DPSM-Disconnected ConnectionEvent device : XX:XX:XX:XX:83:B0, state : 1
            12-09 14:59:20.284--[BluetoothSocket]{accept}(27::CONNECTED)(type::3)(01::XX:XX:XX:XX:83:B0)
            12-09 14:59:20.290--[BluetoothSocket]{accept}(27::CONNECTED)(type::1)(01::XX:XX:XX:XX:83:B0)
            2026-12-09 14:59:21.746 RFCOMM Connection opened        : xx:xx:xx:xx:83:b0 handle:6 scn:6 dlci:12 mtu:990
            """.trimIndent()
        val lines = BluetoothHistory.lines(mixed, car)
        assertEquals(2, lines.size)
        assertTrue(lines[0], "type::1" in lines[0])
        assertTrue(lines[1], "RFCOMM asked for by the phone : car" in lines[1])
    }

    @Test
    fun aTimeIsNoAddress() {
        assertEquals(emptyList<String>(), BluetoothHistory.lines("2026-12-09 14:23:33.100 connected nobody", null))
    }
}
