package io.github.ezn24.droidcar.video

/**
 * Frame rates for a link that stays slow or a phone that runs hot, for all four protocols (owner, 2026-12-25). It does
 * nothing while neither is the case. In the order of what the driver misses least:
 *  1. [AdaptiveBitrateController] lowers the bitrate, down to its floor;
 *  2. after two congested seconds in a row the cluster picture drops to [CLUSTER_FPS];
 *  3. still congested for two more with the bitrate at its floor: the main picture drops to [SLOW_FPS].
 * Eight clean seconds undo one step. A severely hot phone also gets [SLOW_FPS].
 */
internal class StreamPace(
    private val log: (String) -> Unit = {},
) {
    private var bad = 0
    private var good = 0

    @Volatile var level = 0
        private set

    @Volatile var hot = false
        private set

    /** One second of the main stream's transport feedback. */
    @Synchronized
    fun sample(
        congested: Boolean,
        atFloor: Boolean,
    ) {
        if (congested) {
            good = 0
            bad++
            if (bad >= WORSE_AFTER && (level == 0 || (level == 1 && atFloor))) step(1)
        } else {
            bad = 0
            good++
            if (good >= BETTER_AFTER && level > 0) step(-1)
        }
    }

    private fun step(by: Int) {
        level += by
        bad = 0
        good = 0
        log(
            "VIDEO: " +
                when (level) {
                    0 -> "link recovered, full frame rate"
                    1 -> "link ${if (by > 0) "slow" else "better"}, cluster picture at $CLUSTER_FPS fps"
                    else -> "link still slow at the lowest bitrate, picture at $SLOW_FPS fps"
                },
        )
    }

    /** `PowerManager` thermal status: 3 is severe; back only at 1, so it does not flip around the limit. */
    @Synchronized
    fun thermal(status: Int) {
        val next = if (hot) status >= THERMAL_MODERATE else status >= THERMAL_SEVERE
        if (next == hot) return
        hot = next
        log("VIDEO: phone ${if (hot) "too hot (thermal $status), picture at $SLOW_FPS fps" else "cooled down, full frame rate"}")
    }

    fun main(fps: Int): Int = if (level >= 2 || hot) minOf(fps, SLOW_FPS) else fps

    fun cluster(fps: Int): Int = if (level >= 1 || hot) minOf(fps, CLUSTER_FPS) else fps

    companion object {
        const val SLOW_FPS = 30
        const val CLUSTER_FPS = 10
        const val WORSE_AFTER = 2
        const val BETTER_AFTER = 8
        private const val THERMAL_MODERATE = 2
        private const val THERMAL_SEVERE = 3

        /** Of the running projection (one at a time); a new launcher attach replaces it. */
        @Volatile var current = StreamPace()
    }
}
