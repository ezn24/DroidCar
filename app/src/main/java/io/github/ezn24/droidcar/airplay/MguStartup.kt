package io.github.ezn24.droidcar.airplay

internal fun mguCommandBytes(body: ByteArray): ByteArray? {
    if (body.isEmpty() || body.size > 131072) return null
    val command = runCatching { BinaryPlist.parse(body) as? Map<*, *> }.getOrNull() ?: return null
    if (command["type"] != "iAPSendMessage") return null
    val params = command["params"] as? Map<*, *> ?: return null
    return (params["data"] as? ByteArray)?.takeIf { it.size in 1..65535 }
}

/** The MGU can accept video while the control session is still waiting for its first certificate. */
internal class MguStartup {
    private var display = false
    private var control = false
    private var handoff = false

    @Volatile
    var ready = false
        private set

    @Synchronized
    fun markReady(
        displayAttached: Boolean = false,
        controlComplete: Boolean = false,
    ): Boolean {
        display = display || displayAttached
        control = control || controlComplete
        if (ready || !display || !control) return false
        ready = true
        return true
    }

    @Synchronized
    fun claimHandoff(
        recorded: Boolean,
        modesAccepted: Boolean,
        validIdentity: Boolean,
    ): Boolean {
        if (handoff || !recorded || !modesAccepted || !validIdentity) return false
        handoff = true
        return true
    }
}
