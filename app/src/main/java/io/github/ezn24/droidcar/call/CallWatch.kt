package io.github.ezn24.droidcar.call

import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.shizuku.CarInputClient

/**
 * Tells [CallState] what the audio system knows about calls: which apps ring and which record. WeChat rings without a
 * call notification while its screen is up, and outgoing calls never ring. Only the CarPlay microphone watch polled this
 * until 2026-12-24, so on Android Auto, CarLife and CarLink such calls had no card on the car. CarPlay still polls from
 * `CarMicController`; [start] does it for the others while their sound runs.
 */
internal object CallWatch {
    private const val INTERVAL_MS = 400L

    @Volatile private var owner: Any? = null

    @Synchronized
    fun start(by: Any) {
        owner = by
        Thread({
            val own = SessionController.appContext?.packageName.orEmpty()
            try {
                while (owner === by) {
                    Thread.sleep(INTERVAL_MS)
                    poll(recorders(own), own)
                }
            } catch (_: InterruptedException) {
            }
        }, "call-watch").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop(by: Any) {
        if (owner === by) owner = null
    }

    /** Apps recording right now, without ourselves and the shell. */
    fun recorders(own: String): List<String> =
        runCatching { CarInputClient.service?.activeMicApps() }
            .getOrNull()
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }
            .map { it.substringAfter(':') }
            .filter { it != own && it != "com.android.shell" && it != "android" }
            .distinct()

    fun poll(
        recorders: List<String>,
        own: String,
    ) {
        // Outgoing calls never ring: recording in call mode is what tells the call card a call is on
        runCatching { CallState.onRecorders(recorders) }
        // Apps ringing without a call notification (WeChat while its screen is up)
        runCatching {
            CallState.onRingers(
                CarInputClient.service
                    ?.ringingApps()
                    .orEmpty()
                    .split(',')
                    .filter { it.isNotBlank() && it != own },
            )
        }
    }
}
