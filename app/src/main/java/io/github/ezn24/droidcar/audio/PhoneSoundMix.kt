package io.github.ezn24.droidcar.audio

import io.github.ezn24.droidcar.shizuku.CarInputClient

/**
 * A sound channel of the car besides the media one, s16le mono at [rate]. [send] gets every frame and whether it has
 * sound (silence ends a prompt), and answers false while the car cannot take it.
 */
internal class CarLane(
    val rate: Int,
    val ready: () -> Boolean,
    val send: (ByteArray, Boolean) -> Boolean,
)

/**
 * Sounds the Shizuku service takes out of the phone's output, put back into the media stream when the connection has no
 * channel of its own for them.
 *
 * [Kind.RINGTONE]: Android plays a ringtone on the phone speaker and on the connected output at once, and the car records
 * that output: an incoming call rang on the phone and in the car together (owner, S24 + ChairPlay, 2026-12-24).
 * [Kind.PROMPT]: navigation voice, with the notification sounds when the user wants them in the car. Android has the
 * music player lower itself for both, so nothing is ducked here.
 */
internal object PhoneSoundMix {
    enum class Kind(
        val tag: String,
        val what: String,
    ) {
        RINGTONE("RINGTONE", "ringtone"),
        PROMPT("PROMPTS", "navigation voice and notification sounds"),
    }

    private class Stream(
        val owner: Any,
        rate: Int,
    ) {
        val bridges = Kind.entries.associateWith { PcmBridge(rate) }
    }

    @Volatile private var stream: Stream? = null

    /** A prompt relay is running, so the dock's navigation level has something to act on. */
    @Volatile var promptsSeparated = false
        private set

    /** The media sender that carries the sounds. */
    @Synchronized
    fun attach(
        owner: Any,
        rate: Int,
    ) {
        stream = Stream(owner, rate)
    }

    @Synchronized
    fun detach(owner: Any) {
        if (stream?.owner === owner) stream = null
    }

    fun put(
        kind: Kind,
        pcm: ByteArray,
        rate: Int,
        channels: Int,
    ) {
        stream?.bridges?.get(kind)?.put(pcm, pcm.size, rate, channels)
    }

    /** True when something went into [frame] (s16le, interleaved). */
    fun mixMedia(
        owner: Any,
        frame: ByteArray,
        channels: Int,
    ): Boolean {
        val current = stream?.takeIf { it.owner === owner } ?: return false
        var heard = false
        for (bridge in current.bridges.values) heard = bridge.mixInto(frame, frame.size, channels) || heard
        return heard
    }

    /**
     * Reads one kind out of the service's loopback (mono) until [stop]. [lane] is the car's own channel for it; what it
     * does not take is mixed into the media stream.
     */
    class Relay(
        private val kind: Kind,
        private val log: (String) -> Unit,
        private val lane: CarLane? = null,
    ) {
        private val rate = lane?.rate ?: RATE

        @Volatile private var running = false

        fun start(): Boolean {
            val pipe =
                runCatching {
                    CarInputClient.service?.let {
                        if (kind == Kind.RINGTONE) {
                            it.startRingtoneCapture(rate, 1)
                        } else {
                            CarPlayGuidance.startGuidanceCapture(it, rate, 1)
                        }
                    }
                }.getOrNull() ?: run {
                    log("${kind.tag}: ${kind.what} could not be separated, they stay in the phone's output")
                    return false
                }
            running = true
            if (kind == Kind.PROMPT) promptsSeparated = true
            log("${kind.tag}: ${kind.what} -> ${if (lane != null) "the car's own channel" else "inside the media stream"}")
            Thread({
                val frame = ByteArray(rate / 50 * 2)
                try {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                        while (running && readPcmFrame(input, frame) >= 0) {
                            val voice = frame.any { it.toInt() != 0 }
                            if (kind == Kind.PROMPT) AudioGain.applyGuidance(frame, 0, frame.size)
                            if (lane?.send?.invoke(frame, voice) != true) put(kind, frame, rate, 1)
                        }
                    }
                } catch (error: Exception) {
                    if (running) log("${kind.tag}: relay ended - ${error.message}")
                } finally {
                    // Another reader may have taken the loopback over: [stop] must not end that one
                    ended()
                }
            }, "phone-sound-${kind.name.lowercase()}").apply {
                isDaemon = true
                start()
            }
            return true
        }

        fun stop() {
            if (!ended()) return
            runCatching {
                CarInputClient.service?.let { if (kind == Kind.RINGTONE) it.stopRingtoneCapture() else it.stopGuidanceCapture() }
            }
        }

        @Synchronized
        private fun ended(): Boolean {
            if (!running) return false
            running = false
            if (kind == Kind.PROMPT) promptsSeparated = false
            return true
        }
    }

    private const val RATE = 48_000
}
