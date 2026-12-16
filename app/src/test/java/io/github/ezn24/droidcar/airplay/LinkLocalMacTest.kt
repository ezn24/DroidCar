package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Inet6Address
import java.net.InetAddress

class LinkLocalMacTest {
    private fun v6(text: String) = InetAddress.getByName(text) as Inet6Address

    @Test
    fun eui64LinkLocalGivesTheInterfaceMac() {
        // slipstream on the FA85 (issue #1): link-local fe80::4c96:b6ff:fe1a:16c2 on wlan0, MAC 4E:96:B6:1A:16:C2
        assertEquals("4E:96:B6:1A:16:C2", macFromLinkLocal(v6("fe80::4c96:b6ff:fe1a:16c2")))
        assertEquals("4A:76:7C:04:98:7E", macFromLinkLocal(v6("fe80::4876:7cff:fe04:987e")))
    }

    @Test
    fun addressesWithoutAMacGiveNothing() {
        // stable-random / privacy link-local: no ff:fe in the middle
        assertNull(macFromLinkLocal(v6("fe80::1c2b:3a4d:5e6f:7081")))
        // global address, even in EUI-64 form
        assertNull(macFromLinkLocal(v6("2001:db8::4c96:b6ff:fe1a:16c2")))
    }
}
