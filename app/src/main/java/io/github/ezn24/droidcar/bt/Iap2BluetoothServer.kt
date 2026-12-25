package io.github.ezn24.droidcar.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.iap2.Iap2SenderSession
import io.github.ezn24.droidcar.iap2.ReceiverProfile
import io.github.ezn24.droidcar.transport.Iap2LinkChannel
import io.github.ezn24.droidcar.transport.StreamDuplexStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * iAP2 Bluetooth RFCOMM listener on the phone side (iPhone role).
 *
 * In real wireless CarPlay the iPhone listens on this SDP service after pairing and waits for the head unit to connect back;
 * on the test bench DiPlay/xcertplay scan paired PHONE_SMART devices and connect in actively.
 *
 * After connection: link negotiation (marker/sync/ACK) -> full sender bring-up (Phase 1),
 * and on success calls [onEndpoint] to hand over the hotspot SSID/password and the AirPlay endpoint.
 */
class Iap2BluetoothServer(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onEndpoint: (Iap2SenderSession.CarPlayEndpoint) -> Unit = {},
    /** Fires as soon as 0x5703 arrives (bind WiFi + advertise _carplay-ctrl), the precondition of 0x4301 on real cars. */
    private val onWifiCredentials: (Iap2SenderSession.WifiConfiguration) -> Unit = {},
    /** Hands the endpoint to the controller for a hot update when the head unit sends 0x4301 after Phase 1 (CarPlay window opened late). */
    private val onEndpointUpdate: (Iap2SenderSession.CarPlayEndpoint) -> Unit = {},
    /**
     * Notifies the controller when the sender link drops (keep-alive pump exited) so it releases the zombie round (see
     * SessionController.onSenderLinkClosed).
     */
    private val onLinkClosed: () -> Unit = {},
    /** Car hotspot SSID known to this process (reused when this round has no new credentials, avoids an 8s link teardown every round). */
    private val knownCarSsid: () -> String? = { null },
    /** Link generation decided from the 0x1D01 profile (called back after Phase 1, used for dispatch in the AirPlay stage). */
    private val onGeneration: (ReceiverProfile.LinkGeneration) -> Unit = {},
    /** Target head unit (read dynamically: connections from non-target devices are rejected; null = accept anyone). */
    private val targetProvider: () -> TargetDevicePrefs.Target? = { null },
) {
    companion object {
        /**
         * iPhone iAP2 service UUID (published by Oligo Security; same as xcertplay
         * CarPlayController.IAP2_IPHONE_UUID). The accessory side is ...decacaff.
         */
        val IPHONE_IAP2_UUID: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacafe")

        /** The name an iPhone publishes. It was "iAP2" for cars until 2026-12-08; the CFMOTO reads the name (slipstream). */
        private const val SDP_NAME = "Wireless iAP"

        /**
         * What an iPhone with wireless CarPlay advertises besides iAP2. Head units may use it to tell a CarPlay phone from
         * an ordinary one: a Chery Arrizo 8 went from "not supported" to "supported" once it was there and the phone was
         * paired again (wangxso/mcarplay, docs/CARWITH-ENTRY-FINDINGS.md); slipstream and HyperCar publish it too. Nothing is
         * spoken on it.
         */
        val CARPLAY_PHONE_UUID: UUID = UUID.fromString("2d8d2466-e14d-451c-88bc-7301abea291a")
        private const val CARPLAY_SDP_NAME = "CarPlay"

        /**
         * The second iAP service of an iPhone. carbridge, Sailplay and HyperCar publish it next to the other two; which of
         * them a car looks at is not known. A car that dials it gets the same iAP2 session as on [IPHONE_IAP2_UUID].
         */
        val WIRELESS_IAP_V2_UUID: UUID = UUID.fromString("02030302-1d19-415f-86f2-22a2106a0a77")
        private const val WIRELESS_IAP_V2_NAME = "Wireless iAP v2"

        /** An iPhone's services in the order it lists them, for [StandbyServices]. */
        internal val PHONE_SERVICES =
            listOf(SDP_NAME to IPHONE_IAP2_UUID, WIRELESS_IAP_V2_NAME to WIRELESS_IAP_V2_UUID, CARPLAY_SDP_NAME to CARPLAY_PHONE_UUID)
        private const val SESSION_TIMEOUT_MILLIS = 60_000L
        private const val RELISTEN_MILLIS = 100L
        private val CHANNEL_REGEX = Regex("Channel:\\s*(-?\\d+)")
    }

    private var serverSocket: AtomicReference<BluetoothServerSocket?> = AtomicReference(null)
    private val markerSocket: AtomicReference<BluetoothServerSocket?> = AtomicReference(null)

    @Volatile
    private var cfMotoServices = false
    private val secondSocket: AtomicReference<BluetoothServerSocket?> = AtomicReference(null)
    private val linkOrder by lazy { LinkOrders.of(context) }

    /**
     * Set once an adapter session has handed over Wi-Fi credentials. The smartBox re-dials RFCOMM
     * afterwards and repeats detect markers; the reference sender never answered them (CarPlay ran
     * fine), so later connections are held open silently instead of starting a second bootstrap.
     * Cleared by [stop] and [resetAdapterHandoff].
     */
    @Volatile
    private var adapterHandedOff = false

    @Volatile
    private var activeChannel: Iap2LinkChannel? = null

    @Volatile
    private var running = false

    val isRunning: Boolean get() = running

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    // Pairing can start the listener before the rider chooses a target.
    @Synchronized
    fun refreshTarget() {
        if (!running || !hasPermission() || cfMotoServices == LinkOrderPolicy.isCfMoto(targetProvider()?.name)) return
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return
        publishSecondService(adapter)
    }

    fun start(): Boolean {
        val wantedName = SDP_NAME
        if (running) {
            refreshTarget()
            return true
        }
        if (!hasPermission()) {
            log("BT: missing BLUETOOTH_CONNECT permission")
            return false
        }
        val adapter =
            try {
                context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
            } catch (_: Exception) {
                null
            }
        if (adapter == null || !adapter.isEnabled) {
            log("BT: Bluetooth unavailable or off")
            return false
        }
        return try {
            StandbyServices.stop()
            val listener = adapter.listenUsingRfcommWithServiceRecord(wantedName, IPHONE_IAP2_UUID)
            serverSocket.set(listener)
            running = true
            val phoneServices = AdapterMode.needsPhoneServices(AdapterMode.active, targetProvider()?.name)
            if (phoneServices) linkOrder.published()
            if (phoneServices && AdapterMode.active) log("ADAPTER: Heyincar listener ready for outbound fallback")
            // toString() looks like "ServerSocket: Type: TYPE_RFCOMM Channel: N": the reference implementation
            // uses channel 4 on the smartBox, and the channel number helps when debugging "head unit does not reconnect".
            log("BT: listening on $wantedName ($listener), waiting for the receiver to connect back...")
            if (AdapterMode.active) {
                // Android picks the RFCOMM channel. Forcing 4 (the reference's) would need an unbound
                // BluetoothServerSocket(type, auth, encrypt, ParcelUuid) or BluetoothSocket.bindListen(),
                // both blocked non-SDK APIs on Android 14; the box reads the channel from SDP anyway.
                val channel = CHANNEL_REGEX.find(listener.toString())?.groupValues?.get(1) ?: "?"
                log(
                    "ADAPTER: published \"$wantedName\" (...decacafe) on RFCOMM channel $channel " +
                        "(system-assigned; the reference used 4, forcing it is not possible without blocked hidden APIs)",
                )
            }
            Thread({ acceptLoop(listener) }, "iap2-bt-accept").apply {
                isDaemon = true
                start()
            }
            // Android lists app services in the search reply in the order they are registered: an iPhone's has iAP2,
            // Wireless iAP v2, then CarPlay (S24 reading of a real iPhone, 2026-12-10)
            publishSecondService(adapter)
            publishCarPlayMarker(adapter, phoneServices)
            true
        } catch (error: IOException) {
            log("BT: listen failed - ${error.message}")
            false
        }
    }

    /** The CarPlay phone record ([CARPLAY_PHONE_UUID]); a failure only costs the record. Dual-mode Heyincar also uses this marker. */
    @SuppressLint("MissingPermission")
    private fun publishCarPlayMarker(
        adapter: android.bluetooth.BluetoothAdapter,
        phoneServices: Boolean,
    ) {
        markerSocket.getAndSet(null)?.let { runCatching { it.close() } }
        if (!phoneServices) return
        val listener =
            try {
                adapter.listenUsingRfcommWithServiceRecord(CARPLAY_SDP_NAME, CARPLAY_PHONE_UUID)
            } catch (error: IOException) {
                log("BT: could not publish the CarPlay phone service - ${error.message}")
                return
            }
        markerSocket.set(listener)
        log("BT: CarPlay phone service published (pair the car after this line if it does not offer CarPlay)")
        Thread({
            while (markerSocket.get() === listener) {
                val socket =
                    try {
                        listener.accept() ?: break
                    } catch (_: IOException) {
                        break
                    }
                val peer = runCatching { socket.remoteDevice?.name }.getOrNull() ?: "unknown"
                log("BT: $peer opened the CarPlay phone service (a marker only) - closed, it uses iAP2 next")
                runCatching { socket.close() }
            }
        }, "carplay-bt-marker").apply {
            isDaemon = true
            start()
        }
    }

    /** [WIRELESS_IAP_V2_UUID]; optional like the marker. */
    @SuppressLint("MissingPermission")
    private fun publishSecondService(adapter: android.bluetooth.BluetoothAdapter) {
        secondSocket.getAndSet(null)?.let { runCatching { it.close() } }
        if (AdapterMode.active) return
        cfMotoServices = LinkOrderPolicy.isCfMoto(targetProvider()?.name)
        if (cfMotoServices) {
            log("LINK: CFMOTO compatibility - Wireless iAP and CarPlay only, no automatic Bluetooth restart")
            return
        }
        // slipstream reaches the CFMOTO with the other two only: a car that calls by itself sees the same as there
        if (targetProvider()?.let { linkOrder.order(it.address) } == LinkOrder.CAR_FIRST) return
        val listener =
            try {
                adapter.listenUsingRfcommWithServiceRecord(WIRELESS_IAP_V2_NAME, WIRELESS_IAP_V2_UUID)
            } catch (error: IOException) {
                log("BT: could not publish the second iAP service - ${error.message}")
                return
            }
        secondSocket.set(listener)
        Thread({
            while (secondSocket.get() === listener) {
                val socket =
                    try {
                        listener.accept() ?: break
                    } catch (_: IOException) {
                        break
                    }
                if (BtSessionGate.inboundActive) {
                    log("BT: second iAP service dialled while a session runs - closed")
                    runCatching { socket.close() }
                } else {
                    log("BT: the car dialled the second iAP service")
                    handleCall(socket)
                }
            }
        }, "iap2-bt-accept-v2").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Bluetooth went off under the running listener (the user, or [BluetoothRestart]): publish again as soon as it is back.
     * A car that reconnects looks for the service within a second.
     */
    private fun relisten(dead: BluetoothServerSocket) {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return
        linkOrder.unpublished()
        while (running && serverSocket.get() === dead) {
            if (runCatching { adapter.isEnabled }.getOrDefault(false)) {
                running = false
                if (start()) return
                running = true
            }
            try {
                Thread.sleep(RELISTEN_MILLIS)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun acceptLoop(listener: BluetoothServerSocket) {
        acceptCalls(listener)
        if (running && serverSocket.get() === listener) relisten(listener)
    }

    @SuppressLint("MissingPermission")
    private fun acceptCalls(listener: BluetoothServerSocket) {
        while (running && serverSocket.get() === listener) {
            val socket: BluetoothSocket =
                try {
                    listener.accept() ?: break
                } catch (error: IOException) {
                    if (running && serverSocket.get() === listener) log("BT: accept failed - ${error.message}")
                    break
                }
            handleCall(socket)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleCall(socket: BluetoothSocket) {
        val peerName =
            try {
                socket.remoteDevice?.name
            } catch (_: SecurityException) {
                null
            } ?: "unknown"
        // When a target head unit is set, reject connections from other devices (the user paired several head units: the
        // controllers of non-target
        // head units also reconnect periodically, and letting them in would hijack/wrongly build a session). Address comparison
        // is case-insensitive.
        val target = targetProvider()
        val peerAddress =
            try {
                socket.remoteDevice?.address
            } catch (_: SecurityException) {
                null
            }
        if (target != null && !TargetDevicePrefs.matches(target, peerAddress)) {
            log(
                "BT: ignoring connection from non-target device name=$peerName addr=${peerAddress ?: "?"}" +
                    " (current target: \"${target.name}\")",
            )
            runCatching { socket.close() }
            return
        }
        if (AdapterMode.active && adapterHandedOff) {
            log(
                "ADAPTER: adapter re-dialed RFCOMM after the Wi-Fi handoff (name=$peerName) - holding it open without " +
                    "answering its markers (reference behaviour; no second bootstrap)",
            )
            Thread({ holdSilently(socket) }, "iap2-bt-hold").apply {
                isDaemon = true
                start()
            }
            return
        }
        if (!AdapterMode.active && AdapterMode.looksLikeAdapter(peerName)) {
            // When the target is "auto", startConnection cannot recognize an adapter box: a box dialing in confirms it,
            // and the flag must be set before Iap2LinkChannel is built (responder mode of the link is read at construction).
            // The box has no ...caff service, so the SDP gate of the outbound client never touches its profiles anyway.
            AdapterMode.active = true
            log("ADAPTER: incoming device \"$peerName\" is a wireless CarPlay adapter box; this connection uses the adapter flow")
        }
        log("BT: receiver connected name=$peerName, starting iAP2 sender session")
        BtSessionGate.lastPeerAddress = peerAddress
        if (peerAddress != null) {
            if (!AdapterMode.active) linkOrder.carCalled(peerAddress)
            io.github.ezn24.droidcar.cars.KnownCars
                .selectCar(context, peerAddress, peerName)
        }
        val cfMoto = LinkOrderPolicy.isCfMoto(peerName) || LinkOrderPolicy.isCfMoto(target?.name)
        Thread({ runSession(socket, peerAddress, cfMoto) }, "iap2-bt-session").apply {
            isDaemon = true
            start()
        }
    }

    private fun runSession(
        socket: BluetoothSocket,
        address: String?,
        cfMoto: Boolean,
    ) {
        val openedAt = android.os.SystemClock.elapsedRealtime()
        val listenMillis =
            when (if (cfMoto) LinkOrder.CAR_FIRST else address?.let { linkOrder.order(it) }) {
                LinkOrder.CAR_FIRST, LinkOrder.PHONE_DIALS -> LinkOrderPolicy.LISTEN_CAR_FIRST_MILLIS
                LinkOrder.UNKNOWN -> LinkOrderPolicy.LISTEN_UNKNOWN_MILLIS
                else -> 0L
            }
        val stream =
            StreamDuplexStream(socket.inputStream, socket.outputStream) {
                runCatching { socket.close() }
            }
        val channel = Iap2LinkChannel(stream, name = "iap2-bt", carLink = true, listenMillis = listenMillis) { line -> log(line) }
        activeChannel = channel
        BtSessionGate.inboundActive = true
        val credentialsHook: (Iap2SenderSession.WifiConfiguration) -> Unit =
            if (channel.adapterMode) {
                { wifi ->
                    adapterHandedOff = true
                    onWifiCredentials(wifi)
                }
            } else {
                onWifiCredentials
            }
        try {
            channel.runSenderSession(
                context,
                SESSION_TIMEOUT_MILLIS,
                log,
                onEndpoint,
                credentialsHook,
                onEndpointUpdate,
                onLinkClosed,
                knownCarSsid,
                onGeneration,
            )
        } catch (error: IOException) {
            log("SESSION failed: ${error.message}")
        } finally {
            activeChannel = null
            BtSessionGate.inboundActive = false
            linkOrder.reportLink(address, channel, openedAt, carDialled = true, log = log)
            io.github.ezn24.droidcar.bt.capture.BluetoothCapture
                .onSetback(context)
            channel.close()
            log("SESSION ended, waiting for the receiver to reconnect (BT listener still running)")
        }
    }

    /**
     * Actively end the current BT control session (the listener is unaffected). Used to reproduce the retired control channel state
     * before AirPlay pairing.
     */
    fun detachCurrentSession() {
        activeChannel?.let { channel ->
            activeChannel = null
            channel.close()
            log("BT: current control session actively disconnected (simulating retirement after tunnel handoff)")
        }
        closeHeldSockets()
    }

    /** Forget an earlier adapter Wi-Fi handoff so the next RFCOMM connection gets a full bootstrap. */
    fun resetAdapterHandoff() {
        adapterHandedOff = false
        closeHeldSockets()
    }

    private val heldSockets = java.util.Collections.synchronizedSet(HashSet<BluetoothSocket>())

    private fun holdSilently(socket: BluetoothSocket) {
        heldSockets += socket
        var bytes = 0L
        try {
            val input = socket.inputStream
            val buffer = ByteArray(1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
            }
        } catch (_: IOException) {
            // closed by either side
        } finally {
            heldSockets -= socket
            runCatching { socket.close() }
            log("ADAPTER: held post-handoff RFCOMM connection closed ($bytes bytes ignored)")
        }
    }

    private fun closeHeldSockets() {
        val sockets = synchronized(heldSockets) { heldSockets.toList() }
        sockets.forEach { runCatching { it.close() } }
    }

    @Synchronized
    fun stop() {
        running = false
        adapterHandedOff = false
        closeHeldSockets()
        serverSocket.getAndSet(null)?.let { runCatching { it.close() } }
        markerSocket.getAndSet(null)?.let { runCatching { it.close() } }
        secondSocket.getAndSet(null)?.let { runCatching { it.close() } }
        linkOrder.unpublished()
        log("BT: listener stopped")
    }
}
