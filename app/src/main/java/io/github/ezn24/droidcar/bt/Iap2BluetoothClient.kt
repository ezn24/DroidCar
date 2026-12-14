package io.github.ezn24.droidcar.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.HeadUnitProfile
import io.github.ezn24.droidcar.iap2.Iap2SenderSession
import io.github.ezn24.droidcar.iap2.ReceiverProfile
import io.github.ezn24.droidcar.transport.Iap2LinkChannel
import io.github.ezn24.droidcar.transport.StreamDuplexStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Wireless iAP2 RFCOMM client where the phone (iPhone role) **actively connects to the head unit**; added in the real-car stage.
 *
 * Real wireless CarPlay link direction (follows carplay-wifi-extractor client mode, verified on a real car):
 * after the phone and head unit complete system-level Bluetooth pairing, the **phone connects in** to the accessory-side service
 * advertised in the head unit SDP (UUID 00000000-deca-fade-deca-deafdecacaff, measured present in the Audi MIB3 SDP);
 * the head unit never connects back to the phone (the DiPlay test bench does, but that is receiver test behavior).
 *
 * Once connected it reuses exactly the same sender bring-up as the test bench ([Iap2SenderSession]),
 * and on success calls [onEndpoint] to hand over the hotspot credentials and the AirPlay endpoint.
 */
