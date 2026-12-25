package io.github.ezn24.droidcar.bt

import android.content.Context
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol

/**
 * Who starts the iAP2 Bluetooth link with a car. Audi MIB3 needs the phone to drop HFP / A2DP, dial and speak first. The
 * CFMOTO 1000MT-X (issue #1) dials the phone itself and speaks first, but only on a fresh Bluetooth link and with those
 * profiles up. Toyota's Wildlander takes our call on a fresh link and then speaks first. So the order is learned per car
 * from what it does, not from its brand (docs/CARPLAY-PROJECT-SURVEY.md).
 */
enum class LinkOrder {
    /** Nothing known yet: [LinkOrderPolicy] tries the gentle ways first, then the old one. */
    UNKNOWN,

    /** The phone drops the other profiles, dials and speaks first. */
    PHONE_FIRST,

    /** The car dials and speaks first; the phone keeps its profiles, waits, and only answers. */
    CAR_FIRST,

    /** The phone dials as soon as the car's Bluetooth is up, and the car speaks first. */
    PHONE_DIALS,

    /** Stored only: the car dialled or hung up in a way that suggests [CAR_FIRST], not proven by a link. */
    CAR_FIRST_GUESS,
}

/**
 * What to do next with a car, without Android types (unit tested).
 *
 * A car that never worked goes through these, each on a link that came up after our service was published:
 * 1. wait [GRACE_MILLIS] for the car to dial, then dial once without speaking;
 * 2. restart the phone's Bluetooth for a fresh link (through Shizuku, at most [MAX_RESTARTS] times per connection);
 * 3. on that link dial at once, without speaking;
 * 4. the old way (drop profiles, dial, speak) for [OLD_WAY_MILLIS], then again from 1. Never for a car that called us.
 * A car that calls and hangs up may call again on the same link (an iPhone's first pairing: 8 calls over 20 s before the one
 * that worked), so it gets [RENEW_AFTER_MILLIS] before a new link. Restarts share one small budget: five quick ones in a row
 * made the CFMOTO stop answering (cfraz89/slipstream), eight of ours brought nothing (issue #1, 2026-12-08).
 * Only a working link is remembered.
 */
