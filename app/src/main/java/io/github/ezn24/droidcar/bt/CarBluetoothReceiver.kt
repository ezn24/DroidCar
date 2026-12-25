package io.github.ezn24.droidcar.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.ezn24.droidcar.service.CarPlayService
import io.github.ezn24.droidcar.util.DebugFileLog

/**
 * Auto-connect when getting in the car / auto-teardown when leaving.
 *
 * **Why a manifest-registered receiver**: `ACTION_ACL_CONNECTED` / `ACTION_ACL_DISCONNECTED` are on the
 * implicit broadcast exception list (explicitly listed in the Android developer docs "Implicit broadcast exceptions"), so even if the
 * app process was killed, the moment the head unit Bluetooth connects it can start the process.
 *
 * **Why a foreground service may start**: Android 12+ restricts background FGS starts, and the exemption list has **no**
 * "Bluetooth broadcast" entry; this app can start because it holds `SYSTEM_ALERT_WINDOW` (the dim overlay / touch probe
 * need it), an official exemption (under targetSdk 34 only the permission must exist; Android 15+ additionally
 * requires a visible overlay window at that moment). Without the overlay permission `startForegroundService` throws
 * `ForegroundServiceStartNotAllowedException`; we only log it, and the user can open the app and connect once by hand
 * (that time a visible Activity exists, so no restriction applies).
 *
 * **Target filter**: the user-selected target head unit ([TargetDevicePrefs]) wins; with none selected we fall back to head unit name
 * keywords. ACL connections of headsets/watches do not trigger it by mistake.
 *
 * Audio note: auto-connect only pushes video, because AudioPlaybackCapture needs a MediaProjection grant token and
 * the system does not allow acquiring it silently without one (appops PROJECT_MEDIA is only one gate and yields no token).
 */
class CarBluetoothReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED &&
            action != BluetoothDevice.ACTION_ACL_DISCONNECTED
        ) {
            return
        }
        val device = deviceOf(intent) ?: return
        val app = context.applicationContext
        val linkAddress = runCatching { device.address }.getOrNull()
        val lowEnergy =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_BREDR) == BluetoothDevice.TRANSPORT_LE
        if (linkAddress != null && !lowEnergy) {
            // CarPlay: who calls whom depends on when this link came up
            val orders = LinkOrders.of(app)
            if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                orders.linkUp(linkAddress)
                io.github.ezn24.droidcar.SessionController
                    .startStandby(app)
                val kind = runCatching { device.bluetoothClass }.getOrNull()
                if (!AutoCandidates.isPersonal(kind?.majorDeviceClass, kind?.deviceClass)) {
                    io.github.ezn24.droidcar.bt.capture.BluetoothCapture
                        .onCarLinked(app, linkAddress)
                }
            } else {
                orders.linkDown(linkAddress)
                val chosen = TargetDevicePrefs.get(app)
                if (chosen != null && TargetDevicePrefs.matches(chosen, linkAddress)) {
                    io.github.ezn24.droidcar.bt.capture.BluetoothCapture
                        .onSetback(app)
                }
            }
            val target = TargetDevicePrefs.get(app)
            if (action == BluetoothDevice.ACTION_ACL_CONNECTED && (target == null || TargetDevicePrefs.matches(target, linkAddress))) {
                Discoverable.linkUp()
            }
            io.github.ezn24.droidcar.SessionController
                .nudgeBluetooth()
        }
        // A running Android Auto wait polls for a connected head unit every 5 s: look now instead (the car's ACL usually
        // comes up seconds after the user pressed connect, 2026-12-06)
        if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
            io.github.ezn24.droidcar.aa.AndroidAutoController
                .nudge()
        }
        // "Auto-connect when getting in the car" switch (Settings -> Display, default on)
        if (!AutoConnectPrefs.enabled(app)) return
        // These accesses need BLUETOOTH_CONNECT; give up when not granted (cannot tell whether it is the target head unit)
        val address = runCatching { device.address }.getOrNull() ?: return
        val name = runCatching { device.name }.getOrNull()

        if (!isCarDevice(app, address, name)) {
            // Low energy links are watches, tags and passers-by: they filled a drive's log (2026-12-09)
            if (!lowEnergy) DebugFileLog.append(app, "AUTO: ignoring non-car Bluetooth ${name ?: "?"} ($address)")
            return
        }

        if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
            DebugFileLog.append(app, "AUTO: car Bluetooth connected ${name ?: "?"} ($address), auto-starting session")
            runCatching {
                context.startForegroundService(
                    Intent(context, CarPlayService::class.java)
                        .setAction(CarPlayService.ACTION_AUTO_START_SESSION)
                        .putExtra(CarPlayService.EXTRA_CAR_ADDRESS, address),
                )
            }.onFailure { error ->
                DebugFileLog.append(
                    app,
                    "AUTO: auto-start blocked by the system (${error.javaClass.simpleName}: ${error.message})" +
                        "; grant \"Display over other apps\" and retry, or open the app and connect once by hand",
                )
            }
        } else {
            DebugFileLog.append(app, "AUTO: car Bluetooth disconnected ${name ?: "?"} ($address), notifying session service")
            // While a session runs the service is the foreground process so startService is allowed; if not running there was no
            // session anyway
            runCatching {
                context.startService(
                    Intent(context, CarPlayService::class.java)
                        .setAction(CarPlayService.ACTION_AUTO_STOP_SESSION),
                )
            }
        }
    }

    private fun deviceOf(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private fun isCarDevice(
        context: Context,
        address: String,
        name: String?,
    ): Boolean {
        val target = TargetDevicePrefs.get(context)
        if (target != null) return TargetDevicePrefs.matches(target, address)
        // A car that projected before is a car whatever its name: "VW BT 2831" (issue #14) matched no keyword, so getting
        // in never started a connection
        val known =
            runCatching {
                io.github.ezn24.droidcar.cars.KnownCars
                    .list(context)
                    .any { it.key.equals(address, ignoreCase = true) }
            }.getOrDefault(false)
        if (known) return true
        val label = name ?: return false
        return CAR_KEYWORDS.any { label.contains(it, ignoreCase = true) }
    }

    private companion object {
        /** Fallback when no target head unit is selected: common head unit Bluetooth name keywords (real cars + test bench). */
        val CAR_KEYWORDS = listOf("BMW", "MINI", "AUDI", "PORSCHE", "MERCEDES", "BENZ", "VOLVO", "CARPLAY")
    }
}
