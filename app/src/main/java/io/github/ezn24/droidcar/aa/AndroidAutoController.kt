package io.github.ezn24.droidcar.aa

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import aap_protobuf.service.inputsource.message.PointerActionOuterClass.PointerAction
import aap_protobuf.service.media.shared.message.AudioConfigurationOuterClass.AudioConfiguration
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.KeyEvent
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.aa.cert.CertificateStore
import io.github.ezn24.droidcar.aa.transport.TcpServer
import io.github.ezn24.droidcar.aa.transport.UsbAccessoryTransport
import io.github.ezn24.droidcar.aa.transport.WirelessConnector
import io.github.ezn24.droidcar.aa.transport.WirelessPermissionException
import io.github.ezn24.droidcar.aa.transport.WirelessVpnBlockedException
import io.github.ezn24.droidcar.audio.SystemAudioTap
import io.github.ezn24.droidcar.capture.HiddenDisplaySource
import io.github.ezn24.droidcar.input.TouchReports
import io.github.ezn24.droidcar.input.TouchRouter
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.shizuku.ShizukuGate
import io.github.ezn24.droidcar.util.Bg
import io.github.ezn24.droidcar.util.SessionHooks
import io.github.ezn24.droidcar.video.ProjectionEncoder
import net.prototux.aare.aap.AapLog
import net.prototux.aare.aap.AapSession
import net.prototux.aare.aap.PhoneDescription
import net.prototux.aare.aap.ServiceChannel
import net.prototux.aare.aap.SessionOptions
import net.prototux.aare.aap.Transport
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.InputChannel
import net.prototux.aare.aap.channels.MicrophoneChannel
import net.prototux.aare.aap.channels.SensorChannel
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.aap.channels.WifiProjectionChannel
import net.prototux.aare.aap.wireless.WirelessBootstrap

/**
 * Android Auto sessions (experimental), phone side, on AARE's AAP stack (`:aap`, ported). Three ways in:
 * - wired: the head unit switches the phone into USB accessory mode ([onUsbAccessory], started from
 *   [UsbAccessoryActivity], whatever the connect switch says, since plugging in is the user's action);
 * - wireless: with the shared connect switch, Bluetooth RFCOMM to a bonded head unit offering wireless
 *   Android Auto, its Wi-Fi, then TCP to its AAP server ([WirelessConnector]);
 * - bench: AARE's desktop head unit through `adb forward tcp:5277 localabstract:aare_hu` ([TcpServer], adb only).
 * The car sees DroidCar's launcher, like the other protocols; head units that only accept Google's certificate
 * need one imported or downloaded into [CertificateStore].
 */
object AndroidAutoController {
    private val log: (String) -> Unit = { SessionController.appendLog(it) }
    private val aapLog =
        object : AapLog {
            override fun d(msg: String) = Unit

            override fun i(msg: String) = log("AA: $msg")

            override fun w(
                msg: String,
                t: Throwable?,
            ) = log("AA: WARN $msg${t?.let { " - ${it.javaClass.simpleName}: ${it.message}" } ?: ""}")

            override fun e(
                msg: String,
                t: Throwable?,
            ) = log("AA: ERROR $msg${t?.let { " - ${it.javaClass.simpleName}: ${it.message}" } ?: ""}")
        }

    @Volatile private var app: Context? = null

    @Volatile var enabled = false
        private set

    @Volatile var streaming = false
        private set

    @Volatile var framesSent = 0L
        private set

    @Volatile private var session: AapSession? = null
    private var server: TcpServer? = null
    private var wirelessThread: Thread? = null

    /** Which stored certificate the next attempt offers (moves on when a head unit refuses one). */
    @Volatile private var certificateAttempt = 0

    @Volatile private var video: VideoChannel? = null
    private var input: InputChannel? = null
    private val audio = ArrayList<AudioChannel>()

    @Volatile private var mic: MicrophoneChannel? = null

    /** Car microphone PCM goes into the Shizuku mic injection while an app records (null = phone mic in use). */
    @Volatile private var micDataAt = 0L

    internal fun micReady() = micOut != null && android.os.SystemClock.uptimeMillis() - micDataAt < 400L

    @Volatile private var micOut: java.io.OutputStream? = null

    @Volatile private var micWatch: Thread? = null

    @Volatile private var media: AudioChannel? = null

    @Volatile private var encoder: ProjectionEncoder? = null

    @Volatile private var source: HiddenDisplaySource? = null

    @Volatile private var tap: SystemAudioTap? = null

    @Volatile private var audioIdleThread: Thread? = null

    @Volatile private var lastPcmAt = 0L

    /** The car's navigation-voice channel and the reader of the phone's separated navigation voice. */
    @Volatile private var guidance: AudioChannel? = null

    @Volatile private var guidanceThread: Thread? = null

    /** Navigation voice runs on its own car channel now (the dock volume panel enables its navigation row). */
    val guidanceSeparated: Boolean get() = guidanceThread != null
    private var permissionLogged = false

    // ---- entry points ----

    fun start(context: Context) {
        askedAgainAt = 0L
        val ctx = context.applicationContext
        synchronized(this) {
            if (enabled) return
            enabled = true
            app = ctx
        }
        // Strict head units take only the Google-issued certificate: fetch it now if there is none yet (the phone is
        // still on its own network; the car's Wi-Fi comes later and only this app's car sockets use it)
        io.github.ezn24.droidcar.aa.cert.CertificateAutoUpdate
            .maybeRefresh(ctx)
        // The bench server is an abstract socket any local app can reach: debug builds only, or opted in from adb with
        // `adb shell setprop debug.droidcar.aa_bench 1` (release builds used to open it on every connect)
        if (benchServerAllowed()) {
            runCatching {
                server = TcpServer(lan = false) { transport -> runSession(transport, "adb bench", wireless = false) }.also { it.start() }
                log(
                    "AA: developer head-unit server on @${TcpServer.LOCAL_NAME} (adb forward tcp:5277 localabstract:${TcpServer.LOCAL_NAME})",
                )
            }.onFailure { log("AA: developer head-unit server not started - ${it.message}") }
        }
        wirelessThread =
            Thread({ wirelessLoop(ctx) }, "aa-wireless").apply {
                isDaemon = true
                start()
            }
    }

