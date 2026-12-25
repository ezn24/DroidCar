package io.github.ezn24.droidcar.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.airplay.TunnelPolicy
import io.github.ezn24.droidcar.cars.KnownCars
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol
import io.github.ezn24.droidcar.service.CarPlayService
import io.github.ezn24.droidcar.util.DebugFileLog

/**
 * The phone's CarPlay services while DroidCar is idle, for Volkswagen cars that projected before.
 *
 * An iPhone always lists them. DroidCar only did while connecting, and the VW3263 of issue #14 comes back by itself after
 * every session (12 s after the owner stopped the stream, 4 min after the ignition went off, 2026-12-23), stayed 3-5 s and
 * left: it found no CarPlay phone. After that it refused every call until it was paired again. HyperCar keeps the services
 * registered while idle, and a Golf (VW3801, fw867/hypercar#428) reconnected with it on another day without pairing again.
 * That the missing services are what the car holds against the phone is inferred. (unverified on a car)
 *
 * Nothing is spoken here: a car that calls is hung up on and, with auto-connect on, starts the connection, whose own
 * listener ([Iap2BluetoothServer]) replaces this one.
 */
object StandbyServices {
    private val sockets = ArrayList<BluetoothServerSocket>()

    /** Whether the car at [address] is a Volkswagen that projected over CarPlay before (null = any such car). */
    fun appliesTo(
        context: Context,
        address: String?,
    ): Boolean =
        runCatching {
            KnownCars.list(context).any {
                it.protocol == ConnectProtocol.CARPLAY &&
                    (address == null || it.key.equals(address, ignoreCase = true)) &&
                    TunnelPolicy.isVw("${it.detail} ${it.name}")
            }
        }.getOrDefault(false)

    /** Off the main thread. Does nothing while a connection runs, without such a car, or when already up. */
    @SuppressLint("MissingPermission")
    fun start(
        context: Context,
        busy: () -> Boolean,
    ) {
        val app = context.applicationContext
        if (busy() || !appliesTo(app, null)) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return
        synchronized(this) {
            if (sockets.isNotEmpty() || busy()) return
            for ((name, uuid) in Iap2BluetoothServer.PHONE_SERVICES) {
                val listener =
                    runCatching { adapter.listenUsingRfcommWithServiceRecord(name, uuid) }
                        .onFailure { DebugFileLog.append(app, "STANDBY: \"$name\" not published - ${it.message}") }
                        .getOrNull() ?: continue
                sockets.add(listener)
                Thread({ answer(app, listener, name) }, "bt-standby").apply {
                    isDaemon = true
                    start()
                }
            }
            if (sockets.isNotEmpty()) DebugFileLog.append(app, "STANDBY: CarPlay services stay visible to the car while idle")
        }
    }

    /** Before the real listener publishes the same services. */
    fun stop() {
        val old = synchronized(this) { ArrayList(sockets).also { sockets.clear() } }
        old.forEach { runCatching { it.close() } }
    }

    @SuppressLint("MissingPermission")
    private fun answer(
        app: Context,
        listener: BluetoothServerSocket,
        name: String,
    ) {
        while (synchronized(this) { listener in sockets }) {
            val socket = runCatching { listener.accept() }.getOrNull() ?: break
            val address = runCatching { socket.remoteDevice?.address }.getOrNull()
            runCatching { socket.close() }
            val auto = address != null && appliesTo(app, address) && AutoConnectPrefs.enabled(app)
            DebugFileLog.append(app, "STANDBY: a car called \"$name\" while idle - " + if (auto) "starting the connection" else "hung up")
            if (auto) {
                runCatching {
                    app.startForegroundService(
                        Intent(app, CarPlayService::class.java)
                            .setAction(CarPlayService.ACTION_AUTO_START_SESSION)
                            .putExtra(CarPlayService.EXTRA_CAR_ADDRESS, address),
                    )
                }.onFailure { DebugFileLog.append(app, "STANDBY: start blocked by the system (${it.javaClass.simpleName})") }
            }
        }
        // Bluetooth went off, or the real listener took over
        synchronized(this) { sockets.remove(listener) }
        runCatching { listener.close() }
    }
}
