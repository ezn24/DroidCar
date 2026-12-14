package io.github.ezn24.droidcar.video

import java.io.OutputStream

/** One per encoder. Only skip submissions before encoding: dropping encrypted frames would break the stream. */
internal class ChairPlayFlow {
    @Volatile private var since = -1L

    @Volatile private var slowUntil = 0L

    fun start(now: Long) {
        since = now
    }

    fun finish(now: Long): Long {
        val delay = (now - since).coerceAtLeast(0L)
        if (delay >= 100) slowUntil = now + 2000
        since = -1L
        return delay
    }

    fun blocked(now: Long): Boolean {
        val start = since
        return start >= 0L && now - start >= 25L
    }

    fun pace(
        now: Long,
        fps: Int,
    ): Int = if (now < slowUntil) minOf(fps, 30) else fps

    fun monitor(
        raw: OutputStream,
        log: (String) -> Unit,
    ): OutputStream =
        object : java.io.FilterOutputStream(raw) {
            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ) {
                start(android.os.SystemClock.uptimeMillis())
                try {
                    raw.write(bytes, offset, length)
                } finally {
                    val elapsed = finish(android.os.SystemClock.uptimeMillis())
                    if (elapsed >= 250L) log("VIDEO: ChairPlay socket write took ${elapsed}ms ($length bytes)")
                }
            }
        }

    companion object {
        fun matches(
            identity: String,
            model: String?,
        ): Boolean = identity.trim().equals("ChairPlay", true) && model.equals("xcertplay", true)
    }
}