    private fun benchServerAllowed(): Boolean =
        io.github.ezn24.droidcar.BuildConfig.DEBUG ||
            runCatching {
                Class
                    .forName("android.os.SystemProperties")
                    .getMethod("get", String::class.java, String::class.java)
                    .invoke(null, "debug.droidcar.aa_bench", "0") == "1"
            }.getOrDefault(false)

    fun stop() {
        synchronized(this) {
            if (!enabled) return
            enabled = false
        }
        runCatching { server?.stop() }
        server = null
        wirelessThread?.interrupt()
        wirelessThread = null
        session?.stop()
        Bg.run("aa-stop") { endProjection("Android Auto turned off") }
    }

    /** A head unit switched the phone into USB accessory mode (Android Auto over a cable). */
    fun onUsbAccessory(
        context: Context,
        accessory: UsbAccessory,
    ) {
        val ctx = context.applicationContext
        app = ctx
        if (session != null) return log("AA: USB head unit attached while a session runs, ignored")
        if (!UsbAccessoryTransport.isAndroidAuto(accessory)) return
        Bg.run("aa-usb") {
            val transport =
                runCatching { UsbAccessoryTransport(ctx.getSystemService(UsbManager::class.java), accessory) }
                    .onFailure { log("AA: cannot open the USB accessory - ${it.message}") }
                    .getOrNull() ?: return@run
            runSession(transport, "USB", wireless = false)
        }
    }

    private fun wirelessLoop(ctx: Context) {
        // The phone's stable id goes into the version response as device_serial and phone_info.instance_id, like
        // the official phone and AARE: strict head units (AARE #46, a 2024 RAV4) hold back the WifiStartRequest
        // without the serial, and Google's receiver library ignores every phone message except pings and version
        // responses until phone_info has an instance id. Without them a Toyota RAV4 (DENSO TEN T2) answered the
        // version exchange and then neither started nor answered our own WifiStartRequest (2026-12-05).
        val id = instanceId(ctx)
        val connector =
            WirelessConnector(
                ctx,
                aapLog,
                WirelessConnector.Options(
                    bootstrap =
                        WirelessBootstrap.Options(
                            deviceSerial = id,
                            instanceId = id,
                            deviceName = Build.MODEL,
                            phoneWifiFrequencies = { phoneWifiFrequencies(ctx) },
                            onStartRequestInSession = { carAskedAgain() },
                        ),
                    preApproveWifi = { approveWifiRequests(ctx) },
                    onStep = { step, detail -> showStep(step, detail) },
                    // A VPN without bypass refuses our socket on the car's Wi-Fi (user report 2026-12-07): shell may
                    // still open it (CarInputServiceImpl.connectTcpOnNetwork)
                    connectElsewhere = { network, ip, port, timeoutMs ->
                        io.github.ezn24.droidcar.shizuku.CarInputClient.service
                            ?.connectTcpOnNetwork(network.networkHandle, ip, port, timeoutMs)
                    },
                ),
            )
        takeBackLeftoverWifiApproval(ctx)
        var failingSince = 0L
        var busyHintLogged = false
        while (enabled) {
            try {
                if (session == null && !otherProjectionRunning()) {
                    val car = connector.findConnectedHeadUnits().firstOrNull()
                    if (car != null) {
                        log("AA: a bonded head unit offers wireless Android Auto, connecting")
                        // The lock-screen route (VirtualDeviceSession) associates the car by this address; only the
                        // iAP2 paths set it, so an Android Auto session got the legacy displays that go black on the power key.
                        io.github.ezn24.droidcar.bt.BtSessionGate.lastPeerAddress = car.address
                        carAddress = car.address
                        io.github.ezn24.droidcar.cars.KnownCars
                            .selectCar(
                                ctx,
                                car.address,
                                io.github.ezn24.droidcar.cars.KnownCars
                                    .bluetoothName(ctx, car.address),
                            )
                        val transport = connector.connectBlocking(car)
                        failingSince = 0L
                        if (enabled) runSession(transport, "wireless", wireless = true) else transport.close()
                    } else {
                        hint(io.github.ezn24.droidcar.R.string.aa_phase_waiting)
                    }
                }
                waitForCar(WIRELESS_POLL_MS)
            } catch (_: InterruptedException) {
                return
            } catch (e: WirelessPermissionException) {
                if (!permissionLogged) log("AA: wireless needs ${e.missing.map { it.substringAfterLast('.') }}")
                permissionLogged = true
                runCatching { Thread.sleep(WIRELESS_POLL_MS) }.onFailure { return }
            } catch (e: Exception) {
                log("AA: wireless attempt failed - ${e.message}")
                val now = android.os.SystemClock.uptimeMillis()
                if (failingSince == 0L) failingSince = now
                // The head unit takes one Android Auto client at a time: the phone's own Android Auto app connects
                // to it as well (a Toyota RAV4 refused every RFCOMM connect for minutes, 2026-12-05)
                // Not for a VPN refusal: the car answered fine there, and the hint sent the user the wrong way (2026-12-07)
                val vpn = generateSequence<Throwable>(e) { it.cause }.any { it is WirelessVpnBlockedException }
                if (!busyHintLogged && !vpn && now - failingSince > 60_000L) {
                    busyHintLogged = true
                    log(
                        "AA: the head unit keeps refusing; if the phone's own Android Auto app is connected to it, turn off " +
                            "wireless Android Auto in that app, then reconnect the car's Bluetooth",
                    )
                }
                // Back off like the CarPlay client: a car that is away or busy was dialled every 9 s for as long as it lasted
                val wait =
                    when {
                        now - failingSince < 3 * 60_000L -> WIRELESS_POLL_MS
                        now - failingSince < 10 * 60_000L -> 15_000L
                        else -> 30_000L
                    }
                hint(io.github.ezn24.droidcar.R.string.aa_phase_retry, (wait / 1000).toInt())
                runCatching { Thread.sleep(wait) }.onFailure { return }
            }
        }
    }

    private fun otherProjectionRunning() =
        SessionController.isStreaming() ||
            io.github.ezn24.droidcar.carlife.CarLifeController.streaming ||
            io.github.ezn24.droidcar.iccoa.IccoaController.streaming

    // ---- session ----

