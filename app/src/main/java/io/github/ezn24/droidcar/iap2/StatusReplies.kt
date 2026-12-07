package io.github.ezn24.droidcar.iap2

/**
 * Answers to the status subscriptions a car sends on the Bluetooth control session, which were only logged before: power
 * (0xAE00), mobile network (0x4157), calls (0x4154) and call lists (0x4170). An iPhone always answers them. Network, call
 * and list replies are the "nothing there" state captured from an iPhone, cut down to the parameters the car asked for
 * (facts checked against CarPToCarL and HyperCar, read only).
 */
internal object StatusReplies {
    const val POWER_UPDATE = 0xAE01
    const val STOP_POWER_UPDATES = 0xAE02
    const val COMMUNICATIONS_UPDATE = 0x4158
    const val CALL_STATE_UPDATE = 0x4155
    const val START_LIST_UPDATES = 0x4170
    const val LIST_UPDATE = 0x4171

    private const val CSM_HEADER_BYTES = 6

    /** [state]: 0 = not charging, 1 = charging, 2 = full. */
    data class Battery(
        val plugged: Boolean,
        val state: Int,
        val percent: Int,
    )

    /** Complete reply frame for a subscription, or null when [messageId] is none of them. */
    fun replyTo(
        messageId: Int,
        requestBody: ByteArray,
        communicationsIdle: ByteArray,
        battery: Battery?,
    ): ByteArray? {
        val wanted = wantedIds(requestBody)
        return when (messageId) {
            Iap2MessageIds.START_POWER_UPDATES -> battery?.let { power(requestBody, it) }
            Iap2MessageIds.START_COMMUNICATIONS_UPDATES -> {
                val idle = communicationsIdle.copyOfRange(CSM_HEADER_BYTES, communicationsIdle.size)
                val body =
                    Iap2Csm
                        .parseParams(idle)
                        .filter { wanted.isEmpty() || it.id in wanted }
                        .fold(ByteArray(0)) { out, p -> out + Iap2Csm.param(p.id, p.value) }
                Iap2Csm.encode(COMMUNICATIONS_UPDATE, body)
            }
            // Parameter 2 = call state, 0 = no call: it is what says "nothing", so it goes out whatever was asked
            Iap2MessageIds.START_CALL_STATE_UPDATES -> Iap2Csm.encode(CALL_STATE_UPDATE, Iap2Csm.u8(2, 0))
            START_LIST_UPDATES -> Iap2Csm.encode(LIST_UPDATE, emptyLists(wanted))
            else -> null
        }
    }

    /** 0xAE01: 4 = power the accessory gives, 5 = charging state, 6 = charge level. */
    fun power(
        requestBody: ByteArray,
        battery: Battery,
    ): ByteArray {
        val wanted = wantedIds(requestBody)

        fun asked(id: Int) = wanted.isEmpty() || id in wanted
        var body = ByteArray(0)
        if (asked(4)) body += Iap2Csm.u8(4, if (battery.plugged) 1 else 0)
        if (asked(5)) body += Iap2Csm.u8(5, battery.state.coerceIn(0, 2))
        if (asked(6)) body += Iap2Csm.u16(6, battery.percent.coerceIn(0, 100))
        return Iap2Csm.encode(POWER_UPDATE, body)
    }

    private fun wantedIds(requestBody: ByteArray): Set<Int> = Iap2Csm.parseParams(requestBody).map { it.id }.toSet()

    /** Recents are asked for with 1 / 3 / 4 and answered with 0 / 2, favourites with 6 / 8 and answered with 5 / 7. */
    private fun emptyLists(wanted: Set<Int>): ByteArray {
        val recents = wanted.any { it == 1 || it == 3 || it == 4 }
        val favourites = wanted.any { it == 6 || it == 8 }
        val all = !recents && !favourites
        var body = ByteArray(0)
        if (recents || all) body += Iap2Csm.u8(0, 0) + Iap2Csm.u16(2, 0)
        if (favourites || all) body += Iap2Csm.u8(5, 0) + Iap2Csm.u16(7, 0)
        return body
    }
}
