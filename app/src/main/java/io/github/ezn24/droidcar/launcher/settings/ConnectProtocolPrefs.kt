package io.github.ezn24.droidcar.launcher.settings

import android.content.Context

/**
 * Which protocol "Start connection" (and car-entry auto-connect) brings up. Until 2026-12-01 every connect started all
 * of them: CarPlay plus the experimental CarLife (2 RFCOMM servers, 6 TCP listeners, a UDP beacon), ICCOA (an
 * unfiltered low-latency BLE scan) and Android Auto (bonded-device polling with SDP queries), all sharing the radio
 * with CarPlay's Bluetooth and Wi-Fi join. Now only the chosen one runs. (An "All" choice existed for a day and was
 * dropped at the user's request; a stored value from it falls back to CarPlay.)
 */
enum class ConnectProtocol(
    val carPlay: Boolean = false,
    val carLife: Boolean = false,
    val carLink: Boolean = false,
    val androidAuto: Boolean = false,
) {
    CARPLAY(carPlay = true),
    CARLIFE(carLife = true),
    CARLINK(carLink = true),
    ANDROID_AUTO(androidAuto = true),
}

object ConnectProtocolPrefs {
    private const val PREFS = "settings"
    private const val KEY = "connect_protocol"

    fun get(context: Context): ConnectProtocol =
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.let { name -> ConnectProtocol.entries.firstOrNull { it.name == name } }
            ?: ConnectProtocol.CARPLAY

    fun set(
        context: Context,
        protocol: ConnectProtocol,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, protocol.name)
            .apply()
    }
}