    private fun runSession(
        transport: Transport,
        via: String,
        wireless: Boolean,
    ) {
        val ctx = app ?: return transport.close()
        synchronized(this) {
            if (session != null || otherProjectionRunning()) {
                log("AA: $via connection refused - another session runs")
                transport.close()
                return
            }
        }
        val entry = CertificateStore(ctx).pick(certificateAttempt)
        hint(io.github.ezn24.droidcar.R.string.aa_phase_session)
        log("AA: $via session starting (certificate '${entry.name}'${if (entry.isGoogleIssued) ", Google-issued" else ""})")
        val s =
            AapSession(
                transport,
                entry.identity,
                PhoneDescription(deviceName = Build.MODEL, label = "DroidCar", instanceId = instanceId(ctx)),
                callbacks,
                aapLog,
                SessionOptions(sendPings = wireless),
            )
        session = s
        s.start()
    }

    private val callbacks =
        object : AapSession.Callbacks {
            override fun onServiceDiscovery(
                session: AapSession,
                response: ServiceDiscoveryResponse,
            ): List<ServiceChannel> {
                log("AA: head unit '${response.displayName}' offers ${response.channelsCount} services")
                carDetail = AapSession.describe(response).substringBefore(" [")
                carMake =
                    response.headunitInfo.make
                        .ifEmpty { response.make }
                        .trim()
                carLabel = exitLabel(response.displayName, carMake)
                val channels = ArrayList<ServiceChannel>()
                audio.clear()
                for (s in response.channelsList) channelFor(s, channels)
                return channels
            }

            override fun onRunning(session: AapSession) = log("AA: session running")

            override fun onClosed(
                session: AapSession,
                reason: String,
                error: Throwable?,
            ) {
                if (session.certificateRefusal != null) {
                    certificateAttempt++
                    log(
                        "AA: the head unit refused the phone certificate; the next attempt offers another one (import Google's for strict head units)",
                    )
                }
                log("AA: session closed - $reason")
                if (this@AndroidAutoController.session === session) this@AndroidAutoController.session = null
                Bg.run("aa-closed") {
                    val wasStreaming = streaming
                    val restarts = android.os.SystemClock.uptimeMillis() - askedAgainAt < CAR_RESTART_MS
                    endProjection(reason)
                    if (wasStreaming && restarts && enabled) {
                        log("AA: the car asked for a new session before it ended this one - connecting again")
                        nudge()
                        endIfNotBack()
                    } else if (wasStreaming) {
                        app?.let { SessionController.onOtherProtocolEnded(it, "Android Auto") }
                    }
                }
            }
        }

    /** When the car last sent a WifiStartRequest although a session was up. */
    @Volatile private var askedAgainAt = 0L

    /**
     * The car starts over while we hold a session: the RAV4 did it 13 ms before it reset a running session, and 1 s after a
     * connection on which it then never spoke (2026-12-08). The first case reconnects by itself in onClosed; in the second
     * the session is given up early instead of after its 15 s.
     */
    private fun carAskedAgain() {
        askedAgainAt = android.os.SystemClock.uptimeMillis()
        val current = session ?: return
        if (streaming) return
        Bg.run("aa-silent-session") {
            Thread.sleep(CAR_RESTART_MS)
            if (session === current && !streaming && current.state == AapSession.State.VERSION) {
                log("AA: the car asked again and stays silent on this connection - starting over")
                current.stop()
            }
        }
    }

    /** The car announced a new session: if it does not come, the connection ends as usual. */
    private fun endIfNotBack() =
        Bg.run("aa-restart-watch") {
            val asked = askedAgainAt
            Thread.sleep(CAR_RESTART_WAIT_MS)
            // start() clears it: a connection the user started meanwhile is not ours to end
            if (enabled &&
                asked == askedAgainAt &&
                session == null &&
                !streaming
            ) {
                app?.let { SessionController.onOtherProtocolEnded(it, "Android Auto") }
            }
        }

    private fun channelFor(
        s: Service,
        channels: MutableList<ServiceChannel>,
    ) {
        when {
            s.hasMediaSinkService() && s.mediaSinkService.videoConfigsCount > 0 -> {
                // Main display only (display type 0); an instrument cluster stream is not offered yet
                if (s.mediaSinkService.displayType.number == 0 && video == null) {
                    video = VideoChannel(s, videoListener).also { channels += it }
                }
            }
            s.hasMediaSinkService() -> {
                // Calls stay on the car's Bluetooth like with the official phone: no telephony stream
                if (s.mediaSinkService.audioType != AudioStreamType.AUDIO_STREAM_TELEPHONY) {
                    val ch = AudioChannel(s, audioListener)
                    audio += ch
                    channels += ch
                }
            }
            s.hasInputSourceService() -> if (input == null) input = InputChannel(s, inputListener).also { channels += it }
            s.hasMediaSourceService() -> if (mic == null) mic = MicrophoneChannel(s, micListener).also { channels += it }
            s.hasSensorSourceService() ->
                channels +=
                    SensorChannel(
                        s,
                        object : SensorChannel.Listener {
                            override fun onSensors(batch: aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch) {
                                // The car's own day / night (headlights, light sensor) drives the map apps' car UI colours
                                batch.nightModeDataList.lastOrNull()?.takeIf { it.hasNightMode() }?.let {
                                    io.github.ezn24.droidcar.carapp.CarNight
                                        .setFromCar(it.nightMode, "Android Auto head unit")
                                }
                            }
                        },
                    )
            s.hasWifiProjectionService() -> channels += WifiProjectionChannel(s)
            else -> Unit
        }
    }

    private val audioListener =
        object : AudioChannel.Listener {
            override fun onUnderflow(channel: AudioChannel) {
                if (channel.underflows == 1 || channel.underflows % 25 == 0) log("AA: audio underflow: ${channel.report()}")
            }

            override fun onAudioReady(
                channel: AudioChannel,
                config: AudioConfiguration,
            ) {
                if (channel.streamType == AudioStreamType.AUDIO_STREAM_MEDIA && media == null) {
                    media = channel
                    log("AA: media audio ${config.samplingRate} Hz, ${config.numberOfChannels} ch")
                } else if (channel.streamType == AudioStreamType.AUDIO_STREAM_GUIDANCE && guidance == null) {
                    guidance = channel
                    log("AA: navigation voice channel ${config.samplingRate} Hz, ${config.numberOfChannels} ch")
                    if (streaming) startGuidance()
                }
            }
        }

    private val videoListener =
        object : VideoChannel.Listener {
            override fun chooseConfiguration(
                configs: List<VideoConfiguration>,
                preferred: List<Int>,
            ): Int = chooseVideo(configs, preferred)

            override fun onVideoStart(
                index: Int,
                config: VideoConfiguration,
            ) {
                Bg.run("aa-video") { startProjection(config) }
            }