internal class LinkOrderPolicy(
    private val now: () -> Long,
    private val load: (String) -> LinkOrder,
    private val save: (String, LinkOrder) -> Unit,
    /** A car that refuses CarPlay for a while after it was switched on and must be called again and again ([nextPatient]). */
    private val patient: (String) -> Boolean = { false },
) {
    sealed interface Step {
        data object Wait : Step

        /** [listenMillis] 0 = speak first; [dropProfiles] = the old way, HFP / A2DP are disconnected before. */
        data class Dial(
            val listenMillis: Long,
            val dropProfiles: Boolean,
        ) : Step

        /** Answer with [restarted]. */
        data object RestartBluetooth : Step
    }

    /** What the driver can do when our own means are used up ([takeAdvice]). */
    enum class Advice {
        /** The car calls and hangs up: the CFMOTO offers CarPlay again only after it was switched off and on. */
        RESTART_CAR,

        /** The car never called: it may have stored this phone as one without CarPlay. */
        PAIR_AGAIN,

        /**
         * Our call started a pairing from the phone (the car had deleted it): iDrive 6 then keeps the phone as one without
         * CarPlay. That pairing was taken back; the car has to pair from its own menu.
         */
        PAIR_FROM_CAR,

        /** A car that never worked opened its Bluetooth link: it may take a while to call, the driver should not cancel. */
        CAR_LINKED,
    }

    private enum class Stage { CAR_DIALS, DIAL_FRESH, OLD_WAY }

    private class Peer {
        var stage = Stage.CAR_DIALS
        var linkedAt: Long? = null

        /** Our dial of the current link is done: a second one on the same link leads nowhere. */
        var dialledLink = false
        var dialling = false
        var lastDialEnd = 0L
        var nextDialAt = 0L

        /** Since when the car has not been linked while we dial it; 0 = linked or not dialled yet. */
        var awaySince = 0L
        var oldSince = 0L

        /** Since when a [patient] car has been called in this connection without success. */
        var callingSince = 0L
        var waitUntil = 0L
        var restarts = 0

        /** When Bluetooth was restarted our dial of that link was done: the new link is called at once. */
        var turnTaken = false
        var pairedAt = Long.MIN_VALUE / 2
        var firstCarCall = 0L
        var lastCarCall = 0L
        var silentHangUps = 0

        /** The car called and hung up: it only calls again on a new link. */
        var renew = false
        var pairing = false
        var advice: Advice? = null
        val advised = HashSet<Advice>()

        /** A car that worked the old way but kept hanging up in this process. */
        var gentle = false

        /** Our call started a pairing from the phone: no more calls in this connection, the car pairs and calls. */
        var pairFromCar = false
    }

    private val peers = HashMap<String, Peer>()
    private var startedAt = now()
    private var publishedAt = Long.MAX_VALUE

    fun unproven(address: String): Boolean = load(address.uppercase()) !in WORKED

    private fun peer(address: String) = peers.getOrPut(address.uppercase()) { Peer() }

    @Synchronized
    fun order(address: String): LinkOrder {
        val known = load(address.uppercase())
        return if (peer(address).gentle || known == LinkOrder.CAR_FIRST_GUESS) LinkOrder.CAR_FIRST else known
    }

    /** A connection was started: the ladder begins again, links that are up stay known. */
    @Synchronized
    fun started() {
        startedAt = now()
        for (address in peers.keys.toList()) {
            val old = peers[address] ?: continue
            peers[address] =
                Peer().also {
                    it.linkedAt = old.linkedAt
                    it.pairedAt = old.pairedAt
                    it.pairing = old.pairing
                }
        }
    }

    /** Both sides are confirming the code: a call or a Bluetooth restart now would break the pairing. */
    @Synchronized
    fun pairing(
        address: String,
        inProgress: Boolean,
    ) {
        peer(address).pairing = inProgress
    }

    /**
     * Pairing began with this car. Returns true when our own call started it: the car no longer knew the phone, Android
     * paired on the call, and an iDrive 6 keeps a phone paired from the phone as one without CarPlay (issue #3, HyperCar
     * #242 / #266, cp-bridge). The caller takes that pairing back; we stop calling and ask for pairing from the car.
     */
    @Synchronized
    fun bondingStarted(address: String): Boolean {
        val p = peer(address)
        p.pairing = true
        if (!p.dialling) return false
        p.pairFromCar = true
        advise(p, Advice.PAIR_FROM_CAR)
        return true
    }

    /** The car's Bluetooth is connected to the phone right now. */
    @Synchronized
    fun isLinked(address: String): Boolean = peers[address.uppercase()]?.linkedAt != null

    /** Each kind once per connection. */
    @Synchronized
    fun takeAdvice(address: String): Advice? = peer(address).let { p -> p.advice.also { p.advice = null } }

    private fun advise(
        p: Peer,
        advice: Advice,
    ) {
        if (p.advised.add(advice)) p.advice = advice
    }

    /** The car was paired just now: it may be asking the driver which projection to use. */
    @Synchronized
    fun paired(address: String) {
        peer(address).let {
            it.pairing = false
            it.pairedAt = now()
        }
    }

    /** Our services are visible from now on. A car looks for them when its Bluetooth connects, not later. */
    @Synchronized
    fun published() {
        publishedAt = now()
    }

    @Synchronized
    fun unpublished() {
        publishedAt = Long.MAX_VALUE
    }

    @Synchronized
    fun linkUp(address: String) {
        val p = peer(address)
        p.linkedAt = now()
        // issue #3: the only link the car opened itself was cancelled by hand 10 s later
        if (!p.dialling && load(address.uppercase()) !in WORKED) advise(p, Advice.CAR_LINKED)
        p.dialledLink = p.dialling
        // A link our own call opened says nothing about the car
        if (!p.dialling) p.nextDialAt = 0L
        p.awaySince = 0L
    }

    @Synchronized
    fun linkDown(address: String) {
        val p = peer(address)
        p.linkedAt = null
        p.dialledLink = false
        p.renew = false
        p.nextDialAt = maxOf(p.nextDialAt, now() + UNLINKED_GRACE_MILLIS)
    }

    /** The car is connected although we saw no event: the link is older than this process. */
    @Synchronized
    fun linkSeen(address: String) {
        val p = peer(address)
        if (p.linkedAt == null) p.linkedAt = 0L
    }

    /** The link came up less than [QUIET_AFTER_LINK_MILLIS] ago: a device search would slow the car down. */
    @Synchronized
    fun justLinked(address: String): Boolean = peer(address).linkedAt?.let { now() - it < QUIET_AFTER_LINK_MILLIS } == true

    // CFMOTO #1: leave existing profiles alone and give the bike the first call on every ACL.
    // A silent incoming call is not an invitation to restart Bluetooth or scan RFCOMM channels.
    @Synchronized
    fun nextCfMoto(address: String): Step {
        val p = peer(address)
        val link = p.linkedAt ?: return Step.Wait
        if (publishedAt == Long.MAX_VALUE || p.pairing || p.pairFromCar || p.dialling || p.dialledLink) return Step.Wait
        val since = maxOf(startedAt, publishedAt, link, p.lastCarCall, p.pairedAt)
        if (now() - since < GRACE_MILLIS) return Step.Wait
        p.dialledLink = true
        return dial(p, LISTEN_CAR_FIRST_MILLIS)
    }

    /** Dual-mode boxes can spend the whole HFP inquiry deciding which service to offer.
     * Keep the listener and HFP up. Never cycle the radio or disconnect a profile for an unproven box. */
    @Synchronized
    fun nextHeyincar(address: String): Step {
        val p = peer(address)
        val t = now()
        if (publishedAt == Long.MAX_VALUE || p.pairing || p.pairFromCar || p.dialling || t < p.waitUntil) return Step.Wait
        val since = maxOf(publishedAt, p.linkedAt ?: publishedAt, p.pairedAt, p.lastCarCall)
        if (t - since < GRACE_MILLIS || t < p.nextDialAt || (p.lastDialEnd > 0 && t - p.lastDialEnd < REDIAL_MILLIS)) return Step.Wait
        p.nextDialAt = t + REDIAL_MILLIS
        return dial(p, LISTEN_DIAL_MILLIS)
    }

    @Synchronized
    fun next(
        address: String,
        canRestart: () -> Boolean,
    ): Step {
        val known = load(address.uppercase())
        val p = peer(address)
        if (known == LinkOrder.PHONE_FIRST && !p.gentle) return OLD
        val t = now()
        val proven = known == LinkOrder.CAR_FIRST || known == LinkOrder.PHONE_DIALS
        if (p.stage == Stage.OLD_WAY) {
            if (t - p.oldSince < OLD_WAY_MILLIS) return OLD
            p.stage = Stage.CAR_DIALS
            p.waitUntil = t + CAR_TURN_MILLIS
        }
        if (publishedAt == Long.MAX_VALUE || t < p.waitUntil || p.pairing || p.pairFromCar) return Step.Wait
        val justPaired = t - p.pairedAt < PAIRED_MILLIS
        val caller = p.firstCarCall > 0L
        if (p.renew) {
            if (t - p.lastCarCall < RENEW_AFTER_MILLIS || justPaired) return Step.Wait
            p.renew = false
            if (p.restarts < MAX_RESTARTS && canRestart()) return Step.RestartBluetooth
            advise(p, Advice.RESTART_CAR)
        }
        val link = p.linkedAt
        if (link == null) {
            // A link we open keeps the car from opening its own, which is the one some cars use (CFMOTO, iDrive 6)
            if (p.nextDialAt == 0L) p.nextDialAt = t + if (proven) GRACE_MILLIS else UNLINKED_GRACE_MILLIS
            if (t < p.nextDialAt) return Step.Wait
            // Bluetooth was restarted and the car did not come back by itself
            if (p.stage == Stage.DIAL_FRESH && !proven) return oldWay(address, p, t)
            if (p.awaySince == 0L) p.awaySince = t
            p.nextDialAt = t + if (proven) REDIAL_MILLIS else awayDialMillis(t - p.awaySince)
            return dial(p, if (proven || caller) LISTEN_CAR_FIRST_MILLIS else LISTEN_DIAL_MILLIS)
        }
        val fresh = link >= publishedAt - FRESH_SLACK_MILLIS
        if (known == LinkOrder.PHONE_DIALS && !caller && patient(address)) return nextPatient(p, t, justPaired, canRestart)
        val atOnce = p.stage == Stage.DIAL_FRESH || known == LinkOrder.PHONE_DIALS
        if (atOnce && fresh && !p.dialledLink && !caller) return dialOnce(p)
        if (justPaired) {
            // The car may be asking the driver which projection to use, and an iDrive 6 dropped the link 1 s after our call
            // (issue #3): few calls, no restart
            if (t - maxOf(link, p.pairedAt, p.lastCarCall, p.lastDialEnd) < PAIRED_CALL_MILLIS) return Step.Wait
            return dialOnce(p)
        }
        val since = maxOf(link, publishedAt, p.lastCarCall, p.lastDialEnd - GRACE_MILLIS + AFTER_DIAL_MILLIS)
        if (t - since < GRACE_MILLIS) return Step.Wait
        // The car has had its turn on this link
        if (fresh && !p.dialledLink) return dialOnce(p)
        if (p.restarts < MAX_RESTARTS && canRestart()) {
            p.turnTaken = p.dialledLink
            return Step.RestartBluetooth
        }
        // A car that called us wants to start by itself: dropping its profiles only cost the CFMOTO its links (issue #1)
        if (proven || caller) {
            if (caller) advise(p, Advice.RESTART_CAR)
            if (t < p.nextDialAt) return Step.Wait
            p.nextDialAt = t + CALLER_REDIAL_MILLIS
            return dial(p, LISTEN_CAR_FIRST_MILLIS)
        }
        return if (p.dialledLink) oldWay(address, p, t) else dialOnce(p)
    }

    /**
     * A Volkswagen that worked before refuses the phone's call for the first 20-40 s after it was switched on: it hangs up
     * within 3-60 ms, drops the Bluetooth link 2-3 s later and links again. A Golf (VW3801) with HyperCar took the third
     * call after 21 s and the sixth after 36 s, on two occasions, without being paired again (fw867/hypercar#428, log of
     * 2026-12-21). DroidCar called once per link and restarted the phone's Bluetooth after 8 s, so on the VW3263 of issue
     * #14 it never got through and the owner paired again each time. So: a call every [PATIENT_CALL_MILLIS], also on the
     * same link, and a Bluetooth restart only once, after [PATIENT_RESTART_MILLIS] of refusals.
     */
    private fun nextPatient(
        p: Peer,
        t: Long,
        justPaired: Boolean,
        canRestart: () -> Boolean,
    ): Step {
        if (p.callingSince == 0L) p.callingSince = t
        if (p.dialledLink && t - p.lastDialEnd < PATIENT_CALL_MILLIS) return Step.Wait
        val calling = t - p.callingSince
        if (p.dialledLink) advise(p, Advice.CAR_LINKED)
        if (calling >= PATIENT_RESTART_MILLIS && !justPaired) {
            if (p.restarts == 0 && canRestart()) return Step.RestartBluetooth
            if (calling >= PATIENT_GIVE_UP_MILLIS) advise(p, Advice.PAIR_AGAIN)
        }
        p.dialledLink = true
        return dial(p, LISTEN_CAR_FIRST_MILLIS)
    }

    /**
     * A car that stays away (driven off, switched off) was paged every 45 s for 1.5 hours, each page 6 s of radio time
     * (2026-12-09): slower the longer it is away. Its own Bluetooth coming back still ends the wait at once.
     */
    private fun awayDialMillis(away: Long): Long =
        when {
            away < AWAY_SLOWER_AFTER_MILLIS -> UNLINKED_DIAL_MILLIS
            away < AWAY_SLOWEST_AFTER_MILLIS -> AWAY_DIAL_MILLIS
            else -> AWAY_LONG_DIAL_MILLIS
        }

    private fun dialOnce(p: Peer): Step {
        p.dialledLink = true
        if (p.firstCarCall > 0L) p.nextDialAt = now() + CALLER_REDIAL_MILLIS
        return dial(p, if (p.firstCarCall > 0L) LISTEN_CAR_FIRST_MILLIS else LISTEN_DIAL_MILLIS)
    }

    private fun dial(
        p: Peer,
        listenMillis: Long,
    ): Step {
        p.dialling = true
        return Step.Dial(listenMillis, dropProfiles = false)
    }

    private fun oldWay(
        address: String,
        p: Peer,
        t: Long,
    ): Step {
        p.stage = Stage.OLD_WAY
        p.oldSince = t
        p.firstCarCall = 0L
        advise(p, Advice.PAIR_AGAIN)
        if (load(address.uppercase()) == LinkOrder.CAR_FIRST_GUESS) save(address.uppercase(), LinkOrder.UNKNOWN)
        return OLD
    }

    /** A dial ended, refused or after the channel closed. */
    @Synchronized
    fun dialEnded(address: String) {
        val p = peer(address)
        p.dialling = false
        p.lastDialEnd = now()
    }

    @Synchronized
    fun restarted(
        address: String,
        ok: Boolean,
    ) {
        val p = peer(address)
        if (!ok) {
            p.restarts = MAX_RESTARTS
            return
        }
        p.restarts++
        // Its turn on a fresh link brought nothing and it never called: next time we call at once
        if (p.turnTaken && p.firstCarCall == 0L) p.stage = Stage.DIAL_FRESH
        for (other in peers.values) {
            other.linkedAt = null
            other.dialledLink = false
        }
        p.nextDialAt = now() + RELINK_MILLIS
    }

    /** The car opened a channel to the phone. */
    @Synchronized
    fun carCalled(address: String) {
        val p = peer(address)
        p.lastCarCall = now()
        p.renew = false
        if (p.stage == Stage.OLD_WAY) p.stage = Stage.CAR_DIALS
        if (p.firstCarCall == 0L) p.firstCarCall = p.lastCarCall
        if (load(address.uppercase()) == LinkOrder.UNKNOWN) save(address.uppercase(), LinkOrder.CAR_FIRST_GUESS)
    }

    /** The link came up; [carSpokeFirst] = the car opened the negotiation and we answered, [carDialled] = on its channel. */
    @Synchronized
    fun linked(
        address: String,
        carSpokeFirst: Boolean,
        carDialled: Boolean,
    ) {
        val old = peers[address.uppercase()]
        peers[address.uppercase()] =
            Peer().also {
                it.linkedAt = old?.linkedAt
                // A link that came up after a pairing still keeps the pairing's quiet time: the VW3263 of issue #14
                // linked 2 s after it was paired, dropped that link 26 s later, and the Bluetooth restart 3 s after it
                // cost the new pairing (the next link failed with BREDR_AUTH_FAILURE and Android removed the bond)
                old?.let { o -> it.pairedAt = o.pairedAt }
                it.dialledLink = true
                it.lastDialEnd = now()
            }
        // A channel the car opened and on which we had to speak (test benches) proves neither way
        if (carDialled && !carSpokeFirst) return
        val order =
            when {
                !carSpokeFirst -> LinkOrder.PHONE_FIRST
                carDialled -> LinkOrder.CAR_FIRST
                else -> LinkOrder.PHONE_DIALS
            }
        save(address.uppercase(), order)
    }

    /**
     * The car closed an open channel. Only a quick close without a single byte after we spoke counts: that is the answer to
     * the old way. Returns true when the car gets its turn because of it.
     */
    @Synchronized
    fun hungUp(
        address: String,
        elapsedMillis: Long,
        receivedBytes: Long,
        weSpokeFirst: Boolean,
    ): Boolean {
        val p = peer(address)
        if (p.firstCarCall > 0L && !weSpokeFirst) p.renew = true
        if (receivedBytes > 0 || elapsedMillis > SILENT_HANG_UP_MILLIS || !weSpokeFirst) return false
        if (load(address.uppercase()) == LinkOrder.PHONE_FIRST && !p.gentle) {
            // A car that worked the old way gets the benefit of the doubt: it also hangs up while its own stack restarts
            if (++p.silentHangUps < KNOWN_CAR_HANG_UPS) return false
            p.gentle = true
        } else if (p.stage != Stage.OLD_WAY) {
            return false
        }
        p.stage = Stage.CAR_DIALS
        p.dialledLink = false
        p.waitUntil = if (p.restarts < MAX_RESTARTS) 0L else now() + CAR_TURN_MILLIS
        return true
    }

    companion object {
        private val OLD = Step.Dial(listenMillis = 0L, dropProfiles = true)

        private val BMW_HEAD_UNIT = Regex("""^BMW[ _-]?\d{3,}""", RegexOption.IGNORE_CASE)

        /**
         * A BMW head unit (Bluetooth name "BMW 83166") that never worked with our call is not dialled at all: it opens the
         * link and calls the phone's iAP2 service itself. HyperCar never dials BMWs (`allowOutboundIap2=false`), a G32 iDrive 6
         * connected only that way ("dialling the car from the phone always failed", fw867/hypercar#242), and in issue #3 our
         * dial made Android pair the phone while the car was not waiting for one. A BMW where our call worked keeps it.
         */
        fun waitsForItsCall(
            name: String?,
            order: LinkOrder,
        ): Boolean =
            name != null && BMW_HEAD_UNIT.containsMatchIn(name.trim()) && order != LinkOrder.PHONE_FIRST && order != LinkOrder.PHONE_DIALS

        /** Orders stored once CarPlay worked on a car (a hang-up alone stores only the guess). */
        private val WORKED = setOf(LinkOrder.PHONE_FIRST, LinkOrder.CAR_FIRST, LinkOrder.PHONE_DIALS)

        /** Time a car gets to dial in before the phone does (slipstream and HyperCar both use 8 s; the CFMOTO took 2.7 s). */
        const val GRACE_MILLIS = 8_000L

        /** A link this much older than our service still counts as fresh: the car asks for services after 0.7 s and more. */
        const val FRESH_SLACK_MILLIS = 500L

        fun isCfMoto(name: String?): Boolean = name?.trim()?.startsWith("CFMOTO-", ignoreCase = true) == true

        const val MAX_RESTARTS = 2

        /** For a car that called and hung up to call again on the same link. */
        const val RENEW_AFTER_MILLIS = 20_000L

        /** For the car to come back after the phone's Bluetooth was restarted. */
        const val RELINK_MILLIS = 30_000L

        /**
         * After pairing the car keeps its Bluetooth link this long, with a call every [PAIRED_CALL_MILLIS] and no
         * Bluetooth restart. Two minutes (was one): the car may be asking the driver which projection to use.
         */
        const val PAIRED_MILLIS = 120_000L
        const val PAIRED_CALL_MILLIS = 20_000L

        /** See [nextPatient]: HyperCar calls every 3 s; the two calls that got through came 21 and 36 s after the first link. */
        const val PATIENT_CALL_MILLIS = 3_000L
        const val PATIENT_RESTART_MILLIS = 120_000L
        const val PATIENT_GIVE_UP_MILLIS = 180_000L
        const val QUIET_AFTER_LINK_MILLIS = 15_000L
        const val AFTER_DIAL_MILLIS = 3_000L
        const val OLD_WAY_MILLIS = 90_000L
        const val CAR_TURN_MILLIS = 30_000L

        /** Between our dials to a car that starts by itself, and to an unknown one whose Bluetooth is not connected. */
        const val REDIAL_MILLIS = 30_000L
        const val CALLER_REDIAL_MILLIS = 60_000L
        const val UNLINKED_GRACE_MILLIS = 20_000L
        const val UNLINKED_DIAL_MILLIS = 45_000L
        const val AWAY_SLOWER_AFTER_MILLIS = 10 * 60_000L
        const val AWAY_SLOWEST_AFTER_MILLIS = 30 * 60_000L
        const val AWAY_DIAL_MILLIS = 2 * 60_000L
        const val AWAY_LONG_DIAL_MILLIS = 5 * 60_000L

        /** The CFMOTO hung up after 11-180 ms. */
        const val SILENT_HANG_UP_MILLIS = 3_000L
        const val KNOWN_CAR_HANG_UPS = 3

        /** Listening before speaking on a channel we opened (the Wildlander spoke after 0.1-2.4 s) ... */
        const val LISTEN_DIAL_MILLIS = 4_000L

        /** ... on one an unknown car opened, and with a car known to speak first (an iPhone waited 6 s for the CFMOTO). */
        const val LISTEN_UNKNOWN_MILLIS = 8_000L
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
                    patient = { address -> StandbyServices.appliesTo(app, address) },
                ).also { policy = it }
            }
        }

    /** The car projected over CarPlay at least once. Those known before this memory existed all did so the old way. */
    internal fun workedBefore(
        context: Context,
        address: String?,
    ): Boolean =
        address != null &&
            runCatching {
                io.github.ezn24.droidcar.cars.KnownCars
                    .list(context)
                    .any { it.protocol == ConnectProtocol.CARPLAY && it.key.equals(address, ignoreCase = true) }
            }.getOrDefault(false)
}
