package io.github.ezn24.droidcar.shizuku

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Makes the phone discoverable as shell, for `bt/Discoverable`. Runs in the Shizuku service. The phone must never stay visible
 * by accident: it ends after the given seconds unless renewed, when DroidCar dies, and when this process exits.
 */
internal class ShellDiscoverable(
    private val shellContext: () -> Context,
    private val log: (String) -> Unit,
) {
    private val timer =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "bt-discoverable-end").apply { isDaemon = true } }
    private var end: ScheduledFuture<*>? = null
    private var client: IBinder? = null
    private val clientDeath = IBinder.DeathRecipient { hide() }
    private var ours = false
    private var hookAdded = false
    private var cached: BluetoothAdapter? = null

    /** Returns "ok ..." or the reason it did not work. */
    @Synchronized
    fun show(
        seconds: Int,
        owner: IBinder?,
    ): String =
        try {
            val adapter = adapter()
            val before = mode(adapter)
            if (before == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE && !ours) {
                // Android's own Bluetooth page is open: it closes that itself
                "ok already visible"
            } else {
                // Set before the call: if anything fails half way the timer still takes it back
                ours = true
                follow(owner)
                end?.cancel(false)
                end = timer.schedule({ hide() }, seconds.coerceIn(1, MAX_SECONDS).toLong(), TimeUnit.SECONDS)
                if (before != BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
                    setMode(adapter, BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE)
                }
                val after = awaitVisible(adapter)
                if (after == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) "ok $before->$after" else "scan mode stayed $after"
            }
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            log("DISCOVERABLE: failed: $cause")
            "${cause.javaClass.simpleName}: ${cause.message}"
        }

    @Synchronized
    fun hide(): String {
        end?.cancel(false)
        end = null
        follow(null)
        if (!ours) return "ok"
        ours = false
        // Binder death and the timer come in without a caller, hide() from DroidCar with one: always act as shell
        val identity = Binder.clearCallingIdentity()
        return try {
            val adapter = adapter()
            if (mode(adapter) == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
                setMode(adapter, BluetoothAdapter.SCAN_MODE_CONNECTABLE)
            }
            "ok"
        } catch (t: Throwable) {
            log("DISCOVERABLE: could not hide: ${t.cause ?: t}")
            (t.cause ?: t).toString()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun follow(owner: IBinder?) {
        if (client === owner) return
        client?.let { runCatching { it.unlinkToDeath(clientDeath, 0) } }
        client = owner?.takeIf { runCatching { it.linkToDeath(clientDeath, 0) }.isSuccess }
        if (owner != null && !hookAdded) {
            hookAdded = true
            runCatching { Runtime.getRuntime().addShutdownHook(Thread { hide() }) }
        }
    }

    /** See ICarInput.forgetBond. */
    @SuppressLint("MissingPermission") // shell holds the Bluetooth permissions
    @Synchronized
    fun forgetBond(address: String): String {
        val identity = Binder.clearCallingIdentity()
        return try {
            val device = adapter().getRemoteDevice(address)
            val cls = device.javaClass
            val cancelled = runCatching { cls.getMethod("cancelBondProcess").invoke(device) }.getOrElse { it.cause ?: it }
            val until = SystemClock.elapsedRealtime() + SETTLE_MILLIS
            while (device.bondState == android.bluetooth.BluetoothDevice.BOND_BONDING && SystemClock.elapsedRealtime() < until) {
                Thread.sleep(50)
            }
            val removed =
                if (device.bondState == android.bluetooth.BluetoothDevice.BOND_NONE) {
                    "nothing to remove"
                } else {
                    runCatching { cls.getMethod("removeBond").invoke(device) }.getOrElse { it.cause ?: it }
                }
            "cancel=$cancelled remove=$removed now=${device.bondState}"
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            log("BOND: could not forget: $cause")
            "${cause.javaClass.simpleName}: ${cause.message}"
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun awaitVisible(adapter: BluetoothAdapter): Int {
        val until = SystemClock.elapsedRealtime() + SETTLE_MILLIS
        var now = mode(adapter)
        while (now != BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE && SystemClock.elapsedRealtime() < until) {
            Thread.sleep(50)
            now = mode(adapter)
        }
        return now
    }

    @SuppressLint("MissingPermission") // shell holds the Bluetooth permissions
    private fun mode(adapter: BluetoothAdapter): Int = adapter.scanMode

    /** Returns a status code since Android 13 (0 = done), a boolean before. */
    private fun setMode(
        adapter: BluetoothAdapter,
        mode: Int,
    ) {
        val result = BluetoothAdapter::class.java.getMethod("setScanMode", Int::class.javaPrimitiveType).invoke(adapter, mode)
        check(result == null || result == true || result == 0) { "setScanMode($mode) answered $result" }
    }

    /**
     * BluetoothManager has no adapter in this process: nobody registered the Bluetooth service manager that an app process gets
     * at its start. With it in place the adapter can be made for the shell's own identity.
     */
    private fun adapter(): BluetoothAdapter {
        cached?.let { return it }
        val initializer = Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
        if (initializer.getMethod("getBluetoothServiceManager").invoke(null) == null) {
            val manager = Class.forName("android.os.BluetoothServiceManager")
            initializer
                .getMethod("setBluetoothServiceManager", manager)
                .invoke(null, manager.getDeclaredConstructor().apply { isAccessible = true }.newInstance())
        }
        // Takes an AttributionSource up to Android 16, newer builds a Context
        val create =
            BluetoothAdapter::class.java.declaredMethods.firstOrNull {
                it.name == "createAdapter" &&
                    it.parameterTypes.singleOrNull() in
                    setOf(AttributionSource::class.java, Context::class.java)
            } ?: error("no createAdapter on this Android version")
        create.isAccessible = true
        val shell: Any =
            if (create.parameterTypes[0] == Context::class.java) {
                shellContext()
            } else {
                AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
            }
        return (create.invoke(null, shell) as? BluetoothAdapter ?: error("no Bluetooth adapter in the shell")).also { cached = it }
    }

    private companion object {
        const val MAX_SECONDS = 60
        const val SETTLE_MILLIS = 1_500L
    }
}