            override fun onVideoFocus(projected: Boolean) {
                log("AA: video focus ${if (projected) "projected" else "native"}")
                if (projected) encoder?.requestKeyFrame()
            }

            override fun onKeyFrameNeeded() {
                encoder?.requestKeyFrame()
            }
        }

    // ---- projection ----

    private fun startProjection(config: VideoConfiguration) {
        tapLogs = 0
        val ctx = app ?: return
        val ch = video ?: return
        endProjection(null)
        if (SessionController.isStreaming() ||
            io.github.ezn24.droidcar.carlife.CarLifeController.streaming ||
            io.github.ezn24.droidcar.iccoa.IccoaController.streaming
        ) {
            log("AA: another projection runs, not starting Android Auto video")
            return
        }
        // Android Auto won: the other protocols stop waiting before our displays come up
        SessionController.stopCarPlayForOtherProtocol(ctx, "Android Auto")
        io.github.ezn24.droidcar.carlife.CarLifeController
            .stop()
        io.github.ezn24.droidcar.iccoa.IccoaController
            .stop()
        val (w, h) = resolution(config.codecResolution)
        val fps = if (config.frameRate == VideoFrameRateType.VIDEO_FPS_60) 60 else 30
        // The car shows the frame less its margins, centred
        val marginW = config.widthMargin.coerceIn(0, w - 2)
        val marginH = config.heightMargin.coerceIn(0, h - 2)
        val visW = ((w - marginW) / 2) * 2
        val visH = ((h - marginH) / 2) * 2
        val bitrate = (w.toLong() * h * fps / 8).toInt().coerceIn(2_000_000, 12_000_000)
        val enc =
            ProjectionEncoder(
                w,
                h,
                fps,
                bitrate,
                log,
                frameHeadroom = HEADROOM,
                pendingVideo = {
                    if (ch.pendingFrames > 0 && (ch.ackLatencyMs >= 150 || ch.sendLatencyMs >= 60)) 3 else ch.pendingFrames
                },
                onConfig = { cfg -> ch.sendCodecConfig(cfg, 0, cfg.size) },
                onFrame = { frame, key, pts ->
                    framesSent++
                    ch.sendFrame(frame, HEADROOM, frame.size - HEADROOM, pts, key) { }
                },
            )
        val surface = enc.start() ?: return log("AA: no video encoder")
        encoder = enc
        val (touchW, touchH) = touchSize(visW, visH)
        val src = HiddenDisplaySource(ctx, log, fps)
        if (!src.attachFixed(surface, w, h, visW, visH, touchW, touchH)) {
            src.release()
            enc.stop()
            encoder = null
            log("AA: virtual displays failed (is Shizuku ready?)")
            return
        }
        source = src
        streaming = true
        publishExitToCar(ctx)
        SessionController.projectionScreenStarted(ctx)
        SessionHooks.onConnected(ctx)
        carAddress?.let {
            io.github.ezn24.droidcar.cars.KnownCars.recordConnected(
                ctx,
                io.github.ezn24.droidcar.launcher.settings.ConnectProtocol.ANDROID_AUTO,
                it,
                io.github.ezn24.droidcar.cars.KnownCars
                    .bluetoothName(ctx, it) ?: carLabel.orEmpty(),
                carDetail.orEmpty(),
            )
        }
        startAudio()
        startMicWatch(ctx.packageName)
        SessionController.maybeAutoPlay(ctx)
        log("AA: projecting ${visW}x$visH in a ${w}x$h@$fps frame")
    }

    /** Head-unit touches cover the visible area, in the declared panel's units (AARE's TouchMapper rules). */
    private fun touchSize(
        visW: Int,
        visH: Int,
    ): Pair<Int, Int> {
        val panel = input?.touchScreen
        val pw = panel?.width ?: 0
        val ph = panel?.height ?: 0
        val visiblePixels = pw > visW && ph > visH && kotlin.math.abs(pw.toFloat() / ph - visW.toFloat() / visH) < 0.02f
        val srcX = if (visiblePixels || pw <= 0) visW else pw
        val srcY = if (visiblePixels || ph <= 0) visH else ph
        log("AA: touch panel ${pw}x$ph -> mapped from ${srcX}x$srcY")
        return srcX to srcY
    }

