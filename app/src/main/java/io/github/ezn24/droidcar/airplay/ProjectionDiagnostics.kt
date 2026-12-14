package io.github.ezn24.droidcar.airplay

import java.util.concurrent.atomic.AtomicInteger

/** One connection only. Signals from the receiver cannot establish whether it actually displayed a frame. */
internal class ProjectionDiagnostics {
    private val keyRequests = AtomicInteger()
    val syncRequests: Int get() = keyRequests.get()
    private val ui = AtomicInteger()
    private val modes = AtomicInteger()
    val touches = AtomicInteger()

    @Volatile
    var modesAck: Boolean? = null

    fun command(type: Any?) {
        when (type) {
            "forceKeyFrame" -> keyRequests.incrementAndGet()
            "requestUI" -> ui.incrementAndGet()
            "changeModes" -> modes.incrementAndGet()
        }
    }

    fun summary(
        frames: Long,
        keys: Long,
    ): String {
        val requests = keyRequests.get()
        val signal =
            when {
                frames == 0L -> "no video frames sent"
                keys == 0L -> "no key frame sent"
                requests >= 3 -> "repeated sync requests; check decoder/config"
                touches.get() > 0 -> "input observed"
                ui.get() + modes.get() == 0 -> "no UI request or input observed"
                else -> "UI requested; no input observed"
            }
        return "$signal; frames=$frames keys=$keys forceKeyFrame=$requests requestUI=$ui changeModes=$modes " +
            "touch=$touches modesAck=${modesAck ?: "n/a"}"
    }
}

internal class TunnelDiagnostics {
    private var received = 0
    private var markers = 0

    fun receive(marker: Boolean) {
        received++
        if (marker) markers++
    }

    fun summary(normal: Boolean): String {
        val phase =
            when {
                normal -> "established"
                received == 0 -> "no inbound data"
                markers == received -> "DETECT only; no peer SYN observed"
                else -> "negotiating"
            }
        return "$phase rx=$received markers=$markers"
    }
}
