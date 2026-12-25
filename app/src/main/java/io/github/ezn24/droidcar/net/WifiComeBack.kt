package io.github.ezn24.droidcar.net

/** The system itself dropped its Wi-Fi network; the phone's owner choosing another one leaves no such line. */
internal object WifiForcedOff {
    /** Last line of the Wi-Fi history that matters, see [recent]. One dump of ~70,000 lines, so only after a loss. */
    const val COMMAND = "dumpsys wifi | grep 'FRAMEWORK_DISCONNECT reason=' | tail -n 1"
    private val LINE = Regex("""(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.\d+ FRAMEWORK_DISCONNECT reason=DISCONNECT_NETWORK_\w*DISABLED""")

    /** [line] tells of such a drop at most [withinS] seconds before [now] (local time). */
    fun recent(
        line: String,
        now: java.time.LocalDateTime,
        withinS: Long = 20L,
    ): Boolean {
        val (month, day, hour, minute, second) = LINE.find(line)?.destructured ?: return false
        val at =
            runCatching {
                java.time.LocalDateTime.of(now.year, month.toInt(), day.toInt(), hour.toInt(), minute.toInt(), second.toInt())
            }.getOrNull() ?: return false
        return java.time.Duration
            .between(at, now)
            .seconds in -1L..withinS
    }
}

/**
 * Whether a session that ended because the phone left the car's hotspot by itself is started again.
 *
 * S24, 2026-12-25 (and three times the day before): the hotspot had internet when the phone joined and lost it later;
 * about 5 s after the failed check the system disabled that network and moved to another one, with the car still there.
 * The projection died and nothing came back. Connecting again re-enables the network and took 8 s by hand. Limited, as
 * a hotspot that stays without internet is left again and again.
 */
internal class WifiComeBack(
    private val most: Int = 3,
    private val windowMs: Long = 10 * 60_000L,
) {
    private val tries = ArrayDeque<Long>()

    @Synchronized
    fun allow(
        now: Long,
        lostAt: Long,
        carStillConnected: Boolean,
        wifiOn: Boolean,
        onCarHotspot: Boolean,
    ): Boolean {
        if (lostAt <= 0L || now - lostAt > RECENT_MS || !carStillConnected || !wifiOn || onCarHotspot) return false
        while (tries.isNotEmpty() && now - tries.first() > windowMs) tries.removeFirst()
        if (tries.size >= most) return false
        tries.addLast(now)
        return true
    }

    companion object {
        /** The loss is reported within milliseconds of the end of the stream, or up to a TCP timeout before it. */
        const val RECENT_MS = 30_000L
    }
}
