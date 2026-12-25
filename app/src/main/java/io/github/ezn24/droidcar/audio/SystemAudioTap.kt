package io.github.ezn24.droidcar.audio

/**
 * System output PCM through the Shizuku service (REMOTE_SUBMIX, never the microphone) for the non-CarPlay protocols.
 * Delivers 16-bit little-endian interleaved frames of [frameMs]; all-zero frames are skipped so a receiver's media
 * stream can idle while nothing plays.
 */
class SystemAudioTap(
    private val sampleRate: Int,
    private val channels: Int,
    private val log: (String) -> Unit,
    private val frameMs: Int = 20,
    private val canSend: () -> Boolean = { true },
    private val onWindowFull: () -> Unit = {},
    private val onPcm: (ByteArray) -> Unit,
) {
    @Volatile private var thread: Thread? = null

    @Volatile private var running = false

    @Volatile private var capture: AudioCaptureRecovery? = null
    private val pacer = AudioFramePacer(frameMs, log)

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val input = AudioCaptureRecovery.start(sampleRate, channels, log) ?: return false
        capture = input
        running = true
        AssistantAudio.attach(this, sampleRate, log)
        io.github.ezn24.droidcar.call.CallWatch
            .start(this)
        pacer.start(canSend = canSend, onWindowFull = onWindowFull) deliver@{
            if (!running || capture !== input) return@deliver false
            try {
                onPcm(it)
                true
            } catch (error: Exception) {
                if (running) log("AUDIO: PCM transport failed: ${error.message}")
                false
            }
        }
        thread =
            Thread({
                val frame = ByteArray(sampleRate * frameMs / 1000 * channels * 2)
                var sent = 0L
                var reportAt = 0L
                try {
                    while (running && capture === input) {
                        if (input.read(frame) < 0) break
                        AudioGain.applyMedia(frame, 0, frame.size)
                        AssistantAudio.mixMedia(this, frame)
                        if (frame.any { it.toInt() != 0 }) {
                            pacer.submit(frame.copyOf())
                            sent++
                        }
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now >= reportAt) {
                            log(
                                "AUDIO: PCM submitted=$sent queued=${pacer.pending} overflow=${pacer.droppedByOverflow} " +
                                    "windowDrops=${pacer.droppedByWindow} skipped=${pacer.skipped}",
                            )
                            reportAt = now + 15_000L
                        }
                    }
                } catch (error: Exception) {
                    if (running) log("AUDIO: capture ended: ${error.message}")
                } finally {
                    input.close()
                    synchronized(this) { if (capture === input) stop() }
                }
            }, "system-audio-tap").apply {
                isDaemon = true
                start()
            }
        return true
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        AssistantAudio.detach(this)
        io.github.ezn24.droidcar.call.CallWatch
            .stop(this)
        thread?.interrupt()
        thread = null
        pacer.stop()
        capture?.close()
        capture = null
    }
}
