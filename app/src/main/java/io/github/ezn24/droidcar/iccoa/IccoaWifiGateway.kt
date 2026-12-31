/*
 * Ported from FT (https://github.com/OneAboveAll1964/ft-app), Copyright 2026 OneAboveAll1964,
 * licensed under the Apache License, Version 2.0; see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.iccoa

import java.net.Inet4Address
import java.net.InetAddress

internal object IccoaWifiGateway {
    /** A unicast address other than zero. Android refuses a multicast BSSID, and no access point has 00:00:00:00:00:00. */
    fun usableBssid(mac: String): Boolean {
        if (!mac.matches(Regex("[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}"))) return false
        val bytes = mac.split(':').map { it.toInt(16) }
        return bytes[0] and 1 == 0 && bytes.any { it != 0 }
    }

    /** Android DhcpInfo stores IPv4 integers in little-endian byte order. */
    fun fromDhcp(
        local: Inet4Address,
        prefix: Int,
        dhcpAddress: Int,
        dhcpGateway: Int,
    ): Inet4Address? {
        fun address(value: Int) = ByteArray(4) { (value ushr (it * 8)).toByte() }

        fun number(bytes: ByteArray) = bytes.fold(0L) { result, byte -> (result shl 8) or (byte.toLong() and 255) }
        if (prefix !in 1..31 || !local.address.contentEquals(address(dhcpAddress))) return null
        val peer = InetAddress.getByAddress(address(dhcpGateway)) as Inet4Address
        val first = peer.address[0].toInt() and 255
        if (first !in 1..223 || peer.isLoopbackAddress || peer == local) return null
        val mask = (0xffffffffL shl (32 - prefix)) and 0xffffffffL
        val host = number(local.address)
        val gateway = number(peer.address)
        if ((host and mask) != (gateway and mask)) return null
        if (prefix < 31 && ((gateway and mask) == gateway || (gateway or mask) == 0xffffffffL)) return null
        return peer
    }
}
