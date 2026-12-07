package io.github.ezn24.droidcar.bt

import android.content.Context
import android.os.Binder
import android.os.SystemClock
import io.github.ezn24.droidcar.shizuku.CarInputClient

/** How long the phone stays visible while it waits for a car, without Android types (unit tested). */
internal class DiscoverableWindow {
    private var until = 0L

    @Synchronized
    fun started(now: Long) {
        until = now + START_MILLIS
    }

    /** The car's Bluetooth just connected: it decides within seconds whether this is a CarPlay phone. */
    @Synchronized
    fun linkUp(now: Long) {
        until = maxOf(until, now + LINK_MILLIS)
    }

    @Synchronized
    fun open(
        now: Long,
        waiting: Boolean,
    ): Boolean = waiting && now < until

    companion object {
        const val START_MILLIS = 10 * 60_000L
        const val LINK_MILLIS = 60_000L
    }
}

/**
 * Keeps the phone discoverable while CarPlay waits for a car. Android puts the UUIDs of our Bluetooth services into the
 * answer to a device search, and that answer is how a car may tell a CarPlay phone from an ordinary one; but a phone answers
 * only while it is discoverable. A BMW dialled the phone 4.6 s after connecting with the window open and not at all once it
 * had expired (fw867/hypercar#244; docs/CARPLAY-PROJECT-SURVEY.md, third round).
 *
 * Done through the Shizuku service in short renewed steps, so nothing stays open if DroidCar dies. A ROM that refuses gets
 * Android's own question once per connection ([takeQuestion]). Cars that work the old way are left alone.
 */
internal object Discoverable {
    private const val HOLD_SECONDS = 30

    /** Short: a Bluetooth restart ends it, and the car is back within seconds. */
    private const val RENEW_MILLIS = 3_000L
    private const val RETRY_MILLIS = 1_000L
    private const val IDLE_MILLIS = 5_000L
    private const val STOPPED_MILLIS = 4_000L

    /** Shizuku may still be binding, or Bluetooth be restarting, this long before the user is asked. */
    private const val GIVE_UP_MILLIS = 15_000L

    private val client = Binder()
    private val window = DiscoverableWindow()
    private val lock = Object()
    private var thread: Thread? = null

    @Volatile
    private var question = false

    @Volatile
    private var startedAgain = false

    /** [running] = our services are up, [waiting] = and no car is connected over them yet. */
    fun start(
        context: Context,
        running: () -> Boolean,
        waiting: () -> Boolean,
        log: (String) -> Unit,
    ) {
        val app = context.applicationContext
        window.started(SystemClock.elapsedRealtime())
        synchronized(lock) {
            question = false
            startedAgain = true
            if (thread?.isAlive == true) {
                lock.notifyAll()
                return
            }
            thread =
                Thread({ loop(app, running, waiting, log) }, "bt-discoverable").apply {
                    isDaemon = true
                    start()
                }
        }
    }

    fun linkUp() {
        window.linkUp(SystemClock.elapsedRealtime())
        wake()
    }

    /** Something changed that may end the wait. */
    fun wake() {
        synchronized(lock) { lock.notifyAll() }
    }

    /** True once when the shell could not do it and Android's own dialog should ask. */
    fun takeQuestion(): Boolean = question.also { question = false }

    private fun loop(
        context: Context,
        running: () -> Boolean,
        waiting: () -> Boolean,
        log: (String) -> Unit,
    ) {
        var shown = false
        var renewAt = 0L
        var failingSince = 0L
        var refused = false
        var stoppedSince = 0L
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (startedAgain) {
                startedAgain = false
                refused = false
                failingSince = 0L
                renewAt = 0L
            }
            val active = running()
            if (active) {
                stoppedSince = 0L
            } else if (stoppedSince == 0L) {
                stoppedSince = now
            }
            val open = active && !refused && window.open(now, waiting() && !worksTheOldWay(context))
            if (open && now >= renewAt) {
                CarInputClient.ensure(context)
                val result =
                    runCatching {
                        CarInputClient.service?.setDiscoverable(true, HOLD_SECONDS, client)
                            ?: "the Shizuku service is not connected"
                    }.getOrElse { it.toString() }
                if (result.startsWith("ok")) {
                    if (!shown) log("DISCOVERABLE: cars can find this phone as a CarPlay phone now ($result)")
                    shown = true
                    failingSince = 0L
                    renewAt = now + RENEW_MILLIS
                } else {
                    // Switched off is no refusal
                    if (failingSince == 0L || !bluetoothOn(context)) failingSince = now
                    renewAt = now + RETRY_MILLIS
                    if (now - failingSince > GIVE_UP_MILLIS) {
                        log("DISCOVERABLE: the shell could not make the phone visible - $result; asking the user instead")
                        refused = true
                        question = true
                    }
                }
            } else if (!open && shown) {
                shown = false
                renewAt = 0L
                val result = runCatching { CarInputClient.service?.setDiscoverable(false, 0, client) }.getOrElse { it.toString() }
                log("DISCOVERABLE: no longer visible to new devices (${result ?: "the Shizuku service is gone"})")
            }
            synchronized(lock) {
                // The services are down for a moment while Bluetooth restarts
                if (!running() && !shown && stoppedSince != 0L && now - stoppedSince >= STOPPED_MILLIS) {
                    question = false
                    if (thread === Thread.currentThread()) thread = null
                    return
                }
                lock.wait(if (open) RETRY_MILLIS else IDLE_MILLIS)
            }
        }
    }

    private fun bluetoothOn(context: Context): Boolean =
        runCatching { context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull() == true

    private fun worksTheOldWay(context: Context): Boolean {
        val target = TargetDevicePrefs.get(context) ?: return false
        return LinkOrders.of(context).order(target.address) == LinkOrder.PHONE_FIRST
    }
}
