package io.github.ezn24.droidcar.net

/**
 * When to connect AirPlay: after the head unit's invitation, or without one for models that never send it. Times in ms of
 * one clock, 0 = has not happened (pure, unit tested).
 *
 * A VW that is connected before it invited closes the session right after SETUP, or answers without its displays (issue #2;
 * Passat VW4211 in wangxso/mcarplay: 5 of 7 connections, the two good ones followed an invitation by 7 and 13 s, one
 * 42 s old was refused). Being visible in mDNS says nothing about that, and the car can only invite once it sees us.
 */
internal object InviteWait {
    /** An older invitation no longer counts. */
    const val FRESH_MILLIS = 20_000L

    /** For the invitation, from the moment both sides can see each other (the VW took 0.1-1 s). */
    const val GRACE_MILLIS = 3_000L

    /** Nothing seen at all: go on with the gateway address. */
    const val BLIND_MILLIS = 4_000L

    /** Never longer than this: an Audi closes its AirPlay window 21 s after 0x4301. */
    const val MAX_MILLIS = 8_000L

    enum class Decision { WAIT, INVITED, NOT_INVITED, BLIND }

    fun decide(
        now: Long,
        startedAt: Long,
        invitedAt: Long,
        carSeenAt: Long,
        weVisibleAt: Long,
    ): Decision =
        when {
            invitedAt > 0L && now - invitedAt <= FRESH_MILLIS -> Decision.INVITED
            carSeenAt == 0L -> if (now - startedAt >= BLIND_MILLIS) Decision.BLIND else Decision.WAIT
            weVisibleAt > 0L && now - maxOf(carSeenAt, weVisibleAt, startedAt) >= GRACE_MILLIS -> Decision.NOT_INVITED
            now - startedAt >= MAX_MILLIS -> Decision.NOT_INVITED
            else -> Decision.WAIT
        }
}
