package io.github.ezn24.droidcar.audio

import android.os.ParcelFileDescriptor
import io.github.ezn24.droidcar.shizuku.CarInputClient
import java.io.Closeable
import java.io.InputStream

/** One REMOTE_SUBMIX owner across protocols. A retired reader cannot replace a newer session's pipe. */
internal class AudioCaptureRecovery(
    private val log: (String) -> Unit,
    private val open: () -> InputStream?,
    private val release: () -> Unit,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) : Closeable {
    companion object {
        private val lock = Any()
        private var owner: AudioCaptureRecovery? = null
        const val MAX_RETRIES = 5

        fun start(
            rate: Int,
            channels: Int,
            log: (String) -> Unit,
        ): AudioCaptureRecovery? {
            var service = CarInputClient.service
            val capture =
                AudioCaptureRecovery(
                    log,
                    open = {
                        service = CarInputClient.service
                        service?.startAudioCapture(rate, channels)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
                    },
                    release = { service?.stopAudioCapture() },
                )
            if (!capture.begin()) return null
            CarOutputVolume.raise(log) { !capture.closed }
            return capture
        }
    }

    @Volatile private var input: InputStream? = null

    @Volatile private var closed = false
    private var retries = 0
    private var healthySince = 0L

    private fun connect(): InputStream? = runCatching { open() }.onFailure { log("AUDIO: capture unavailable: ${it.message}") }.getOrNull()

    fun begin(): Boolean =
        synchronized(lock) {
            if (closed) return false
            if (owner === this) return true
            val first = connect() ?: return false
            val old = owner
            owner = this
            old?.close()
            input = first
            true
        }

    fun read(frame: ByteArray): Int {
        while (!closed) {
            val source = input
            if (source != null) {
                val count =
                    try {
                        readPcmFrame(source, frame)
                    } catch (_: java.io.IOException) {
                        -1
                    }
                if (closed) return -1
                if (count >= 0) {
                    val now = System.nanoTime()
                    if (healthySince == 0L) healthySince = now
                    if (now - healthySince >= 60_000_000_000L) retries = 0
                    return count
                }
                runCatching { source.close() }
                input = null
                healthySince = 0
            }
            if (retries >= MAX_RETRIES) {
                log("AUDIO: system capture exhausted $retries retries; keeping projection alive")
                close()
                return -1
            }
            log("AUDIO: system capture lost, reopen attempt ${++retries}/$MAX_RETRIES")
            pause(400L * retries)
            synchronized(lock) {
                if (closed || owner !== this) return -1
                input = connect()
            }
        }
        return -1
    }

    override fun close() {
        closed = true
        synchronized(lock) {
            if (owner === this) {
                owner = null
                runCatching { release() }
            }
            runCatching { input?.close() }
            input = null
        }
    }
}
