package io.github.ezn24.droidcar.bt

import io.github.ezn24.droidcar.HeadUnitProfile

/** Issue #1. Use the receiver's own identifiers, never the previous session's cached model. */
internal object CfMotoPolicy {
    fun usableLink(
        iface: String?,
        addresses: List<java.net.InetAddress>,
    ): Boolean =
        !iface.isNullOrBlank() &&
            addresses.any {
                !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress &&
                    (it is java.net.Inet4Address || it.isLinkLocalAddress)
            }

    fun earlyAvailability(
        model: String?,
        vehicle: ByteArray?,
        receivesAvailability: Boolean,
        sendsStart: Boolean,
    ): Boolean =
        // Model alone on purpose: whether the iAP2 identity carries CHUANGRUI as maker is not known (only /info's does).
        HeadUnitProfile.CFMOTO_FA85.isModel(model) &&
            receivesAvailability &&
            sendsStart &&
            vehicle?.toString(Charsets.ISO_8859_1)?.contains("CFMOTO_BT") == true

    fun scopedHotspot(
        identified: Boolean,
        ssid: String?,
    ): Boolean = identified && LinkOrderPolicy.isCfMoto(ssid)

    fun keepHandoff(
        ssid: String,
        encrypted: Boolean,
        cancelled: Boolean,
    ): Boolean = LinkOrderPolicy.isCfMoto(ssid) && encrypted && !cancelled

    fun canReuse(
        ssid: String,
        liveWifi: () -> Boolean,
    ): Boolean = !LinkOrderPolicy.isCfMoto(ssid) || liveWifi()

    /** Only a lost network invalidates the control connection. An ordinary event-port refusal is not enough. */
    fun lostDuringEvent(
        ssid: String,
        encrypted: Boolean,
        error: String?,
        networkChanged: () -> Boolean,
    ): Boolean =
        encrypted &&
            LinkOrderPolicy.isCfMoto(ssid) &&
            error != null &&
            (error.contains("ENONET") || networkChanged())

    /** Android may parcel the same Network into distinct objects for onAvailable and onLost. */
    fun <T : Any> claimLostNetwork(
        bound: java.util.concurrent.atomic.AtomicReference<T?>,
        lost: T,
    ): Boolean {
        val current = bound.get() ?: return false
        return current == lost && bound.compareAndSet(current, null)
    }

    fun retryEvent(
        originalSsid: String,
        currentSsid: String,
        active: Boolean,
        alreadyRetried: Boolean,
    ): Boolean = active && !alreadyRetried && originalSsid == currentSsid && LinkOrderPolicy.isCfMoto(currentSsid)

    fun shouldRebind(
        ssid: String,
        reason: String?,
        alreadyTried: Boolean,
    ): Boolean = !alreadyTried && LinkOrderPolicy.isCfMoto(ssid) && reason?.contains("ENONET") == true
}
