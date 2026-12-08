package io.github.ezn24.droidcar.bt

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.shizuku.ShizukuGate
import io.github.ezn24.droidcar.util.Bg
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Switches the phone's Bluetooth off and on, so a car that is already connected connects again: some look for CarPlay only
 * then (CFMOTO 1000MT-X, issue #1). An app can neither page the car nor reconnect HFP / A2DP; the shell can restart the
 * adapter. Earphones and watches drop for a few seconds too, so [LinkOrderPolicy] limits it per connection.
 */
internal object BluetoothRestart {
    private const val STATE_MILLIS = 12_000L

    /** Off long enough for the car to notice. */
    private const val OFF_MILLIS = 1_500L

    fun possible(context: Context): Boolean {
        if (ShizukuGate.state(context) != ShizukuGate.State.READY) return false
        // Never cut a call that runs over a headset
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return audio.mode == AudioManager.MODE_NORMAL
    }

    /** Blocks until Bluetooth is on again; false = it did not go through an off state. Not for the main thread. */
    fun run(
        context: Context,
        log: (String) -> Unit,
    ): Boolean {
        val done = CountDownLatch(1)
        var ok = false
        // Own thread: cancelling the connection interrupts the caller, and Bluetooth must not stay off then
        Bg.run("bt-restart") {
            try {
                ok = restart(context, log)
            } finally {
                done.countDown()
            }
        }
        return try {
            done.await(4 * STATE_MILLIS, TimeUnit.MILLISECONDS) && ok
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun restart(
        context: Context,
        log: (String) -> Unit,
    ): Boolean {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return false
        io.github.ezn24.droidcar.bt.capture.BluetoothCapture
            .beforeRestart(context)

        fun enabled() = runCatching { adapter.isEnabled }.getOrDefault(false)

        fun await(on: Boolean): Boolean {
            val until = SystemClock.elapsedRealtime() + STATE_MILLIS
            while (SystemClock.elapsedRealtime() < until) {
                if (enabled() == on) return true
                Thread.sleep(50)
            }
            return enabled() == on
        }
        // If this process dies half way, the shell still switches Bluetooth back on. Not with wait-for-state: on the S24 the script
        // did not get past it and Bluetooth stayed off for 12 s (2026-12-08)
        Bg.run("bt-restart-shell") {
            Shell.exec(
                "cmd bluetooth_manager disable; sleep 8; cmd bluetooth_manager enable",
                2 * STATE_MILLIS,
            )
        }
        val wentOff = await(false)
        if (wentOff) {
            Thread.sleep(OFF_MILLIS)
            Shell.exec("cmd bluetooth_manager enable", STATE_MILLIS)
        }
        var on = await(true)
        if (!on) {
            log("BT-RESTART: Bluetooth is still off - switching it on again")
            Shell.exec("cmd bluetooth_manager enable || svc bluetooth enable", STATE_MILLIS)
            on = await(true)
        }
        log(
            when {
                !wentOff -> "BT-RESTART: this phone did not let the shell restart Bluetooth"
                on -> "BT-RESTART: Bluetooth is on again - waiting for the car to reconnect"
                else -> "BT-RESTART: Bluetooth did not come back on - switch it on by hand"
            },
        )
        return wentOff && on
    }
}