    private fun startAudio() {
        startGuidance()
        lastPcmAt = 0L
        val current =
            SystemAudioTap(
                48_000,
                2,
                log,
                canSend = { media?.let { it.ready && (!it.started || it.hasRoom) } == true },
                onWindowFull = { media?.noteWindowFull() },
                // A guidance channel that comes up later takes the capture over
                prompts = if (guidanceThread != null) SystemAudioTap.Prompts.Elsewhere else SystemAudioTap.Prompts.Mixed,
            ) { pcm ->
                val ch = media ?: return@SystemAudioTap
                if (!streaming) return@SystemAudioTap
                if (lastPcmAt == 0L || !ch.started) {
                    session?.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN)
                    ch.startPlayback()
                }
                lastPcmAt = android.os.SystemClock.elapsedRealtime()
                val buf = ByteArray(pcm.size + HEADROOM)
                System.arraycopy(pcm, 0, buf, HEADROOM, pcm.size)
                ch.sendPcm(buf, HEADROOM, pcm.size, System.nanoTime() / 1000)
            }
        tap = current
        if (!current.start()) return
        audioIdleThread =
            Thread({
                var reportAt = 0L
                var idleStops = 0
                try {
                    while (streaming && tap === current) {
                        Thread.sleep(250)
                        if (tap !== current) break
                        val ch = media ?: continue
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (lastPcmAt > 0 && now - lastPcmAt > AUDIO_IDLE_MS) {
                            ch.stopPlayback()
                            lastPcmAt = 0
                            idleStops++
                        }
                        if (now >= reportAt) {
                            log("AA: ${ch.report()}, idle stops=$idleStops")
                            reportAt = now + 20_000L
                        }
                    }
                } catch (_: InterruptedException) {
                    // Session ended.
                }
            }, "aa-audio-idle").apply {
                isDaemon = true
                start()
            }
    }

    /**
     * Spoken directions on the car's guidance channel instead of mixed into music (user request 2026-12-07): the Shizuku
     * service loops USAGE_ASSISTANCE_NAVIGATION_GUIDANCE playback out of the system capture, and each prompt asks the
     * car for transient focus that may duck, so the car lowers music itself and its navigation volume applies. Before,
     * prompts went out inside the media stream at music volume. If the loopback is refused they stay in the media stream.
     */
    @Synchronized
    private fun startGuidance() {
        if (guidanceThread != null || !streaming) return
        val ch = guidance ?: return
        val cfg = ch.config ?: return
        val rate = cfg.samplingRate.takeIf { it > 0 } ?: 16_000
        val channels = cfg.numberOfChannels.takeIf { it in 1..2 } ?: 1
        val service = io.github.ezn24.droidcar.shizuku.CarInputClient.service
        val pipe =
            runCatching {
                service?.let {
                    io.github.ezn24.droidcar.audio.CarPlayGuidance
                        .startGuidanceCapture(it, rate, channels)
                }
            }.getOrNull() ?: return log("AA: navigation voice could not be separated, it stays in the media stream")
        log("AA: navigation voice goes to the car's guidance channel ($rate Hz, $channels ch)")
        guidanceThread = relayPrompts(ch, pipe, rate, channels)
    }

    /** Copies the loopback to the guidance channel; each prompt asks for transient focus and ends after a pause. */
    private fun relayPrompts(
        ch: AudioChannel,
        pipe: android.os.ParcelFileDescriptor,
        rate: Int,
        channels: Int,
    ): Thread =
        Thread({
            val input = android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe)
            val frame = ByteArray(rate / 50 * channels * 2)
            var lastVoiceAt = 0L
            var prompts = 0
            try {
                while (streaming && guidance === ch) {
                    if (io.github.ezn24.droidcar.audio
                            .readPcmFrame(input, frame) < 0
                    ) {
                        break
                    }
                    val now = System.currentTimeMillis()
                    if (frame.any { it.toInt() != 0 }) {
                        if (lastVoiceAt == 0L) {
                            session?.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            ch.startPlayback()
                            if (++prompts <=
                                3
                            ) {
                                log("AA: navigation prompt -> car guidance channel")
                            }
                        }
                        lastVoiceAt = now
                        val buf = ByteArray(frame.size + HEADROOM)
                        System.arraycopy(frame, 0, buf, HEADROOM, frame.size)
                        io.github.ezn24.droidcar.audio.AudioGain
                            .applyGuidance(buf, HEADROOM, frame.size)
                        ch.sendPcm(buf, HEADROOM, frame.size, System.nanoTime() / 1000)
                    } else if (lastVoiceAt > 0 && now - lastVoiceAt > GUIDANCE_IDLE_MS) {
                        endPrompt(ch)
                        lastVoiceAt = 0L
                    }
                }
            } catch (error: Throwable) {
                if (streaming) log("AA: navigation voice relay ended - $error")
            } finally {
                if (lastVoiceAt > 0) endPrompt(ch)
                runCatching { input.close() }
            }
        }, "aa-guidance").apply {
            isDaemon = true
            start()
        }

    /** Prompt over: stop its stream and give focus back to the music if it plays, else release it. */
    private fun endPrompt(ch: AudioChannel) {
        runCatching { ch.stopPlayback() }
        val musicPlaying = lastPcmAt > 0 && android.os.SystemClock.elapsedRealtime() - lastPcmAt < AUDIO_IDLE_MS
        session?.requestAudioFocus(
            if (musicPlaying) AudioFocusRequestType.AUDIO_FOCUS_GAIN else AudioFocusRequestType.AUDIO_FOCUS_RELEASE,
        )
    }

    @Synchronized
    private fun stopGuidance() {
        val t = guidanceThread ?: return
        guidanceThread = null
        runCatching {
            io.github.ezn24.droidcar.shizuku.CarInputClient.service
                ?.stopGuidanceCapture()
        }
        t.interrupt()
    }

    private val inputListener =
        object : InputChannel.Listener {
            override fun onInput(report: InputReport) {
                val ctx = app ?: return
                if (!streaming) return
                if (report.hasTouchEvent()) touch(ctx, report)
                if (report.hasKeyEvent()) {
                    for (k in report.keyEvent.keysList) if (k.down) key(k.keycode)
                }
            }
        }

    private fun touch(
        ctx: Context,
        report: InputReport,
    ) {
        val e = report.touchEvent
        val pointers = e.pointerDataList

        fun contact(
            i: Int,
            down: Boolean,
        ) {
            val p = pointers.getOrNull(i) ?: return
            TouchRouter.onContact(ctx, TouchReports.Contact(p.pointerId.coerceIn(0, 1), p.x, p.y, down))
        }
        tapTiming(e.action, report.timestamp)
        if (e.action == PointerAction.ACTION_DOWN) TouchRouter.noFingersDown(ctx)
        when (e.action) {
            PointerAction.ACTION_DOWN, PointerAction.ACTION_MOVED -> pointers.indices.forEach { contact(it, true) }
            PointerAction.ACTION_UP -> {
                pointers.indices.forEach { contact(it, false) }
                TouchRouter.noFingersDown(ctx)
            }
            PointerAction.ACTION_POINTER_DOWN -> pointers.indices.forEach { contact(it, true) }
            PointerAction.ACTION_POINTER_UP -> contact(e.actionIndex, false)
            else -> Unit
        }
    }

    private var tapDownCar = 0L
    private var tapDownPhone = 0L
    private var tapLogs = 0

    /**
     * Taps typed on the car sometimes count as long presses in the keyboard (user report 2026-12-07; rare on the phone).
     * A long press is timed on the phone from the arrival of DOWN, so it can come from the car holding the touch
     * (its own report times) or from UP arriving late over Wi-Fi (arrival times). Logs both for held taps, at most
     * 30 per session, so a drive's log shows which one it is.
     */
    private fun tapTiming(
        action: PointerAction,
        carTimestamp: Long,
    ) {
        val now = android.os.SystemClock.uptimeMillis()
        when (action) {
            PointerAction.ACTION_DOWN -> {
                tapDownCar = carTimestamp
                tapDownPhone = now
            }
            PointerAction.ACTION_UP -> {
                if (tapDownPhone == 0L) return
                val phoneMs = now - tapDownPhone
                val raw = carTimestamp - tapDownCar
                // Head units stamp in nanoseconds, microseconds or milliseconds: the unit closest to what the phone measured
                // (a 47 ms tap of the RAV4, 47410 us, was logged as 47 s)
                val carMs = listOf(raw / 1_000_000, raw / 1_000, raw).minBy { kotlin.math.abs(it - phoneMs) }
                tapDownPhone = 0L
                if ((phoneMs >= TAP_HELD_MS || carMs >= TAP_HELD_MS) && tapLogs < TAP_LOG_LIMIT) {
                    tapLogs++
                    log("AA-TOUCH: held tap: car says $carMs ms, arrived $phoneMs ms apart (raw car delta $raw)")
                }
            }
            else -> Unit
        }
    }

    /** Head-unit keys use Android key codes. */
    private fun key(code: Int) {
        when (code) {
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            ->
                Bg.run("aa-key") {
                    SessionController.injectNavigationKey(
                        if (code ==
                            KeyEvent.KEYCODE_ENTER
                        ) {
                            KeyEvent.KEYCODE_DPAD_CENTER
                        } else {
                            code
                        },
                    )
                }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            -> SessionController.dispatchMediaKey(code)
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST ->
                Bg.run("aa-voice") {
                    io.github.ezn24.droidcar.audio.CarMicController
                        .onVoiceButton()
                }
            else -> log("AA: car key $code has no action")
        }
    }

    /** Releases displays, encoder and audio of the current projection. */
    private val micListener =
        object : MicrophoneChannel.Listener {
            override fun onMicOpened(ok: Boolean) = log("AA: car microphone ${if (ok) "open" else "refused by the head unit"}")

            override fun onMicData(
                data: ByteArray,
                offset: Int,
                length: Int,
                timestampUs: Long,
            ) {
                // Android Auto sends 16-bit little-endian PCM, which is what the injected AudioTrack plays
                val out = micOut ?: return
                micLevel.add(data, offset, length)
                io.github.ezn24.droidcar.assist.VoiceLevel
                    .feed(data, offset, length, bigEndian = false, mic = true)
                runCatching { out.write(data, offset, length) }.onSuccess {
                    if (length > 0) micDataAt = android.os.SystemClock.uptimeMillis()
                }
            }
        }

    /** What the car's microphone sent since it was opened. */
    @Volatile private var micLevel =
        io.github.ezn24.droidcar.audio
            .PcmLevel()

    /**
     * An open microphone alone proves nothing: Android gives the recorder the phone's microphone back whenever the injected
     * track has nothing to play, so a car that sends no sound looks like one that was never used (user report 2026-12-09).
     */
    private fun reportMic(`when`: String) {
        val routes =
            runCatching {
                io.github.ezn24.droidcar.shizuku.CarInputClient.service
                    ?.recorderRoutes()
            }.getOrNull()
        log("AA: car microphone $`when`: ${micLevel.describe()}; recorders: ${routes?.ifBlank { "none" } ?: "unknown"}")
    }

    /**
     * Same rule as CarPlay's CarMicController: while any other app records (the voice assistant, a call), the car's
     * microphone replaces the phone's through the Shizuku AudioPolicy injection; 2 s after the last recorder stops the
     * phone gets its microphone back.
     */
    private fun startMicWatch(ownPackage: String) {
        if (mic == null) return log("AA: the head unit offers no microphone, apps use the phone's")
        micWatch =
            Thread({
                var quietSince = 0L
                var openedAt = 0L
                try {
                    while (streaming) {
                        Thread.sleep(MIC_WATCH_MS)
                        if (openedAt != 0L && android.os.SystemClock.elapsedRealtime() - openedAt >= MIC_REPORT_MS) {
                            openedAt = 0L
                            if (micOut != null) reportMic("after ${MIC_REPORT_MS / 1000} s")
                        }
                        val recorders =
                            runCatching {
                                io.github.ezn24.droidcar.shizuku.CarInputClient.service
                                    ?.activeMicApps()
                            }.getOrNull()
                                .orEmpty()
                                .split(',')
                                .filter { it.isNotBlank() }
                                .map { it.substringAfter(':') }
                                .filter { it != ownPackage && it != "com.android.shell" && it != "android" }
                        if (recorders.isNotEmpty()) {
                            quietSince = 0L
                            if (micOut == null) {
                                openCarMic(recorders)
                                if (micOut != null) openedAt = android.os.SystemClock.elapsedRealtime()
                            }
                        } else if (micOut != null) {
                            if (quietSince == 0L) quietSince = System.currentTimeMillis()
                            if (System.currentTimeMillis() - quietSince >= MIC_QUIET_MS) closeCarMic("no app recording any more")
                        }
                    }
                } catch (_: InterruptedException) {
                } finally {
                    closeCarMic("projection ended")
                }
            }, "aa-mic-watch").apply {
                isDaemon = true
                start()
            }
    }

    private fun openCarMic(recorders: List<String>) {
        val ch = mic ?: return
        val rate = ch.config?.samplingRate?.takeIf { it > 0 } ?: 16_000
        val pipe =
            runCatching {
                io.github.ezn24.droidcar.shizuku.CarInputClient.service
                    ?.startMicInjection(rate)
            }.getOrNull() ?: return log("AA: microphone injection failed to start, apps keep the phone microphone")
        micLevel =
            io.github.ezn24.droidcar.audio
                .PcmLevel()
        micOut = android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe)
        ch.openMic()
        log("AA: car microphone for ${recorders.joinToString()} ($rate Hz)")
    }

    private fun closeCarMic(reason: String) {
        val out = micOut ?: return
        micOut = null
        micDataAt = 0L
        runCatching { mic?.closeMic() }
        runCatching { out.close() }
        runCatching {
            io.github.ezn24.droidcar.shizuku.CarInputClient.service
                ?.stopMicInjection()
        }
        log("AA: car microphone closed - $reason (${micLevel.describe()})")
    }

    private fun endProjection(reason: String?) {
        val wasStreaming = streaming
        streaming = false
        micWatch?.interrupt()
        micWatch = null
        audioIdleThread?.interrupt()
        audioIdleThread = null
        tap?.stop()
        tap = null
        stopGuidance()
        source?.release()
        source = null
        encoder?.stop()
        encoder = null
        if (session == null) {
            video = null
            input = null
            media = null
            guidance = null
            mic = null
        }
        if (wasStreaming) {
            io.github.ezn24.droidcar.launcher.VirtualLauncher
                .setOemBlock(null)
            TouchRouter.reset()
            SessionController.projectionScreenStopped()
            app?.let { SessionHooks.onDisconnected(it) }
            if (reason != null) log("AA: projection ended - $reason")
        }
    }

    // ---- status line ----

    /** The phone's "connecting" line while Android Auto sets up (SessionController.phaseHint, cleared by the session). */
    private fun hint(
        res: Int,
        vararg args: Any,
    ) {
        if (streaming) return
        SessionController.phaseHint =
            if (args.isEmpty()) {
                io.github.ezn24.droidcar.ui.UiStrings
                    .text(res)
            } else {
                io.github.ezn24.droidcar.ui.UiStrings
                    .format(res, *args)
            }
    }

    private fun showStep(
        step: WirelessConnector.Step,
        detail: String?,
    ) = when (step) {
        WirelessConnector.Step.BLUETOOTH -> hint(io.github.ezn24.droidcar.R.string.aa_phase_bluetooth, detail ?: "")
        WirelessConnector.Step.NEGOTIATING -> hint(io.github.ezn24.droidcar.R.string.aa_phase_negotiating)
        WirelessConnector.Step.JOINING_WIFI -> hint(io.github.ezn24.droidcar.R.string.aa_phase_wifi, detail ?: "")
        WirelessConnector.Step.CONNECTING_SERVER -> hint(io.github.ezn24.droidcar.R.string.aa_phase_server)
    }

    // ---- exit to car ----

    /** The car's name for the launcher's "back to the car" cell, from service discovery. */
    @Volatile private var carLabel: String? = null

    @Volatile private var carMake: String = ""

    /** Make / model text from service discovery, for the known-cars list. */
    @Volatile private var carDetail: String? = null

    /** The wireless head unit's Bluetooth address (null over USB / the bench socket). */
    @Volatile private var carAddress: String? = null

    /**
     * The launcher cell that hands the screen back to the car (like the official phone's exit icon, and CarPlay's
     * /info oemIcons cell): Android Auto sends no icon, so a car glyph with the car's name.
     */
    private fun publishExitToCar(ctx: Context) {
        val label =
            carLabel ?: io.github.ezn24.droidcar.ui.UiStrings
                .text(io.github.ezn24.droidcar.R.string.aa_exit_to_car)
        // The car's own icon if it ever connected over CarPlay (Android Auto sends none), else our own emblem
        // from the make the car reports, else a car glyph
        val icon =
            carAddress?.let {
                io.github.ezn24.droidcar.cars.KnownCars
                    .carIcon(it)
            }
                ?: runCatching { makeEmblem(exitLabel("", carMake) ?: carLabel.orEmpty()) }.getOrNull()
                ?: runCatching {
                    val d = ctx.getDrawable(io.github.ezn24.droidcar.R.drawable.ic_car_filled) ?: return@runCatching null
                    val bmp = android.graphics.Bitmap.createBitmap(144, 144, android.graphics.Bitmap.Config.ARGB_8888)
                    d.setBounds(0, 0, 144, 144)
                    d.draw(android.graphics.Canvas(bmp))
                    bmp
                }.getOrNull()
        io.github.ezn24.droidcar.launcher.VirtualLauncher
            .setOemBlock(
                io.github.ezn24.droidcar.launcher.VirtualLauncher
                    .OemBlock(label, icon),
            )
    }

    /**
     * An emblem of our own for the car cell: the make's initials (or a short make whole, "BMW") in a ring on a dark
     * disc, its hue derived from the name. Not the brand's logo: those are trademarks we do not ship or redraw, and
     * Android Auto sends no picture (user request 2026-12-06). Null without a make.
     */
    internal fun makeEmblem(make: String): android.graphics.Bitmap? {
        val words = make.split(' ', '-').filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val text =
            when {
                words.size == 1 && words[0].length <= 3 -> words[0].uppercase()
                words.size >= 2 -> (words[0].take(1) + words[1].take(1)).uppercase()
                else -> words[0].take(1).uppercase()
            }
        val size = 144
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val hue = ((make.lowercase().hashCode() % 360) + 360) % 360
        val accent = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.45f, 0.95f))
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        p.shader =
            android.graphics.LinearGradient(
                0f,
                0f,
                0f,
                size.toFloat(),
                android.graphics.Color.rgb(0x3A, 0x3A, 0x3C),
                android.graphics.Color.rgb(0x1C, 0x1C, 0x1E),
                android.graphics.Shader.TileMode.CLAMP,
            )
        c.drawCircle(r, r, r - 2f, p)
        p.shader = null
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = size * 0.045f
        p.color = accent
        c.drawCircle(r, r, r - size * 0.09f, p)
        p.style = android.graphics.Paint.Style.FILL
        p.color = android.graphics.Color.WHITE
        p.typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.textSize = size *
            if (text.length == 1) {
                0.48f
            } else if (text.length == 2) {
                0.36f
            } else {
                0.28f
            }
        val maxW = size * 0.62f
        val w = p.measureText(text)
        if (w > maxW) p.textSize *= maxW / w
        val fm = p.fontMetrics
        c.drawText(text, r, r - (fm.ascent + fm.descent) / 2f, p)
        return bmp
    }

    /** The launcher's car cell: the head unit shows its own screen, the session keeps running (it returns with its AA button). */
    fun exitToCar() {
        val ch = video ?: return
        log("AA: exit to the car's own screen")
        Bg.run("aa-exit-to-car") { runCatching { ch.requestNativeFocus() } }
    }

    /** The display name, else the make; "TOYOTA" reads "Toyota" (AARE's ExitLabel, without its brand lists). */
    internal fun exitLabel(
        displayName: String,
        make: String,
    ): String? {
        val raw = displayName.trim().ifEmpty { make.trim() }.ifEmpty { return null }
        if (raw != raw.lowercase() && raw != raw.uppercase() || raw.length <= 3) return raw
        return raw.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.take(1).uppercase() + w.drop(1).lowercase() }
    }

    // ---- helpers ----

    /** Largest visible picture with a short side up to 1080 among the car's preferred H.264 configurations. */
    internal fun chooseVideo(
        configs: List<VideoConfiguration>,
        preferred: List<Int>,
    ): Int {
        val candidates = configs.indices.filter { preferred.isEmpty() || it in preferred }.ifEmpty { configs.indices.toList() }

        fun visible(i: Int) =
            resolution(configs[i].codecResolution).let { (w, h) -> (w - configs[i].widthMargin) to (h - configs[i].heightMargin) }

        fun score(i: Int): Long {
            val (w, h) = visible(i)
            val short = minOf(w, h)
            val fits = short <= 1080
            return (if (fits) 1_000_000_000L else 0L) + (if (fits) short else -short) * 100_000L + maxOf(w, h) * 10L +
                if (configs[i].frameRate == VideoFrameRateType.VIDEO_FPS_60) 1 else 0
        }
        return candidates.maxByOrNull(::score) ?: 0
    }

    internal fun resolution(r: VideoCodecResolutionType): Pair<Int, Int> =
        when (r) {
            VideoCodecResolutionType.VIDEO_800x480 -> 800 to 480
            VideoCodecResolutionType.VIDEO_1280x720 -> 1280 to 720
            VideoCodecResolutionType.VIDEO_1920x1080 -> 1920 to 1080
            VideoCodecResolutionType.VIDEO_2560x1440 -> 2560 to 1440
            VideoCodecResolutionType.VIDEO_3840x2160 -> 3840 to 2160
            VideoCodecResolutionType.VIDEO_720x1280 -> 720 to 1280
            VideoCodecResolutionType.VIDEO_1080x1920 -> 1080 to 1920
            VideoCodecResolutionType.VIDEO_1440x2560 -> 1440 to 2560
            VideoCodecResolutionType.VIDEO_2160x3840 -> 2160 to 3840
        }

    /**
     * Has Android approve DroidCar's own Wi-Fi network requests while the car's network is joined, through
     * Shizuku (`cmd wifi network-requests-set-user-approved`, as AARE does): the "connect to device" dialog
     * lands on the phone, where nobody in the driver's seat sees it, and the request then fails after 40 s
     * (Toyota RAV4, 2026-12-05). The request stays an app-only specifier network. The approval covers every
     * request of the app, so it is taken back when the join is answered (the returned handle) and noted in
     * prefs first, so a process killed mid-join has it taken back at the next wireless start. Null without
     * Shizuku or when the command fails: then Android asks as usual.
     */
    private fun approveWifiRequests(context: Context): AutoCloseable? {
        if (ShizukuGate.state(context) != ShizukuGate.State.READY) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_WIFI_APPROVED, true).commit()
        val result = runCatching { Shell.exec(wifiApprovalCommand(context, true), timeoutMs = 5_000) }.getOrNull()
        if (result == null || !result.ok || result.output.isNotBlank()) {
            // Nothing was approved (the S24 / Android 17 refuses the command with an empty stdout): nothing to take back.
            prefs.edit().remove(KEY_WIFI_APPROVED).commit()
            if (!approvalRefusedLogged) {
                approvalRefusedLogged = true
                log(
                    "AA: wireless: Shizuku could not approve the Wi-Fi request (exit ${result?.exitCode}" +
                        "${result?.output?.trim()?.take(120)?.let { " $it" }.orEmpty()}); Android asks once per car network",
                )
            }
            return null
        }
        log("AA: wireless: Wi-Fi request approved through Shizuku while joining the car's network")
        val closed =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        return AutoCloseable { if (closed.compareAndSet(false, true)) takeBackWifiApproval(context) }
    }

    @Volatile private var approvalRefusedLogged = false

    private fun takeBackWifiApproval(context: Context) {
        val result = runCatching { Shell.exec(wifiApprovalCommand(context, false), timeoutMs = 5_000) }.getOrNull()
        // A command that ran and failed means this Android has no such approval to take back; only no answer
        // (Shizuku gone) keeps the note for the next start.
        if (result != null) {
            context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_WIFI_APPROVED)
                .commit()
        } else {
            log("AA: wireless: could not take the Wi-Fi approval back, retrying at the next start")
        }
    }

    /** An approval an earlier process left on (killed mid-join); needs Shizuku, else waits for the next start. */
    private fun takeBackLeftoverWifiApproval(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_WIFI_APPROVED, false) || ShizukuGate.state(context) != ShizukuGate.State.READY) return
        log("AA: wireless: taking back a Wi-Fi approval left on by an earlier run")
        takeBackWifiApproval(context)
    }

    private fun wifiApprovalCommand(
        context: Context,
        approved: Boolean,
    ) = "cmd wifi network-requests-set-user-approved ${context.packageName} ${if (approved) "yes" else "no"}"

    /** The Wi-Fi frequencies the phone can use, for the (log-only) channel check of the version exchange. */
    private fun phoneWifiFrequencies(context: Context): Set<Int>? {
        val wifi = context.getSystemService(android.net.wifi.WifiManager::class.java) ?: return null
        return runCatching {
            WirelessBootstrap.bandFrequencies(
                band24GHz = wifi.is24GHzBandSupported(),
                band5GHz = wifi.is5GHzBandSupported(),
                band6GHz = wifi.is6GHzBandSupported(),
            )
        }.getOrNull()
    }

    private fun instanceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_INSTANCE, null)?.let { return it }
        val id =
            java.util.UUID
                .randomUUID()
                .toString()
        prefs.edit().putString(KEY_INSTANCE, id).apply()
        return id
    }

    private const val HEADROOM = 10
    private const val MIC_WATCH_MS = 400L
    private const val MIC_QUIET_MS = 2_000L
    private const val MIC_REPORT_MS = 3_000L
    private const val AUDIO_IDLE_MS = 4_000L
    private const val TAP_HELD_MS = 250L
    private const val GUIDANCE_IDLE_MS = 800L
    private const val TAP_LOG_LIMIT = 30
    private const val WIRELESS_POLL_MS = 5_000L
    private const val CAR_RESTART_MS = 4_000L
    private const val CAR_RESTART_WAIT_MS = 60_000L

    private val carWait = Object()

    @Volatile
    private var carNudged = false

    /** Sleeps up to [ms], or until [nudge] (a Bluetooth device connected). Throws InterruptedException like sleep. */
    private fun waitForCar(ms: Long) {
        val until = android.os.SystemClock.uptimeMillis() + ms
        synchronized(carWait) {
            while (!carNudged) {
                val left = until - android.os.SystemClock.uptimeMillis()
                if (left <= 0) break
                carWait.wait(left)
            }
            carNudged = false
        }
    }

    /** A Bluetooth device connected: the wireless loop looks for a head unit now instead of at its next 5 s poll. */
    fun nudge() {
        synchronized(carWait) {
            carNudged = true
            carWait.notifyAll()
        }
    }

    private const val PREFS = "android_auto"
    private const val KEY_WIFI_APPROVED = "wifi_requests_approved"
    private const val KEY_INSTANCE = "instance_id"
}
