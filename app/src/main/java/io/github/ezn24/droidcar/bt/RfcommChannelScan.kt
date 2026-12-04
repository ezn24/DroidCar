package io.github.ezn24.droidcar.bt

import android.content.Context

/**
 * Fallback for head units that hide their iAP2 SDP record from non-Apple phones (upstream shaonialife/cardeck#33,
 * motorcycle screen DIRECT-D850: HCI snoop showed the SDP search for ...caff answered with an empty attribute list,
 * so `createRfcommSocketToServiceRecord` resolved channel -1, while a real iPhone connects). The RFCOMM server may
 * still listen; the only way to find it without SDP is to try the channels one by one and keep the one that answers
 * the iAP2 detect marker. Pure parts live here for tests; the socket work is in [Iap2BluetoothClient]. (unverified on
 * a real car)
 */
object RfcommChannelScan {
    /** RFCOMM server channels are 1..30. */
    val ALL_CHANNELS = 1..30

    /** iAP2 detect marker ([io.github.ezn24.droidcar.iap2.Iap2LinkEngine] MARKER); accessories echo it. */
    val DETECT = byteArrayOf(0xFF.toByte(), 0x55, 0x02, 0x00, 0xEE.toByte(), 0x10)

    /** How long one channel gets to answer the marker. */
    const val ANSWER_TIMEOUT_MILLIS = 1_500L

    /** A full scan without a hit is not repeated for this long (each closed channel still costs a page). */
    const val RESCAN_AFTER_MILLIS = 60_000L

    private const val PREFS = "bt_rfcomm_channels"

    /** Order to try: the channel that worked before first, then the rest. */
    fun order(remembered: Int?): List<Int> {
        val rest = ALL_CHANNELS.toList()
        return if (remembered != null && remembered in ALL_CHANNELS) listOf(remembered) + (rest - remembered) else rest
    }

    /**
     * Whether bytes read after sending [DETECT] come from an iAP2 peer: the echoed marker, or an iAP2 link packet
     * (start of packet 0xFF 0x5A) if the head unit jumped straight to SYN. Anything else (AT commands from a
     * hands-free channel, OBEX, silence) is not iAP2.
     */
    fun looksLikeIap2(
        bytes: ByteArray,
        length: Int = bytes.size,
    ): Boolean {
        for (i in 0 until length - 1) {
            if (bytes[i] != 0xFF.toByte()) continue
            val next = bytes[i + 1]
            if (next == 0x5A.toByte()) return true
            if (next == 0x55.toByte() &&
                i + DETECT.size <= length &&
                DETECT.indices.all { bytes[i + it] == DETECT[it] }
            ) {
                return true
            }
        }
        return false
    }

    fun remembered(
        context: Context,
        address: String,
    ): Int? =
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(address.uppercase(), 0)
            .takeIf { it in ALL_CHANNELS }

    fun remember(
        context: Context,
        address: String,
        channel: Int,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(address.uppercase(), channel)
            .apply()
    }
}
