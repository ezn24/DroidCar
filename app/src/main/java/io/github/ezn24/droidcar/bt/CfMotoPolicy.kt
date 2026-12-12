package io.github.ezn24.droidcar.bt

/** Issue #1. Use the receiver's own identifiers, never the previous session's cached model. */
internal object CfMotoPolicy {
    fun earlyAvailability(
        model: String?,
        vehicle: ByteArray?,
        receivesAvailability: Boolean,
        sendsStart: Boolean,
    ): Boolean =
        model?.trim() == "FA85" &&
            receivesAvailability &&
            sendsStart &&
            vehicle?.toString(Charsets.ISO_8859_1)?.contains("CFMOTO_BT") == true

    fun keepHandoff(
        ssid: String,
        encrypted: Boolean,
        cancelled: Boolean,
    ): Boolean = LinkOrderPolicy.isCfMoto(ssid) && encrypted && !cancelled

    fun canReuse(
        ssid: String,
        liveWifi: () -> Boolean,
    ): Boolean = !LinkOrderPolicy.isCfMoto(ssid) || liveWifi()

    fun shouldRebind(
        ssid: String,
        reason: String?,
        alreadyTried: Boolean,
    ): Boolean = !alreadyTried && LinkOrderPolicy.isCfMoto(ssid) && reason?.contains("ENONET") == true
}