class Iap2BluetoothClient internal constructor(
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
    /** Target head unit (read dynamically: no link restart needed after selection, it takes effect on the next attempt). */
    private val targetProvider: () -> TargetDevicePrefs.Target? = { null },
    /** Our own means are used up with this car: what the driver can do. */
    private val onAdvice: (LinkOrderPolicy.Advice) -> Unit = {},
) {
    companion object {
        /**
         * Accessory-side (head unit) wireless iAP2 service UUID.
         * The phone-side UUID is ...cafe (xcertplay IAP2_IPHONE_UUID), the accessory side is ...caff.
         */
        val ACCESSORY_IAP2_UUID: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacaff")

        private const val SESSION_TIMEOUT_MILLIS = 90_000L
        private const val RETRY_DELAY_MILLIS = 3_000L
        private const val BACKOFF_AFTER_MILLIS = 3 * 60_000L
        private const val LONG_BACKOFF_AFTER_MILLIS = 10 * 60_000L
        private const val FAILURE_LOG_THROTTLE_MILLIS = 15_000L

        /** Throttle for the "Bluetooth connected -> disconnected" log (the head unit may auto-reconnect repeatedly, avoids log spam). */
        private const val PROFILE_LOG_THROTTLE_MILLIS = 15_000L

        /** Wait window for the SDP service probe (fetchUuidsWithSdp -> ACTION_UUID broadcast). */
        private const val SDP_PROBE_TIMEOUT_MILLIS = 2_500L
    }

    private var thread: Thread? = null
    private val currentSocket = AtomicReference<BluetoothSocket?>(null)

    /**
     * Client thread generation: both start() and stop() increment it. A thread stuck in a blocking connect()
     * that stop() unblocks (by closing the connecting socket) exits at once on generation mismatch,
     * preventing "a thread survives stop and the old and new generations both connect to the head unit on the next start"
     * (measured 2026-10-11: several zombie threads doing RFCOMM concurrently make the head unit tear the link down repeatedly).
     */
    private val generation =
        java.util.concurrent.atomic
            .AtomicLong(0)

    @Volatile
    private var activeChannel: Iap2LinkChannel? = null

    @Volatile
    private var running = false

    /** Throttle for the "target device not in the paired list" notice (avoids log spam every 3 seconds). */
    private var lastTargetMissingLogAt = 0L

    /** Dedup for the "no iAP2 service -> skip" log (once per address is enough, repeated polling does not spam). */
    private val skippedNoService = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Cache of the "provides an iAP2 service" verdict (address -> verdict): SDP queries are not cheap, do not redo every 3s. */
    private val iap2ServiceCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val heyMissAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val heyRefreshed =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet<String>()

    /**
     * Whether the device provides the accessory-side iAP2 service (...caff): read the system uuids cache first, and if missing
     * trigger one SDP query via `fetchUuidsWithSdp` and wait for the `ACTION_UUID` broadcast (timeout counts as no service).
     * The verdict is cached until the client stops; a head unit firmware upgrade changing the UUID is covered by restarting the app.
     * Permission: start() already checked BLUETOOTH_CONNECT; a SecurityException from uuids/fetchUuidsWithSdp
     * is absorbed by runCatching (a failed probe counts as no service, so audio is not cut).
     */
    @SuppressLint("MissingPermission")
    private fun awaitIap2Service(device: BluetoothDevice): Boolean {
        val profile = HeadUnitProfile.adapter(runCatching { device.name }.getOrNull())
        val cached = iap2ServiceCache[device.address]
        if (cached != null && (cached || profile != HeadUnitProfile.HEYINCAR)) return cached

        fun cachedHas(): Boolean =
            runCatching {
                // uuids are ParcelUuid: compare their .uuid (a ParcelUuid never equals a UUID, so this was always false:
                // auto mode skipped every car and an explicit target ran the no-SDP channel scan for nothing, Toyota RAV4 2026-12-05)
                device.uuids?.any { it.uuid == ACCESSORY_IAP2_UUID } == true
            }.getOrDefault(false)

        if (cachedHas()) {
            iap2ServiceCache[device.address] = true
            return true
        }
        if (cached == false) {
            // A dual-mode box can publish its service only after bonding. One bounded refresh per connection.
            if (!profile.retryService(heyMissAt[device.address], android.os.SystemClock.elapsedRealtime()) ||
                !heyRefreshed.add(device.address)
            ) {
                return false
            }
            log("ADAPTER: refreshing Heyincar services after the initial miss")
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val receiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(
                    receiverContext: Context,
                    intent: android.content.Intent,
                ) {
                    @Suppress("DEPRECATION")
                    val hit = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (hit?.address == device.address) latch.countDown()
                }
            }
        val started =
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    android.content.IntentFilter(BluetoothDevice.ACTION_UUID),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                device.fetchUuidsWithSdp()
            }.getOrDefault(false)
        if (started) {
            try {
                latch.await(SDP_PROBE_TIMEOUT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        runCatching { context.unregisterReceiver(receiver) }
        val has = cachedHas()
        if (!has && profile == HeadUnitProfile.HEYINCAR) {
            heyMissAt.putIfAbsent(device.address, android.os.SystemClock.elapsedRealtime())
        }
        iap2ServiceCache[device.address] = has
        return has
    }

    /** Timestamp for the "Bluetooth connected -> disconnected" log throttle. */
    private var lastProfileLogAt = 0L

    /** Who starts the link with each car, learned from what it does ([LinkOrderPolicy]). */
    private val linkOrder by lazy { LinkOrders.of(context) }

    /** Addresses whose "already connected" state was looked up this round (no event tells about a link older than the process). */
    private val linkLookedUp = java.util.Collections.synchronizedSet(HashSet<String>())
    private val bmwNoted = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Runs [LinkOrderPolicy.Step.RestartBluetooth] for a car; every other step is returned unchanged. */
    private fun nextStep(
        device: BluetoothDevice,
        name: String,
        myGeneration: Long,
    ): LinkOrderPolicy.Step {
        val address = device.address
        if (linkLookedUp.add(address) && BtProfiles.connectedNames(context, address).isNotEmpty()) linkOrder.linkSeen(address)
        if (LinkOrderPolicy.isCfMoto(name) || LinkOrderPolicy.isCfMoto(targetProvider()?.name)) {
            return linkOrder.nextCfMoto(address)
        }
        val target = targetProvider()?.takeIf { it.address.equals(address, true) }
        if ((
                HeadUnitProfile.adapter(
                    name,
                ) == HeadUnitProfile.HEYINCAR ||
                    HeadUnitProfile.adapter(target?.name) == HeadUnitProfile.HEYINCAR
            ) &&
            linkOrder.unproven(address)
        ) {
            val gentle = linkOrder.nextHeyincar(address)
            if (gentle is LinkOrderPolicy.Step.Dial) {
                val present = awaitIap2Service(device)
                log("ADAPTER: Heyincar iAP2 advertised=$present, keeping HFP and listener active")
                if ((!present && target == null) || !running || generation.get() != myGeneration) {
                    linkOrder.dialEnded(address)
                    return LinkOrderPolicy.Step.Wait
                }
            }
            return gentle
        }
        val step = linkOrder.next(address) { BluetoothRestart.possible(context) }
        linkOrder.takeAdvice(address)?.let {
            log("LINK: advice for $name - $it")
            onAdvice(it)
        }
        if (step is LinkOrderPolicy.Step.Dial && LinkOrderPolicy.waitsForItsCall(name, linkOrder.order(address))) {
            if (bmwNoted.add(
                    address,
                )
            ) {
                log("LINK: $name is a BMW head unit that has not worked yet: it calls the phone itself, DroidCar does not dial it")
            }
            linkOrder.dialEnded(address)
            return LinkOrderPolicy.Step.Wait
        }
        if (step != LinkOrderPolicy.Step.RestartBluetooth) return step
        if (!running || generation.get() != myGeneration) return LinkOrderPolicy.Step.Wait
        log("LINK: $name has not started CarPlay on this Bluetooth connection - restarting the phone's Bluetooth for a new one")
        linkOrder.restarted(address, BluetoothRestart.run(context, log))
        return LinkOrderPolicy.Step.Wait
    }

    val isRunning: Boolean get() = running

    /** Pairing runs or just ended, also when it was started in Android's settings or on the car. */
    private val bondReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(
                receiverContext: Context,
                intent: android.content.Intent,
            ) {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                    BluetoothDevice.BOND_BONDING ->
                        if (linkOrder.bondingStarted(device.address)) {
                            io.github.ezn24.droidcar.util.Bg
                                .run("bt-forget-bond") { forgetPairingWeStarted(device.address) }
                        }
                    BluetoothDevice.BOND_NONE -> linkOrder.pairing(device.address, false)
                    BluetoothDevice.BOND_BONDED -> {
                        linkOrder.paired(device.address)
                        val target = targetProvider()
                        if (target == null || TargetDevicePrefs.matches(target, device.address)) {
                            log("LINK: paired just now (${device.address}) - if the car asks, choose Apple CarPlay")
                        }
                    }
                }
            }
        }
    private var bondReceiverUp = false

    private fun forgetPairingWeStarted(address: String) {
        log(
            "LINK: our call to $address started a pairing from the phone (the car had deleted this phone) - taking it back;" +
                " the car has to pair from its own menu",
        )
        val result =
            runCatching {
                io.github.ezn24.droidcar.shizuku.CarInputClient.service
                    ?.forgetBond(address)
            }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        log("LINK: pairing with $address taken back: ${result ?: "Shizuku not ready"}")
    }

    @Synchronized
    private fun watchBonds(on: Boolean) {
        if (on == bondReceiverUp) return
        bondReceiverUp = on
        runCatching {
            if (on) {
                ContextCompat.registerReceiver(
                    context,
                    bondReceiver,
                    android.content.IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED,
                )
            } else {
                context.unregisterReceiver(bondReceiver)
            }
        }
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    fun start(): Boolean {
        if (running) return true
        if (!hasPermission()) {
            log("BT-C: missing BLUETOOTH_CONNECT permission")
            return false
        }
        val adapter =
            try {
                context.getSystemService(BluetoothManager::class.java)?.adapter
            } catch (_: Exception) {
                null
            }
        if (adapter == null || !adapter.isEnabled) {
            log("BT-C: Bluetooth unavailable or off")
            return false
        }
        // Reset the SDP verdicts and skip logs every round (re-probe after a new pairing / firmware change)
        iap2ServiceCache.clear()
        heyMissAt.clear()
        heyRefreshed.clear()
        skippedNoService.clear()
        linkLookedUp.clear()
        linkOrder.started()
        watchBonds(true)
        running = true
        val myGeneration = generation.incrementAndGet()
        val target = targetProvider()
        log(
            "BT-C: started; will connect to the head unit wireless iAP2 service (...caff)" +
                if (target != null) {
                    ", target: \"${target.name}\" ${target.address} (only this device)"
                } else {
                    " (no target set: trying all candidate devices in turn, one can be chosen in Connection Setup)"
                },
        )
        Thread({ connectLoop(myGeneration) }, "iap2-bt-client").apply {
            isDaemon = true
            thread = this
            start()
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun connectLoop(myGeneration: Long) {
        val adapter =
            try {
                context.getSystemService(BluetoothManager::class.java)?.adapter
            } catch (_: Exception) {
                null
            } ?: return
        var lastFailureLogAt = 0L
        var failingSince = 0L
        while (running && generation.get() == myGeneration) {
            // Quiet mode (enabled after the 2026-10-10 user test): fully silent during a session, no connection attempts/logs at all:
            //  - inboundActive: a receiver is connecting to us (two RFCOMM links step on each other; Audi measured a messy double session)
            //  - sessionActive: a CarPlay session is established (endpoint obtained); all connection attempts to other receivers pause.
            //    Typical case: while connected to Redmi/DiPlay we no longer blindly probe the Audi (removes log noise and Bluetooth churn);
            //    resumes automatically when the session ends (either BT session ends / manual disconnect).
            if (BtSessionGate.inboundActive || BtSessionGate.sessionActive) {
                sleepQuietly(2_000)
                continue
            }
            val candidates = candidateDevices(adapter)
            if (candidates.isEmpty()) {
                log("BT-C: no paired Bluetooth devices; pair with the head unit in system settings first")
                sleepQuietly(RETRY_DELAY_MILLIS * 3)
                continue
            }
            var connected: BluetoothSocket? = null
            var connectedListen = 0L
            var usedOldWay = false
            for (device in toTry(candidates)) {
                if (!running || generation.get() != myGeneration) return
                val name =
                    try {
                        device.name
                    } catch (_: SecurityException) {
                        null
                    } ?: device.address
                // Auto mode (no target selected) goes through the SDP gate first: candidates = all paired devices, and headsets/watches
                // have no iAP2 service, so connecting fails and their HFP/A2DP would be cut for nothing (the device-level
                // disconnect fallback
                // would even hit other online devices); only after confirming ...caff do we enter the "disconnect + connect" flow. A
                // user-selected target skips the gate (explicitly chosen, keep the original path and timing).
                if (targetProvider() == null && !LinkOrderPolicy.isCfMoto(name) && !awaitIap2Service(device)) {
                    if (skippedNoService.add(device.address)) {
                        log("BT-C: skipping \"$name\" (no iAP2 service found; not a CarPlay device, leaving its audio connection alone)")
                    }
                    continue
                }
                // A device search slows the car's service lookup and its call to us
                if (linkOrder.justLinked(device.address)) runCatching { adapter.cancelDiscovery() }
                // Who starts the link, and on which Bluetooth connection: [LinkOrderPolicy]
                val step = nextStep(device, name, myGeneration) as? LinkOrderPolicy.Step.Dial ?: continue
                runCatching { adapter.cancelDiscovery() }
                // "Pair only, do not connect": Audi MIB3 measured that while the phone and head unit are connected over Bluetooth
                // (HFP/A2DP online) the head unit does not open its wireless CarPlay iAP2 service window,
                // which shows up as a connect failure every 3s. iAP2 is an independent direct SDP service unrelated to these
                // profiles, and disconnecting them does not affect CarPlay itself (audio goes over AirPlay on WiFi).
                if (step.dropProfiles) {
                    usedOldWay = true
                    val dropped = BtProfiles.disconnect(context, device)
                    if (dropped.isNotEmpty()) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastProfileLogAt > PROFILE_LOG_THROTTLE_MILLIS) {
                            lastProfileLogAt = now
                            val left = BtProfiles.stillConnected(context, device.address)
                            log(
                                "BT-C: $name is Bluetooth-connected (${dropped.joinToString("/")}); disconnected" +
                                    if (left.isEmpty()) "" else " (${left.joinToString("/")} still online)",
                            )
                            log("BT-C: head unit does not accept CarPlay while Bluetooth-connected; keeping pair-only")
                        }
                    }
                } else {
                    log("LINK: calling $name without speaking first, its Bluetooth profiles stay connected")
                }
                var socket = tryConnect(device)
                // An explicitly chosen head unit whose SDP has no iAP2 record (#33): try RFCOMM channels directly.
                if (socket == null &&
                    step.dropProfiles &&
                    targetProvider() != null &&
                    running &&
                    generation.get() == myGeneration &&
                    !awaitIap2Service(device)
                ) {
                    socket = connectWithoutSdp(device, name, myGeneration)
                }
                if (socket != null) {
                    log("BT-C: connected to the wireless iAP2 service of $name (RFCOMM established)")
                    BtSessionGate.lastPeerAddress = device.address
                    io.github.ezn24.droidcar.cars.KnownCars
                        .selectCar(context, device.address, name)
                    connected = socket
                    connectedListen = step.listenMillis
                    break
                } else {
                    linkOrder.dialEnded(device.address)
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastFailureLogAt > FAILURE_LOG_THROTTLE_MILLIS) {
                        lastFailureLogAt = now
                        log(
                            "BT-C: connecting to $name failed (head unit not ready or not in wireless pairing window: $lastDialError), retrying...",
                        )
                    }
                }
            }
            if (connected == null && !usedOldWay) {
                sleepQuietly(500)
                continue
            }
            if (connected == null) {
                val now = android.os.SystemClock.uptimeMillis()
                if (failingSince == 0L) failingSince = now
                sleepQuietly(retryDelay(now - failingSince))
                continue
            }
            failingSince = 0L
            if (generation.get() != myGeneration) {
                // stop() raced with a successful connect(): this thread is stale, do not build a session
                currentSocket.getAndSet(null)?.let { runCatching { it.close() } }
                return
            }
            runSession(connected, connectedListen)
            sleepQuietly(RETRY_DELAY_MILLIS)
        }
        log("BT-C: client stopped")
    }

    /**
     * Without a chosen car: the ones connected right now, if any; earphones never (many carry the same iAP2 service). Paging
     * one absent device after the other took 50 s per round while the BMW of issue #3 was connected and waiting.
     */
    @SuppressLint("MissingPermission")
    private fun toTry(candidates: List<BluetoothDevice>): List<BluetoothDevice> {
        if (targetProvider() != null) return candidates
        val cars =
            candidates.filter { device ->
                val kind = runCatching { device.bluetoothClass }.getOrNull()
                if (!AutoCandidates.isPersonal(kind?.majorDeviceClass, kind?.deviceClass)) return@filter true
                if (skippedNoService.add(device.address)) log("BT-C: skipping a headset, speaker or watch (${device.address})")
                false
            }
        for (device in cars) {
            if (linkLookedUp.add(device.address) && BtProfiles.connectedNames(context, device.address).isNotEmpty()) {
                linkOrder.linkSeen(device.address)
            }
        }
        return AutoCandidates.pick(
            cars,
            linked = { linkOrder.isLinked(it.address) },
            knownToWork = { linkOrder.order(it.address) != LinkOrder.UNKNOWN },
        )
    }

    /**
     * Candidate devices: paired devices whose SDP cache has the accessory UUID first;
     * when the cache is missing, fall back to all paired devices (the SDP query at connect time filters on its own).
     * When a target head unit is set **only that device is returned** (avoids a wrong connection when the user paired several head units).
     */
    @SuppressLint("MissingPermission")
    private fun candidateDevices(adapter: android.bluetooth.BluetoothAdapter): List<BluetoothDevice> {
        val bonded =
            try {
                adapter.bondedDevices?.toList().orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            }
        targetProvider()?.let { target ->
            // Target policy: an address match is the only candidate and is not filtered by the SDP cache (the cache may be missing,
            // and an explicit user choice should be tried); when the target is not in the paired list, notify once and idle-wait.
            val hit = bonded.filter { TargetDevicePrefs.matches(target, it.address) }
            if (hit.isEmpty()) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastTargetMissingLogAt > FAILURE_LOG_THROTTLE_MILLIS) {
                    lastTargetMissingLogAt = now
                    log(
                        "BT-C: target device \"${target.name}\" (${target.address}) is not in the paired list" +
                            "; pair it in system Bluetooth settings, or pick another target in Connection Setup",
                    )
                }
                return emptyList()
            }
            return hit
        }
        val withService =
            bonded.filter { device ->
                device.uuids?.any { it.uuid == ACCESSORY_IAP2_UUID } == true
            }
        return if (withService.isNotEmpty()) withService else bonded
    }

    /** Why the last dial failed: a refusal within milliseconds and a car that is away look the same otherwise. */
    private var lastDialError: String? = null

    @SuppressLint("MissingPermission")
    private fun tryConnect(device: BluetoothDevice): BluetoothSocket? {
        val socket =
            try {
                device.createRfcommSocketToServiceRecord(ACCESSORY_IAP2_UUID)
            } catch (error: IOException) {
                return null
            }
        // Register before connecting: connect() is blocking (SDP query + link setup can take tens of seconds),
        // and stop() can only interrupt it with close() if it has the socket reference, otherwise the thread lingers.
        currentSocket.set(socket)
        val startedAt = android.os.SystemClock.uptimeMillis()
        return try {
            socket.connect()
            lastDialError = null
            socket
        } catch (error: IOException) {
            lastDialError = "${error.message} after ${android.os.SystemClock.uptimeMillis() - startedAt} ms"
            currentSocket.compareAndSet(socket, null)
            runCatching { socket.close() }
            null
        }
    }

    /** Address -> uptime of the last full channel scan without a hit ([RfcommChannelScan.RESCAN_AFTER_MILLIS]). */
    private val lastChannelScanAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The head unit lists no iAP2 service in SDP (some hide it from non-Apple phones, upstream #33): try RFCOMM
     * channels directly and keep the first one that answers the iAP2 detect marker. The channel that worked before is
     * tried every round; a full scan runs at most once per [RfcommChannelScan.RESCAN_AFTER_MILLIS].
     */
    @SuppressLint("MissingPermission")
    private fun connectWithoutSdp(
        device: BluetoothDevice,
        name: String,
        myGeneration: Long,
    ): BluetoothSocket? {
        val address = device.address
        val remembered = RfcommChannelScan.remembered(context, address)
        val now = android.os.SystemClock.uptimeMillis()
        val fullScan = now - (lastChannelScanAt[address] ?: Long.MIN_VALUE / 2) >= RfcommChannelScan.RESCAN_AFTER_MILLIS
        val channels =
            when {
                fullScan -> RfcommChannelScan.order(remembered)
                remembered != null -> listOf(remembered)
                else -> return null
            }
        if (fullScan) {
            val listed = runCatching { device.uuids?.joinToString { it.uuid.toString() } }.getOrNull() ?: "none"
            log("BT-C: $name lists no iAP2 service in SDP (listed: $listed); trying RFCOMM channels directly")
        }
        for (channel in channels) {
            if (!running || generation.get() != myGeneration) return null
            probeChannel(device, channel)?.let { socket ->
                RfcommChannelScan.remember(context, address, channel)
                lastChannelScanAt.remove(address)
                log("BT-C: $name answered iAP2 on RFCOMM channel $channel (no SDP record)")
                return socket
            }
        }
        if (fullScan) {
            lastChannelScanAt[address] = android.os.SystemClock.uptimeMillis()
            log("BT-C: no RFCOMM channel of $name answered iAP2; next scan in ${RfcommChannelScan.RESCAN_AFTER_MILLIS / 1000} s")
        }
        return null
    }

    /** Connect to one RFCOMM channel (hidden `createRfcommSocket(int)`), send the detect marker and wait for an iAP2 answer. */
    @SuppressLint("MissingPermission", "DiscouragedPrivateApi")
    private fun probeChannel(
        device: BluetoothDevice,
        channel: Int,
    ): BluetoothSocket? {
        val socket =
            runCatching {
                BluetoothDevice::class.java
                    .getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    .invoke(device, channel) as BluetoothSocket
            }.getOrNull() ?: return null
        currentSocket.set(socket)
        try {
            socket.connect()
            socket.outputStream.write(RfcommChannelScan.DETECT)
            socket.outputStream.flush()
            val input = socket.inputStream
            val buf = ByteArray(64)
            var length = 0
            val deadline = android.os.SystemClock.uptimeMillis() + RfcommChannelScan.ANSWER_TIMEOUT_MILLIS
            // BluetoothSocket has no read timeout: poll available() so a silent channel cannot hang the loop.
            while (android.os.SystemClock.uptimeMillis() < deadline && length < buf.size) {
                val available = input.available()
                if (available <= 0) {
                    Thread.sleep(40)
                    continue
                }
                val read = input.read(buf, length, minOf(available, buf.size - length))
                if (read < 0) break
                length += read
                if (RfcommChannelScan.looksLikeIap2(buf, length)) return socket
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        currentSocket.compareAndSet(socket, null)
        runCatching { socket.close() }
        return null
    }

    private fun runSession(
        socket: BluetoothSocket,
        listenMillis: Long,
    ) {
        val address = runCatching { socket.remoteDevice?.address }.getOrNull()
        val openedAt = android.os.SystemClock.elapsedRealtime()
        val stream =
            StreamDuplexStream(socket.inputStream, socket.outputStream) {
                runCatching { socket.close() }
            }
        val channel =
            Iap2LinkChannel(
                stream,
                name = "iap2-bt-car",
                adapterMode = false,
                carLink = true,
                listenMillis = listenMillis,
            ) { line -> log(line) }
        activeChannel = channel
        try {
            channel.runSenderSession(
                context,
                SESSION_TIMEOUT_MILLIS,
                log,
                onEndpoint,
                onWifiCredentials,
                onEndpointUpdate,
                onLinkClosed,
                knownCarSsid,
                onGeneration,
            )
        } catch (error: IOException) {
            log("BT-C: SESSION failed - ${error.message}")
        } finally {
            activeChannel = null
            currentSocket.getAndSet(null)?.let { runCatching { it.close() } }
            runCatching { socket.close() }
            address?.let { linkOrder.dialEnded(it) }
            linkOrder.reportLink(address, channel, openedAt, carDialled = false, log = log)
            io.github.ezn24.droidcar.bt.capture.BluetoothCapture
                .onSetback(context)
            channel.close()
            log("BT-C: session round ended (client still running, will reconnect automatically)")
        }
    }

    /**
     * Actively end the current BT control session (the reconnect loop is unaffected). Used to reproduce the retired control channel
     * state before AirPlay pairing.
     */
    fun detachCurrentSession() {
        activeChannel?.let { channel ->
            activeChannel = null
            channel.close()
            log("BT-C: current control session actively disconnected")
        }
        currentSocket.getAndSet(null)?.let { runCatching { it.close() } }
    }

    fun stop() {
        running = false
        // Increment the generation: even if a thread is stuck in connect() it will later kill itself on generation mismatch and not
        // revive on the next start
        generation.incrementAndGet()
        watchBonds(false)
        currentSocket.getAndSet(null)?.let { runCatching { it.close() } }
        activeChannel?.let { runCatching { it.close() } }
        thread?.interrupt()
        thread = null
        log("BT-C: stopped")
    }

    private val wakeLock = Object()

    /** Sleep that [nudge] can cut short (the car's Bluetooth just came up: try at once instead of after the backoff). */
    private fun sleepQuietly(millis: Long) {
        try {
            synchronized(wakeLock) { wakeLock.wait(millis) }
        } catch (_: InterruptedException) {
        }
    }

    /** A paired device's ACL just connected: end the current retry wait. */
    fun nudge() {
        synchronized(wakeLock) { wakeLock.notifyAll() }
    }

    /**
     * Retry delay after consecutive failures: 3 s for the first [BACKOFF_AFTER_MILLIS] (a car that is just starting is
     * not delayed), then 15 s, and 30 s after [LONG_BACKOFF_AFTER_MILLIS]. With the car out of range the loop used to
     * page over RFCOMM (plus three profile queries) every 3 s for as long as the connection was armed. The car's ACL
     * coming up still triggers an immediate attempt ([nudge] from CarBluetoothReceiver).
     */
    private fun retryDelay(failingFor: Long): Long =
        when {
            failingFor < BACKOFF_AFTER_MILLIS -> RETRY_DELAY_MILLIS
            failingFor < LONG_BACKOFF_AFTER_MILLIS -> 15_000L
            else -> 30_000L
        }
}

/**
 * Inbound session gate: while an iAP2 session initiated by the head unit is active, the outbound client pauses connection attempts.
 * Reason: a head unit usually has a single wireless iAP2 context, and links opened in both directions interfere with each other.
 */
object BtSessionGate {
    /**
     * Bluetooth address of the last iAP2 peer (the car), outbound or inbound. The lock-screen virtual device is
     * associated with it; with target "Auto" the actual peer is the only reliable source.
     */
    @Volatile
    var lastPeerAddress: String? = null

    /** An inbound (head unit initiated) iAP2 session is active: outbound pauses so two RFCOMM links do not step on each other. */
    @Volatile
    var inboundActive: Boolean = false

    /**
     * A CarPlay session is established (set after any path obtains an endpoint, maintained by SessionController):
     * suspends all outbound connection attempts (quiet mode); typically it stops probing the Audi while connected to DiPlay.
     * Cleared by SessionController when the session ends / on manual disconnect.
     */
    @Volatile
    var sessionActive: Boolean = false
}

/** After a link ended: what it says about who should speak first with this car. */
internal fun LinkOrderPolicy.reportLink(
    address: String?,
    channel: Iap2LinkChannel,
    openedAt: Long,
    carDialled: Boolean,
    log: (String) -> Unit,
) {
    if (address == null || channel.adapterMode) return
    if (channel.wasReady && channel.receivedBytes > 0) {
        linked(address, channel.carSpokeFirst, carDialled)
        return
    }
    if (!channel.closedByPeer) return
    val elapsed = android.os.SystemClock.elapsedRealtime() - openedAt
    log("LINK: the car hung up after ${elapsed}ms, ${channel.receivedBytes} bytes received")
    if (hungUp(address, elapsed, channel.receivedBytes, channel.weSpokeFirst)) {
        log("LINK: it does not like being spoken to first - giving the car its turn")
    }
}
