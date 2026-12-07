package io.github.ezn24.droidcar.bt

import android.content.Context
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol

/**
 * Who starts the iAP2 Bluetooth link with a car. Audi MIB3 needs the phone to drop HFP / A2DP, dial and speak first;
 * the CFMOTO 1000MT-X (issue #1) hangs up on exactly that: it dials the phone itself while HFP / A2DP are up, and it
 * sends the first bytes (iPhone captures of that bike in cfraz89/slipstream, docs/captures.md). So the order is learned
 * per car from what it does, not from its brand.
 */
enum class LinkOrder {
    /** Nothing known yet: give the car a moment to dial in, listen briefly, then do it the old way. */
    UNKNOWN,

    /** The phone drops the other profiles, dials and speaks first. */
    PHONE_FIRST,

    /** The car dials and speaks first; the phone keeps its profiles, waits, and only answers. */
    CAR_FIRST,

    /** Stored only: [CAR_FIRST] guessed from a silent hang-up, not proven by a link. Given up if the car never dials. */
    CAR_FIRST_GUESS,
}

/**
 * The rules, without Android types (unit tested). [load] / [save] persist what a working link proved, and the first
 * silent hang-up of a car that never worked; everything else lasts for this process only.
 */
internal class LinkOrderPolicy(
    private val now: () -> Long,
    private val load: (String) -> LinkOrder,
    private val save: (String, LinkOrder) -> Unit,
) {
    private class Peer {
        var silentHangUps = 0
        var refusals = 0

        /** CAR_FIRST for this process only (a known car misbehaving, or refusals that prove nothing). */
        var tryingCarFirst = false
        var triedBecauseRefused = false
        var carFirstDials = 0
        var nextDialAt = 0L
    }

    private val peers = HashMap<String, Peer>()

    private fun peer(address: String) = peers.getOrPut(address.uppercase()) { Peer() }

    @Synchronized
    fun order(address: String): LinkOrder {
        if (peer(address).tryingCarFirst) return LinkOrder.CAR_FIRST
        return load(address.uppercase()).let { if (it == LinkOrder.CAR_FIRST_GUESS) LinkOrder.CAR_FIRST else it }
    }

    /** The link came up; [carSpokeFirst] = the car opened the negotiation and we answered. */
    @Synchronized
    fun linked(
        address: String,
        carSpokeFirst: Boolean,
    ) {
        peers.remove(address.uppercase())
        save(address.uppercase(), if (carSpokeFirst) LinkOrder.CAR_FIRST else LinkOrder.PHONE_FIRST)
    }

    /**
     * The car closed an open channel. Only a quick close without a single byte counts: that is the answer to us speaking
     * first. Returns true when this switched the car to CAR_FIRST.
     */
    @Synchronized
    fun hungUp(
        address: String,
        elapsedMillis: Long,
        receivedBytes: Long,
        weSpokeFirst: Boolean,
    ): Boolean {
        val p = peer(address)
        if (receivedBytes > 0 || elapsedMillis > SILENT_HANG_UP_MILLIS || !weSpokeFirst) return false
        if (p.tryingCarFirst) return false
        val known = load(address.uppercase())
        if (known == LinkOrder.CAR_FIRST || known == LinkOrder.CAR_FIRST_GUESS) return false
        p.silentHangUps++
        // A car that worked the old way gets the benefit of the doubt: it also hangs up while its own stack restarts
        if (p.silentHangUps < if (known == LinkOrder.PHONE_FIRST) KNOWN_CAR_HANG_UPS else 1) return false
        p.silentHangUps = 0
        p.tryingCarFirst = true
        p.triedBecauseRefused = false
        p.carFirstDials = 0
        p.nextDialAt = now() + REDIAL_MILLIS
        if (known == LinkOrder.UNKNOWN) save(address.uppercase(), LinkOrder.CAR_FIRST_GUESS)
        return true
    }

    /**
     * An outbound connect failed. A quick refusal means the car is there but does not take the call; a car that is away
     * fails only after the page timeout. After several quick ones the car gets a turn to dial, and if it does not, the
     * old way is tried again. Cars that worked the old way never change over this. Returns true on a switch.
     */
    @Synchronized
    fun refused(
        address: String,
        elapsedMillis: Long,
    ): Boolean {
        val p = peer(address)
        val guess = load(address.uppercase()) == LinkOrder.CAR_FIRST_GUESS
        if (p.tryingCarFirst || guess) {
            // Only a car that is there counts as "had its turn"
            if (elapsedMillis > REFUSAL_MILLIS) return false
            p.carFirstDials++
            if (p.carFirstDials >= if (p.triedBecauseRefused) CAR_FIRST_DIALS else GUESS_DIALS) {
                p.tryingCarFirst = false
                if (guess) save(address.uppercase(), LinkOrder.UNKNOWN)
                p.carFirstDials = 0
                p.refusals = 0
                return true
            }
            return false
        }
        if (load(address.uppercase()) != LinkOrder.UNKNOWN) return false
        if (elapsedMillis > REFUSAL_MILLIS) {
            p.refusals = 0
            return false
        }
        p.refusals++
        if (p.refusals < REFUSALS_TO_WAIT) return false
        p.refusals = 0
        p.tryingCarFirst = true
        p.triedBecauseRefused = true
        p.carFirstDials = 0
        p.nextDialAt = now() + REDIAL_MILLIS
        return true
    }

    /** The car's Bluetooth just came up: it gets [GRACE_MILLIS] to dial before we do. */
    @Synchronized
    fun carAppeared() {
        val at = now() + GRACE_MILLIS
        for (p in peers.values) p.nextDialAt = at
    }

    /** CAR_FIRST cars are dialled rarely (an open channel the car may still use), never in the 3 s rhythm. */
    @Synchronized
    fun mayDialCarFirst(address: String): Boolean {
        val p = peer(address)
        val t = now()
        if (p.nextDialAt == 0L) p.nextDialAt = t + GRACE_MILLIS
        if (t < p.nextDialAt) return false
        p.nextDialAt = t + REDIAL_MILLIS
        return true
    }

    companion object {
        /** Time a car gets to dial in before the phone does (slipstream and HyperCar both use 8 s). */
        const val GRACE_MILLIS = 8_000L

        /** Between our own dials to a car that dials by itself (the CFMOTO retried about every 21 s). */
        const val REDIAL_MILLIS = 30_000L

        /** The CFMOTO hung up after 15-180 ms. */
        const val SILENT_HANG_UP_MILLIS = 3_000L
        const val KNOWN_CAR_HANG_UPS = 3
        const val REFUSAL_MILLIS = 3_000L
        const val REFUSALS_TO_WAIT = 5
        const val CAR_FIRST_DIALS = 3

        /** A guess from a hang-up is the stronger hint: about three minutes before the old way gets another try. */
        const val GUESS_DIALS = 6

        /** Listening before speaking on an incoming channel: an unknown receiver (DiPlay waits for our SYN) ... */
        const val LISTEN_UNKNOWN_MILLIS = 3_000L

        /** ... and a car known to speak first (the iPhone capture shows up to 6 s of silence). */
        const val LISTEN_CAR_FIRST_MILLIS = 12_000L
    }
}

/** Process-wide [LinkOrderPolicy] over prefs. */
object LinkOrders {
    private const val PREFS = "bt_link_order"

    @Volatile private var policy: LinkOrderPolicy? = null

    internal fun of(context: Context): LinkOrderPolicy =
        policy ?: synchronized(this) {
            policy ?: run {
                val app = context.applicationContext
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                LinkOrderPolicy(
                    now = { android.os.SystemClock.elapsedRealtime() },
                    load = { address ->
                        prefs.getString(address, null)?.let { name -> LinkOrder.entries.firstOrNull { it.name == name } }
                            ?: if (workedBefore(app, address)) LinkOrder.PHONE_FIRST else LinkOrder.UNKNOWN
                    },
                    save = { address, order -> prefs.edit().putString(address, order.name).apply() },
                ).also { policy = it }
            }
        }

    /** Cars that projected over CarPlay before this memory existed all did so the old way. */
    private fun workedBefore(
        context: Context,
        address: String,
    ): Boolean =
        runCatching {
            io.github.ezn24.droidcar.cars.KnownCars
                .list(context)
                .any { it.protocol == ConnectProtocol.CARPLAY && it.key.equals(address, ignoreCase = true) }
        }.getOrDefault(false)
}
