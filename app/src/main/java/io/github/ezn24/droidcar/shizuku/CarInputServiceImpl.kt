package io.github.ezn24.droidcar.shizuku

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import java.lang.reflect.Method

/**
 * Shizuku UserService implementation: runs in the resident shell process (uid 2000) and
 * injects touch events straight into a given display by reflecting InputManager.injectInputEvent.
 *
 * The location of injectInputEvent varies by version:
 * - Android 13 and below: InputManager instance method;
 * - Android 14+: moved to the InputManagerGlobal.getInstance() singleton.
 * Some versions take a third targetDisplayId parameter (adapted by parameter type);
 * the old two-parameter signature relies on InputEvent.setDisplayId to pick the target display.
 *
 * Reflection failures (ROM hidden-API differences) are exposed through ping()/diag(); callers fall back to `input -d`.
 * (Ported from the reference project android-auto's CarInputServiceImpl)
 */
class CarInputServiceImpl(
    private val context: Context,
) : ICarInput.Stub() {
    // First member on purpose: fileLog runs from the init block below, and a property declared after it is still null
    // there (the service then died in its constructor and never connected, S24 2026-12-16)
    private val recent = ArrayDeque<String>()

    /**
     * Whether we turned the physical panel OFF. Must be restored before the service exits (stale self-reap after an APK upgrade),
     * otherwise the phone is left on a screen that is "logically awake, physically dark" (recoverable by pressing the power key twice).
     */
    @Volatile
    private var physicalScreenOff = false

    @Volatile
    private var outputRecorder: android.media.AudioRecord? = null

    @Volatile
    private var outputPipe: android.os.ParcelFileDescriptor? = null
    private var outputRate = 0

    /** restartOutputRecorder is between stopping the old recorder and handing over the new one. */
    @Volatile
    private var outputRestarting = false

    /** Shell output capture bypasses the app opt-out of normal playback capture and does not use the microphone source. */
    @SuppressLint("MissingPermission", "WrongConstant", "SoonBlockedPrivateApi", "PrivateApi")
    @Synchronized
    override fun startAudioCapture(
        sampleRate: Int,
        channels: Int,
    ): android.os.ParcelFileDescriptor? {
        stopAudioCapture()
        if (sampleRate !in listOf(44100, 48000) || channels != 2) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var reader: android.os.ParcelFileDescriptor? = null
        var writer: android.os.ParcelFileDescriptor? = null
        var recorder: android.media.AudioRecord? = null
        return try {
            // AudioRecord needs the actual shell UID attribution; the main app's package name cannot be reused.
            val shellContext =
                object : android.content.ContextWrapper(context) {
                    override fun getPackageName(): String = "com.android.shell"

                    override fun getOpPackageName(): String = "com.android.shell"

                    override fun getAttributionSource(): android.content.AttributionSource =
                        android.content.AttributionSource
                            .Builder(android.os.Process.myUid())
                            .setPackageName("com.android.shell")
                            .build()
                }
            val format =
                android.media.AudioFormat
                    .Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            val builder =
                android.media.AudioRecord
                    .Builder()
                    .setAudioSource(8)
                    .setAudioFormat(format)
            android.media.AudioRecord.Builder::class.java
                .getMethod("setContext", Context::class.java)
                .invoke(builder, shellContext)
            val minimum =
                android.media.AudioRecord.getMinBufferSize(
                    sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_STEREO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT,
                )
            recorder = builder.setBufferSizeInBytes(maxOf(minimum, 4096) * 4).build()
            check(recorder.state == android.media.AudioRecord.STATE_INITIALIZED)
            recorder.startRecording()
            check(recorder.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING)
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            reader = pipe[0]
            writer = pipe[1]
            outputRecorder = recorder
            outputPipe = writer
            outputRate = sampleRate
            val activeWriter = requireNotNull(writer)
            Thread({
                try {
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(activeWriter).use { stream ->
                        val pcm = ByteArray(4096)
                        // Follows a recorder restartOutputRecorder swaps in: the pipe to the app stays the same
                        while (outputPipe === activeWriter) {
                            val current = outputRecorder ?: break
                            val read = current.read(pcm, 0, pcm.size, android.media.AudioRecord.READ_BLOCKING)
                            if (read <= 0) {
                                if (outputPipe === activeWriter && (outputRestarting || outputRecorder !== current)) {
                                    Thread.sleep(20)
                                    continue
                                }
                                break
                            }
                            stream.write(pcm, 0, read)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("system audio pipe ended: ${error.message}")
                } finally {
                    synchronized(this) {
                        if (outputPipe === activeWriter) stopAudioCapture()
                    }
                }
            }, "shell-audio-output").apply {
                isDaemon = true
                start()
            }
            fileLog("system audio started: REMOTE_SUBMIX ${sampleRate}Hz stereo")
            reader
        } catch (error: Throwable) {
            runCatching { recorder?.release() }
            runCatching { reader?.close() }
            runCatching { writer?.close() }
            outputRecorder = null
            outputPipe = null
            fileLog("system audio unavailable: $error")
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    // ---- Car microphone injection (AudioPolicy recording injection, verified by experiments 1/2 in docs/MIC-RESEARCH.md) ----

    @Volatile
    private var micPolicy: Any? = null

    @Volatile
    private var micTrack: android.media.AudioTrack? = null
    private var micPipe: android.os.ParcelFileDescriptor? = null

    /**
     * Playback track used for injection. Built by hand with the attributes of AOSP
     * `AudioPolicy.createAudioTrackSource`, with one extra step,
     * `setContext(shell)`: when the system method builds the track its attribution uses the process opPackageName (= DroidCar's
     * package name) while the uid is shell 2000, so AudioFlinger sees a mismatched identity and refuses; observed as
     * "UnsupportedOperationException: Cannot create AudioTrack". Same pitfall as the AudioRecord in startAudioCapture,
     * which also needs setContext.
     */
    @androidx.annotation.RequiresApi(34)
    private fun injectionTrack(
        mix: Any,
        format: android.media.AudioFormat,
    ): android.media.AudioTrack {
        val registration = mix.javaClass.getMethod("getRegistration").invoke(mix) as String
        val attrs = android.media.AudioAttributes.Builder()
        // USAGE_VIRTUAL_SOURCE(15) is a @SystemApi constant: call by reflection (AOSP builds its own injection track with this usage)
        android.media.AudioAttributes.Builder::class.java
            .getMethod("setUsage", Int::class.java)
            .invoke(attrs, 15)
        val addTag = android.media.AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
        // There may be only the addr= tag: APM routes the track into the mix's submix depending on whether tags **starts with** "addr=".
        // An extra fixedVolume (used by createAudioRecordSink) once made tags "fixedVolume;addr=...",
        // the track never reached the injection device and the recording came back empty (pinned down 2026-11-17 by a
        // dumpsys audio A/B experiment).
        addTag.invoke(attrs, "addr=$registration")
        val minimum =
            android.media.AudioTrack.getMinBufferSize(
                format.sampleRate,
                format.channelMask,
                format.encoding,
            )
        return android.media.AudioTrack
            .Builder()
            .setAudioAttributes(attrs.build())
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, format.sampleRate / 5 * 2))
            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
            .setContext(shellContext())
            .build()
            .also { check(it.state == android.media.AudioTrack.STATE_INITIALIZED) { "injection track state=${it.state}" } }
    }

    private var micLooperThread: android.os.HandlerThread? = null

    private fun micLooper(): android.os.Looper {
        val existing = micLooperThread
        if (existing != null && existing.isAlive) return existing.looper
        return android.os
            .HandlerThread("shell-mic-policy")
            .also {
                it.start()
                micLooperThread = it
            }.looper
    }

    /** AudioPolicy needs the shell UID attribution (the main app's package name cannot be reused). */
    private fun shellContext(): Context =
        object : android.content.ContextWrapper(context) {
            override fun getPackageName(): String = "com.android.shell"

            override fun getOpPackageName(): String = "com.android.shell"

            override fun getAttributionSource(): android.content.AttributionSource =
                android.content.AttributionSource
                    .Builder(android.os.Process.myUid())
                    .setPackageName("com.android.shell")
                    .build()
        }

    @Synchronized
    override fun startMicInjection(sampleRate: Int): android.os.ParcelFileDescriptor? {
        stopMicInjection()
        if (sampleRate !in 8_000..48_000) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var policy: Any? = null
        var track: android.media.AudioTrack? = null
        val audioManager = context.getSystemService(android.media.AudioManager::class.java)
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        return try {
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            // MIX_ROLE_INJECTOR=1: this mix "injects into recordings" rather than "captures playback"
            runCatching { ruleBuilderClass.getMethod("setTargetMixRole", Int::class.java).invoke(ruleBuilder, 1) }
            val setPreset =
                android.media.AudioAttributes.Builder::class.java.getMethod("setCapturePreset", Int::class.java)
            val addRule =
                ruleBuilderClass.getMethod("addRule", android.media.AudioAttributes::class.java, Int::class.java)
            // HOTWORD is excluded: the hotword goes through SoundTrigger/DSP and cannot be injected into (experiment 2)
            for (preset in MIC_INJECT_PRESETS) {
                val attrs = android.media.AudioAttributes.Builder()
                setPreset.invoke(attrs, preset)
                addRule.invoke(ruleBuilder, attrs.build(), 2) // RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET
            }
            val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)
            val format =
                android.media.AudioFormat
                    .Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder =
                mixBuilderClass
                    .getConstructor(Class.forName("android.media.audiopolicy.AudioMixingRule"))
                    .newInstance(rule)
            mixBuilderClass.getMethod("setFormat", android.media.AudioFormat::class.java).invoke(mixBuilder, format)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.java).invoke(mixBuilder, 2) // ROUTE_FLAG_LOOP_BACK
            val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)
            val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(shellContext())
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
            // The UserService binder thread has no Looper (the standalone app_process experiment calls prepareMainLooper):
            // AudioPolicy status callbacks need a Looper, so give it a dedicated thread
            policyBuilderClass.getMethod("setLooper", android.os.Looper::class.java).invoke(policyBuilder, micLooper())
            policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)
            val registered =
                android.media.AudioManager::class.java
                    .getMethod("registerAudioPolicy", policyClass)
                    .invoke(audioManager, policy) as Int
            check(registered == 0) { "registerAudioPolicy=$registered" }
            track =
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    injectionTrack(mix, format)
                } else {
                    // Android 12/13 has no AudioTrack.Builder.setContext: only the system method is usable (it may be
                    // refused over identity)
                    policyClass.getMethod("createAudioTrackSource", mixClass).invoke(policy, mix) as android.media.AudioTrack
                }
            track.play()
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            micPolicy = policy
            micTrack = track
            micPipe = pipe[0]
            val activeTrack: android.media.AudioTrack = track
            val reader = pipe[0]
            Thread({
                try {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(reader).use { input ->
                        val pcm = ByteArray(4096)
                        while (micTrack === activeTrack) {
                            val read = input.read(pcm)
                            if (read <= 0) break
                            activeTrack.write(pcm, 0, read and 1.inv(), android.media.AudioTrack.WRITE_BLOCKING)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("mic injection pipe ended: ${error.message}")
                } finally {
                    // App closed the pipe / app process died: unregister at once and hand the real microphone back to other apps
                    synchronized(this) {
                        if (micTrack === activeTrack) stopMicInjection()
                    }
                }
            }, "shell-mic-inject").apply {
                isDaemon = true
                start()
            }
            fileLog("mic injection started: ${sampleRate}Hz mono")
            pipe[1]
        } catch (error: Throwable) {
            var root: Throwable = error
            while (root.cause != null && root.cause !== root) root = root.cause!!
            fileLog("mic injection failed: ${root.javaClass.name}: ${root.message}")
            runCatching { track?.release() }
            policy?.let { p ->
                runCatching {
                    android.media.AudioManager::class.java
                        .getMethod("unregisterAudioPolicy", policyClass)
                        .invoke(audioManager, p)
                }
            }
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Synchronized
    override fun stopMicInjection() {
        val track = micTrack
        val policy = micPolicy
        micTrack = null
        micPolicy = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        runCatching { micPipe?.close() }
        micPipe = null
        if (policy != null) {
            runCatching {
                val audioManager = context.getSystemService(android.media.AudioManager::class.java)
                android.media.AudioManager::class.java
                    .getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"))
                    .invoke(audioManager, policy)
            }
            fileLog("mic injection stopped")
        }
    }

    // ---- Call audio (VoIP far-end voice) to the car ----

    @Volatile
    private var callPolicy: Any? = null

    @Volatile
    private var callRecord: android.media.AudioRecord? = null

    /**
     * Loopback capture of `USAGE_VOICE_COMMUNICATION` playback (WhatsApp's far-end voice, measured 2026-11-21): the mix takes
     * the voice off the phone speaker and hands it to us as PCM through the returned pipe. Needs
     * CAPTURE_VOICE_COMMUNICATION_OUTPUT + MODIFY_AUDIO_ROUTING (shell holds both). The record sink is built by hand like
     * [injectionTrack] (setContext(shell)), with attributes from AOSP `AudioPolicy.createAudioRecordSink`.
     */
    @SuppressLint("MissingPermission", "WrongConstant")
    @Synchronized
    override fun startCallCapture(sampleRate: Int): android.os.ParcelFileDescriptor? {
        stopCallCapture()
        if (sampleRate !in 8_000..48_000 || android.os.Build.VERSION.SDK_INT < 34) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var policy: Any? = null
        var record: android.media.AudioRecord? = null
        val audioManager = context.getSystemService(android.media.AudioManager::class.java)
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        return try {
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            val attrs =
                android.media.AudioAttributes
                    .Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .build()
            ruleBuilderClass
                .getMethod("addRule", android.media.AudioAttributes::class.java, Int::class.java)
                .invoke(ruleBuilder, attrs, 1) // RULE_MATCH_ATTRIBUTE_USAGE
            // Without it APM refuses to route VOICE_COMMUNICATION into a mix
            ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", Boolean::class.java).invoke(ruleBuilder, true)
            val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)
            val mixFormat =
                android.media.AudioFormat
                    .Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder =
                mixBuilderClass
                    .getConstructor(Class.forName("android.media.audiopolicy.AudioMixingRule"))
                    .newInstance(rule)
            mixBuilderClass.getMethod("setFormat", android.media.AudioFormat::class.java).invoke(mixBuilder, mixFormat)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.java).invoke(mixBuilder, 2) // ROUTE_FLAG_LOOP_BACK
            val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)
            val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(shellContext())
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
            policyBuilderClass.getMethod("setLooper", android.os.Looper::class.java).invoke(policyBuilder, micLooper())
            policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)
            val registered =
                android.media.AudioManager::class.java
                    .getMethod("registerAudioPolicy", policyClass)
                    .invoke(audioManager, policy) as Int
            check(registered == 0) { "registerAudioPolicy=$registered" }
            val registration = mix.javaClass.getMethod("getRegistration").invoke(mix) as String
            val recordAttrs = android.media.AudioAttributes.Builder()
            android.media.AudioAttributes.Builder::class.java
                .getMethod("setInternalCapturePreset", Int::class.java)
                .invoke(recordAttrs, android.media.MediaRecorder.AudioSource.REMOTE_SUBMIX)
            android.media.AudioAttributes.Builder::class.java
                .getMethod("addTag", String::class.java)
                .invoke(recordAttrs, "addr=$registration")
            val recordFormat =
                android.media.AudioFormat
                    .Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_IN_MONO)
                    .build()
            val builder = android.media.AudioRecord.Builder()
            android.media.AudioRecord.Builder::class.java
                .getMethod("setAudioAttributes", android.media.AudioAttributes::class.java)
                .invoke(builder, recordAttrs.build())
            builder.setAudioFormat(recordFormat)
            android.media.AudioRecord.Builder::class.java
                .getMethod("setContext", Context::class.java)
                .invoke(builder, shellContext())
            val minimum =
                android.media.AudioRecord.getMinBufferSize(
                    sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT,
                )
            record = builder.setBufferSizeInBytes(maxOf(minimum, 2048) * 2).build()
            check(record.state == android.media.AudioRecord.STATE_INITIALIZED) { "record sink not initialized" }
            record.startRecording()
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            callPolicy = policy
            callRecord = record
            val activeRecord: android.media.AudioRecord = record
            val writer = pipe[1]
            Thread({
                try {
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(writer).use { output ->
                        // 10ms chunks keep the call path short
                        val pcm = ByteArray(sampleRate / 100 * 2)
                        while (callRecord === activeRecord) {
                            val read = activeRecord.read(pcm, 0, pcm.size)
                            if (read < 0) break
                            if (read > 0) output.write(pcm, 0, read)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("call capture pipe ended: ${error.message}")
                } finally {
                    // App closed the pipe / died: give the voice back to the phone speaker at once
                    synchronized(this) {
                        if (callRecord === activeRecord) stopCallCapture()
                    }
                }
            }, "shell-call-capture").apply {
                isDaemon = true
                start()
            }
            fileLog("call capture started: ${sampleRate}Hz mono")
            pipe[0]
        } catch (error: Throwable) {
            var root: Throwable = error
            while (root.cause != null && root.cause !== root) root = root.cause!!
            fileLog("call capture failed: ${root.javaClass.name}: ${root.message}")
            runCatching { record?.release() }
            policy?.let { p ->
                runCatching {
                    android.media.AudioManager::class.java
                        .getMethod("unregisterAudioPolicy", policyClass)
                        .invoke(audioManager, p)
                }
            }
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    // ---- Phone (PSTN) calls: the modem's audio, not an app's ----
    //
    // Android 12+ lets a holder of CALL_AUDIO_INTERCEPTION (shell has it) read the far end from the telephony RX device and
    // write the near end to the telephony TX device. AudioManager.getCallDownlinkExtractionAudioRecord / getCallUplink-
    // InjectionAudioTrack build exactly these two, but with this process's own package, which does not belong to the shell
    // uid; so they are built here with the shell context, like the other captures.

    /** A cellular / Wi-Fi-calling call in the phone app (MODE_IN_CALL); VoIP apps use MODE_IN_COMMUNICATION. */
    private val callQuietLock = Any()

    /**
     * Silences the phone's own output of a cellular call ([io.github.ezn24.droidcar.audio.CallQuiet.earpieceKey] and the
     * lowest call volume) or gives it back. The file holds the volume to restore and outlives a killed service, so the
     * next one gives the sound back.
     */
    private fun quietPhoneCall(on: Boolean) {
        val before =
            runCatching {
                CALL_QUIET_FILE
                    .readText()
                    .trim()
                    .toInt()
            }.getOrNull()
        if (on == (before != null)) return
        val stream = android.media.AudioManager.STREAM_VOICE_CALL
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val qualcomm = android.os.Build.SOC_MANUFACTURER == "QTI" || android.os.Build.HARDWARE == "qcom"
        val key =
            io.github.ezn24.droidcar.audio.CallQuiet
                .earpieceKey(android.os.Build.MANUFACTURER, qualcomm, on)
        val lowest = audio.getStreamMinVolume(stream)
        val identity = android.os.Binder.clearCallingIdentity()
        try {
            if (on) CALL_QUIET_FILE.writeText(audio.getStreamVolume(stream).toString())
            key?.let { audio.setParameters(it) }
            // The user's own change during the call stays
            val volume = if (on) lowest else before?.takeIf { audio.getStreamVolume(stream) <= lowest }
            volume?.let { setCallVolume(it) }
            if (!on) CALL_QUIET_FILE.delete()
            fileLog(
                "phone call output ${if (on) "off, the car plays it" else "back on the phone"} " +
                    "(${key ?: "no switch known for this phone"}, call volume ${audio.getStreamVolume(stream)}, lowest $lowest)",
            )
        } catch (error: Throwable) {
            fileLog("phone call output off=$on failed: ${rootMessage(error)}")
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    /** By command: AudioManager would name our own package, which does not belong to the shell uid. */
    private fun setCallVolume(index: Int) {
        ProcessBuilder(
            "cmd",
            "audio",
            "set-volume",
            android.media.AudioManager.STREAM_VOICE_CALL
                .toString(),
            index.toString(),
        ).redirectErrorStream(true)
            .start()
            .apply {
                inputStream.bufferedReader().use { it.readText() }
                waitFor()
            }
    }

    private fun inPhoneCall(): Boolean =
        android.os.Build.VERSION.SDK_INT >= 34 &&
            context.getSystemService(android.media.AudioManager::class.java).mode == android.media.AudioManager.MODE_IN_CALL

    private fun monoPcm(
        sampleRate: Int,
        mask: Int,
    ) = android.media.AudioFormat
        .Builder()
        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(sampleRate)
        .setChannelMask(mask)
        .build()

    private fun rootMessage(error: Throwable): String {
        var root: Throwable = error
        while (root.cause != null && root.cause !== root) root = root.cause!!
        return "${root.javaClass.name}: ${root.message}"
    }

    @SuppressLint("MissingPermission", "WrongConstant", "NewApi")
    @Synchronized
    override fun startPhoneCallDownlink(sampleRate: Int): android.os.ParcelFileDescriptor? {
        stopCallCapture()
        if (sampleRate !in 8_000..48_000 || !inPhoneCall()) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var record: android.media.AudioRecord? = null
        return try {
            val attrs = android.media.AudioAttributes.Builder()
            android.media.AudioAttributes.Builder::class.java
                .getMethod("setInternalCapturePreset", Int::class.java)
                .invoke(attrs, android.media.MediaRecorder.AudioSource.VOICE_DOWNLINK)
            val builder = android.media.AudioRecord.Builder()
            val type = android.media.AudioRecord.Builder::class.java
            type.getMethod("setAudioAttributes", android.media.AudioAttributes::class.java).invoke(builder, attrs.build())
            type.getMethod("setCallRedirectionMode", Int::class.java).invoke(builder, CALL_REDIRECT_PSTN)
            type.getMethod("setContext", Context::class.java).invoke(builder, shellContext())
            builder.setAudioFormat(monoPcm(sampleRate, android.media.AudioFormat.CHANNEL_IN_MONO))
            record = builder.build()
            check(record.state == android.media.AudioRecord.STATE_INITIALIZED) { "downlink record not initialized" }
            record.startRecording()
            check(record.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING) { "downlink record did not start" }
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            callRecord = record
            val activeRecord: android.media.AudioRecord = record
            val writer = pipe[1]
            Thread({
                var peak = 0
                var bytes = 0L
                val quiet =
                    io.github.ezn24.droidcar.audio
                        .CallQuiet()
                try {
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(writer).use { output ->
                        val pcm = ByteArray(sampleRate / 100 * 2)
                        while (callRecord === activeRecord) {
                            val read = activeRecord.read(pcm, 0, pcm.size)
                            if (read < 0) break
                            val sound = (0 until read).any { pcm[it].toInt() != 0 }
                            val step = quiet.next(sound, android.os.SystemClock.uptimeMillis())
                            if (step != io.github.ezn24.droidcar.audio.CallQuiet.Step.NONE) {
                                // Not after the call was taken back: stopCallCapture gives the phone its sound first
                                synchronized(callQuietLock) {
                                    if (callRecord === activeRecord) {
                                        quietPhoneCall(step == io.github.ezn24.droidcar.audio.CallQuiet.Step.MUTE)
                                    }
                                }
                            }
                            for (i in 0 until read - 1 step 2) {
                                peak = maxOf(peak, kotlin.math.abs((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)))
                            }
                            bytes += read
                            if (read > 0) output.write(pcm, 0, read)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("phone call downlink pipe ended: ${error.message}")
                } finally {
                    fileLog("phone call downlink: $bytes B, peak=$peak (0 = the phone gives no call audio)")
                    synchronized(this) {
                        if (callRecord === activeRecord) stopCallCapture()
                    }
                }
            }, "shell-phone-call-rx").apply {
                isDaemon = true
                start()
            }
            fileLog("phone call downlink started: ${sampleRate}Hz device=${record.routedDevice?.type}")
            pipe[0]
        } catch (error: Throwable) {
            fileLog("phone call downlink failed: ${rootMessage(error)}")
            runCatching { record?.release() }
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @SuppressLint("MissingPermission", "WrongConstant", "NewApi")
    @Synchronized
    override fun startPhoneCallUplink(sampleRate: Int): android.os.ParcelFileDescriptor? {
        stopMicInjection()
        if (sampleRate !in 8_000..48_000 || !inPhoneCall()) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var track: android.media.AudioTrack? = null
        return try {
            val attrs =
                android.media.AudioAttributes
                    .Builder()
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
            android.media.AudioAttributes.Builder::class.java
                .getMethod("setSystemUsage", Int::class.java)
                .invoke(attrs, USAGE_CALL_ASSISTANT)
            val builder = android.media.AudioTrack.Builder()
            android.media.AudioTrack.Builder::class.java
                .getMethod("setCallRedirectionMode", Int::class.java)
                .invoke(builder, CALL_REDIRECT_PSTN)
            builder
                .setContext(shellContext())
                .setAudioAttributes(attrs.build())
                .setAudioFormat(monoPcm(sampleRate, android.media.AudioFormat.CHANNEL_OUT_MONO))
            track = builder.build()
            check(track.state == android.media.AudioTrack.STATE_INITIALIZED) { "uplink track not initialized" }
            track.play()
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            micTrack = track
            micPipe = pipe[0]
            val activeTrack: android.media.AudioTrack = track
            val reader = pipe[0]
            val audioManager = context.getSystemService(android.media.AudioManager::class.java)
            Thread({
                try {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(reader).use { input ->
                        val pcm = ByteArray(sampleRate / 50 * 2)
                        while (micTrack === activeTrack) {
                            val read = input.read(pcm)
                            if (read <= 0) break
                            // The call's mute button acts on the phone's microphone, which this bypasses
                            if (audioManager.isMicrophoneMute) pcm.fill(0)
                            activeTrack.write(pcm, 0, read and 1.inv(), android.media.AudioTrack.WRITE_BLOCKING)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("phone call uplink pipe ended: ${error.message}")
                } finally {
                    synchronized(this) {
                        if (micTrack === activeTrack) stopMicInjection()
                    }
                }
            }, "shell-phone-call-tx").apply {
                isDaemon = true
                start()
            }
            fileLog("phone call uplink started: ${sampleRate}Hz device=${track.routedDevice?.type}")
            pipe[1]
        } catch (error: Throwable) {
            fileLog("phone call uplink failed: ${rootMessage(error)}")
            runCatching { track?.release() }
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Synchronized
    override fun stopCallCapture() {
        val record = callRecord
        val policy = callPolicy
        synchronized(callQuietLock) {
            callRecord = null
            quietPhoneCall(false)
        }
        callPolicy = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        if (policy != null) {
            runCatching {
                val audioManager = context.getSystemService(android.media.AudioManager::class.java)
                android.media.AudioManager::class.java
                    .getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"))
                    .invoke(audioManager, policy)
            }
            fileLog("call capture stopped")
        }
    }

    private class VoiceSink(
        @Volatile var usages: List<Int>,
        val label: String,
    ) {
        /** Match these apps instead of [usages]. */
        @Volatile var uids: IntArray = IntArray(0)

        var policy: Any? = null

        @Volatile var record: android.media.AudioRecord? = null
    }

    /** Assistant speech that One UI put into the navigation loopback, on its way to the running assistant loopback. */
    @Volatile private var assistantBridge: io.github.ezn24.droidcar.audio.PcmBridge? = null

    private fun whoSpeaks(): io.github.ezn24.droidcar.audio.SpeechSorter.Playing {
        val usages =
            runCatching {
                context
                    .getSystemService(android.media.AudioManager::class.java)
                    .activePlaybackConfigurations
                    .map { it.audioAttributes.usage }
            }.getOrDefault(emptyList())
        return when {
            android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE in usages -> {
                io.github.ezn24.droidcar.audio.SpeechSorter.Playing.NAVIGATION
            }

            android.media.AudioAttributes.USAGE_ASSISTANT in usages -> {
                io.github.ezn24.droidcar.audio.SpeechSorter.Playing.ASSISTANT
            }

            else -> {
                io.github.ezn24.droidcar.audio.SpeechSorter.Playing.NEITHER
            }
        }
    }

    private val guidance = VoiceSink(listOf(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE), "guidance")
    private val assistant = VoiceSink(listOf(android.media.AudioAttributes.USAGE_ASSISTANT), "assistant")
    private val navApps = VoiceSink(emptyList(), "navigation app")

    /** Sound of [navApps] on its way into the running navigation loopback. */
    @Volatile private var navAppBridge: io.github.ezn24.droidcar.audio.PcmBridge? = null

    override fun setNavigationApps(uids: IntArray) {
        navApps.uids = uids
    }

    /** One audio mix cannot match a usage or an app, so the apps have a loopback of their own that is mixed in. */
    private fun startNavApps(sampleRate: Int) {
        if (navApps.uids.isEmpty()) return
        val pipe = startLoopback(navApps, sampleRate, 1) ?: return
        val bridge =
            io.github.ezn24.droidcar.audio
                .PcmBridge(sampleRate)
        navAppBridge = bridge
        Thread({
            try {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                    val pcm = ByteArray(sampleRate / 50 * 2)
                    while (io.github.ezn24.droidcar.audio
                            .readPcmFrame(input, pcm) >= 0
                    ) {
                        bridge.put(pcm, pcm.size, sampleRate, 1)
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (navAppBridge === bridge) navAppBridge = null
            }
        }, "shell-nav-app-mix").apply {
            isDaemon = true
            start()
        }
    }

    private val ringtone =
        VoiceSink(
            listOf(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE, android.media.AudioAttributes.USAGE_ALARM),
            "ringtone",
        )

    override fun startRingtoneCapture(
        sampleRate: Int,
        channels: Int,
    ) = startLoopback(ringtone, sampleRate, channels)

    override fun stopRingtoneCapture() = stopLoopback(ringtone)

    override fun setNotificationsWithGuidance(enabled: Boolean) {
        val voice = android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        guidance.usages =
            if (enabled) {
                listOf(
                    voice,
                    android.media.AudioAttributes.USAGE_NOTIFICATION,
                    android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT,
                )
            } else {
                listOf(voice)
            }
    }

    override fun startGuidanceCapture(
        sampleRate: Int,
        channels: Int,
    ): android.os.ParcelFileDescriptor? {
        val pipe = startLoopback(guidance, sampleRate, channels) ?: return null
        startNavApps(sampleRate)
        return pipe
    }

    override fun stopGuidanceCapture() = stopLoopback(guidance)

    override fun startAssistantCapture(sampleRate: Int) = startLoopback(assistant, sampleRate, 1)

    override fun stopAssistantCapture() = stopLoopback(assistant)

    override fun heldDisplays(): IntArray = synchronized(virtualDisplays) { virtualDisplays.keys.toIntArray() }

    @SuppressLint("MissingPermission", "WrongConstant")
    @Synchronized
    private fun startLoopback(
        sink: VoiceSink,
        sampleRate: Int,
        channels: Int,
    ): android.os.ParcelFileDescriptor? {
        stopLoopback(sink)
        if (sampleRate !in 8_000..48_000 || channels !in 1..2) return null
        val identity = android.os.Binder.clearCallingIdentity()
        var policy: Any? = null
        var record: android.media.AudioRecord? = null
        val audioManager = context.getSystemService(android.media.AudioManager::class.java)
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val outMask = if (channels == 2) android.media.AudioFormat.CHANNEL_OUT_STEREO else android.media.AudioFormat.CHANNEL_OUT_MONO
        val inMask = if (channels == 2) android.media.AudioFormat.CHANNEL_IN_STEREO else android.media.AudioFormat.CHANNEL_IN_MONO
        return try {
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            for (usage in sink.usages) {
                val attrs =
                    android.media.AudioAttributes
                        .Builder()
                        .setUsage(usage)
                        .build()
                ruleBuilderClass
                    .getMethod("addRule", android.media.AudioAttributes::class.java, Int::class.java)
                    .invoke(ruleBuilder, attrs, 1) // RULE_MATCH_ATTRIBUTE_USAGE
            }
            for (uid in sink.uids) {
                ruleBuilderClass
                    .getMethod("addMixRule", Int::class.java, Any::class.java)
                    .invoke(ruleBuilder, 4, uid) // RULE_MATCH_UID
            }
            val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)
            val mixFormat =
                android.media.AudioFormat
                    .Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(outMask)
                    .build()
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder =
                mixBuilderClass
                    .getConstructor(Class.forName("android.media.audiopolicy.AudioMixingRule"))
                    .newInstance(rule)
            mixBuilderClass.getMethod("setFormat", android.media.AudioFormat::class.java).invoke(mixBuilder, mixFormat)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.java).invoke(mixBuilder, 2) // ROUTE_FLAG_LOOP_BACK
            val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)
            val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(shellContext())
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
            policyBuilderClass.getMethod("setLooper", android.os.Looper::class.java).invoke(policyBuilder, micLooper())
            policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)
            val registered =
                android.media.AudioManager::class.java
                    .getMethod("registerAudioPolicy", policyClass)
                    .invoke(audioManager, policy) as Int
            check(registered == 0) { "registerAudioPolicy=$registered" }
            val registration = mix.javaClass.getMethod("getRegistration").invoke(mix) as String
            val recordAttrs = android.media.AudioAttributes.Builder()
            android.media.AudioAttributes.Builder::class.java
                .getMethod("setInternalCapturePreset", Int::class.java)
                .invoke(recordAttrs, android.media.MediaRecorder.AudioSource.REMOTE_SUBMIX)
            android.media.AudioAttributes.Builder::class.java
                .getMethod("addTag", String::class.java)
                .invoke(recordAttrs, "addr=$registration")
            val recordFormat =
                android.media.AudioFormat
                    .Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(inMask)
                    .build()
            val builder = android.media.AudioRecord.Builder()
            android.media.AudioRecord.Builder::class.java
                .getMethod("setAudioAttributes", android.media.AudioAttributes::class.java)
                .invoke(builder, recordAttrs.build())
            builder.setAudioFormat(recordFormat)
            android.media.AudioRecord.Builder::class.java
                .getMethod("setContext", Context::class.java)
                .invoke(builder, shellContext())
            val minimum = android.media.AudioRecord.getMinBufferSize(sampleRate, inMask, android.media.AudioFormat.ENCODING_PCM_16BIT)
            record = builder.setBufferSizeInBytes(maxOf(minimum, 4096) * 2).build()
            check(record.state == android.media.AudioRecord.STATE_INITIALIZED) { "record sink not initialized" }
            record.startRecording()
            check(record.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING)
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            sink.policy = policy
            sink.record = record
            val activeRecord: android.media.AudioRecord = record
            val incoming =
                if (sink === assistant) {
                    io.github.ezn24.droidcar.audio
                        .PcmBridge(sampleRate)
                } else {
                    null
                }
            if (incoming != null) assistantBridge = incoming
            val sorter =
                if (sink === guidance) {
                    io.github.ezn24.droidcar.audio
                        .SpeechSorter()
                } else {
                    null
                }
            val writer = pipe[1]
            Thread({
                try {
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(writer).use { output ->
                        val pcm = ByteArray(sampleRate / 50 * 2 * channels)
                        var diverted = false
                        while (sink.record === activeRecord) {
                            val read = activeRecord.read(pcm, 0, pcm.size)
                            if (read < 0) break
                            incoming?.mixInto(pcm, read)
                            // Without an assistant loopback to take it, it stays a prompt: heard is better than lost
                            val bridge = if (sorter != null) assistantBridge else null
                            if (sorter != null) {
                                val voice = (0 until read).any { pcm[it].toInt() != 0 }
                                val reply = sorter.isAssistant(voice, android.os.SystemClock.uptimeMillis(), ::whoSpeaks)
                                if (reply && bridge != null) {
                                    bridge.put(pcm, read, sampleRate, channels)
                                    pcm.fill(0)
                                    if (!diverted) fileLog("assistant speech arrived in the navigation loopback -> assistant loopback")
                                    diverted = true
                                }
                            }
                            // After the sorter: this is never the assistant
                            if (sink === guidance) navAppBridge?.mixInto(pcm, read, channels)
                            if (read > 0) output.write(pcm, 0, read)
                        }
                    }
                } catch (error: Exception) {
                    fileLog("${sink.label} capture pipe ended: ${error.message}")
                } finally {
                    // App closed the pipe / died: the directions go back to the phone (and the system capture) at once
                    synchronized(this) {
                        if (sink.record === activeRecord) stopLoopback(sink)
                    }
                }
            }, "shell-${sink.label}-capture").apply {
                isDaemon = true
                start()
            }
            fileLog("${sink.label} capture started: ${sampleRate}Hz ${channels}ch")
            pipe[0]
        } catch (error: Throwable) {
            var root: Throwable = error
            while (root.cause != null && root.cause !== root) root = root.cause!!
            fileLog("${sink.label} capture failed: ${root.javaClass.name}: ${root.message}")
            runCatching { record?.release() }
            policy?.let { p ->
                runCatching {
                    android.media.AudioManager::class.java
                        .getMethod("unregisterAudioPolicy", policyClass)
                        .invoke(audioManager, p)
                }
            }
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Synchronized
    private fun stopLoopback(sink: VoiceSink) {
        val record = sink.record
        val policy = sink.policy
        sink.record = null
        sink.policy = null
        if (sink === assistant) assistantBridge = null
        if (sink === guidance) stopLoopback(navApps)
        runCatching { record?.stop() }
        runCatching { record?.release() }
        if (policy != null) {
            runCatching {
                val audioManager = context.getSystemService(android.media.AudioManager::class.java)
                android.media.AudioManager::class.java
                    .getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"))
                    .invoke(audioManager, policy)
            }
            fileLog("${sink.label} capture stopped")
        }
    }

    /**
     * Opens a TCP connection to the car on [networkHandle] as shell. A VPN without bypass makes netd refuse an app's
     * socket bind to another network (EPERM); a uid with netd's system permission may still bind, and its socket is
     * then protected from the VPN. Whether shell has that permission on a given ROM is not known (unverified on the S24):
     * a refusal here throws the same EPERM and the caller reports the VPN as before. The descriptor is a dup: the
     * Java socket is closed here, the connection stays open in the caller.
     */
    override fun connectTcpOnNetwork(
        networkHandle: Long,
        host: String,
        port: Int,
        timeoutMs: Int,
    ): android.os.ParcelFileDescriptor? {
        val identity = android.os.Binder.clearCallingIdentity()
        return try {
            val network = android.net.Network.fromNetworkHandle(networkHandle)
            val address = java.net.InetAddress.getByName(host) // literal address from the car, no DNS
            network.socketFactory.createSocket().use { socket ->
                socket.tcpNoDelay = true
                runCatching { socket.sendBufferSize = 512 * 1024 }
                runCatching { socket.receiveBufferSize = 256 * 1024 }
                socket.connect(java.net.InetSocketAddress(address, port), timeoutMs.coerceIn(1_000, 30_000))
                fileLog("tcp on network $networkHandle to port $port connected")
                // API 29+ (minSdk 31): a dup of the socket's descriptor, which survives closing the socket
                android.os.ParcelFileDescriptor.fromSocket(socket)
            }
        } catch (t: Throwable) {
            fileLog("tcp on network $networkHandle failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    // ---- Who is recording: trigger source for automatic car-microphone switching ----

    private val activeRecorders = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    @Volatile
    private var recorderWatchStarted = false

    /**
     * Answer / end a call through ITelecomService with the shell's identity (TelecomManager would attribute the call to
     * DroidCar's package name, which does not match uid 2000). Signatures differ between releases, so the methods are
     * looked up by name and called with the calling package as the first String argument.
     */
    override fun callControl(action: Int): Int {
        val name =
            when (action) {
                1 -> "acceptRingingCall"
                2 -> "endCall"
                else -> return 0
            }
        val identity = android.os.Binder.clearCallingIdentity()
        return try {
            val binder =
                Class
                    .forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "telecom") as android.os.IBinder
            val telecom =
                Class
                    .forName("com.android.internal.telecom.ITelecomService\$Stub")
                    .getMethod("asInterface", android.os.IBinder::class.java)
                    .invoke(null, binder)
            val method =
                telecom.javaClass.methods
                    .filter { it.name == name }
                    .minByOrNull { it.parameterTypes.size }
                    ?: return 0
            val args =
                method.parameterTypes
                    .map { type ->
                        when (type) {
                            String::class.java -> "com.android.shell"
                            Int::class.javaPrimitiveType -> 0
                            Boolean::class.javaPrimitiveType -> false
                            else -> null
                        }
                    }.toTypedArray()
            val result = method.invoke(telecom, *args)
            fileLog("callControl $name -> $result")
            if (result == false) 0 else 1
        } catch (t: Throwable) {
            fileLog("callControl $name failed: $t")
            0
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    override fun removeTasks(taskIds: IntArray): Int {
        val atm =
            runCatching {
                Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
            }.getOrElse {
                fileLog("removeTasks: ActivityTaskManager lookup failed $it")
                return 0
            } ?: return 0
        val remove = runCatching { atm.javaClass.getMethod("removeTask", Int::class.javaPrimitiveType) }.getOrNull() ?: return 0
        return taskIds.count { id ->
            runCatching { remove.invoke(atm, id) as? Boolean == true }
                .onFailure { fileLog("removeTasks: #$id failed ${it.cause ?: it}") }
                .getOrDefault(false)
        }
    }

    override fun taskCountOnDisplay(displayId: Int): Int =
        try {
            rootTasksOn(displayId).sumOf { info ->
                val ids = info?.javaClass?.getField("childTaskIds")?.get(info) as? IntArray
                ids?.size ?: 1
            }
        } catch (t: Throwable) {
            fileLog("taskCountOnDisplay failed: ${t.cause ?: t}")
            -1
        }

    override fun visibleTaskCountOnDisplay(displayId: Int): Int =
        try {
            rootTasksOn(displayId).count { info -> info?.javaClass?.getField("visible")?.getBoolean(info) == true }
        } catch (t: Throwable) {
            fileLog("visibleTaskCountOnDisplay failed: ${t.cause ?: t}")
            -1
        }

    override fun setPhoneClipboard(
        label: String?,
        text: String?,
    ): Boolean =
        try {
            val binder =
                Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "clipboard")
            val cb =
                Class
                    .forName("android.content.IClipboard\$Stub")
                    .getMethod("asInterface", android.os.IBinder::class.java)
                    .invoke(null, binder)
            val clip = android.content.ClipData.newPlainText(label ?: "", text ?: "")
            // The signature grew over releases: (clip, pkg, userId) -> (+ attributionTag) -> (+ deviceId). Fill by type:
            // the first String is the calling package, other Strings null, the first int the user, the next the device (0 = default).
            val m =
                cb.javaClass.methods
                    .filter { it.name == "setPrimaryClip" }
                    .maxByOrNull { it.parameterTypes.size }
                    ?: error("no setPrimaryClip")
            var strings = 0
            var ints = 0
            val args =
                m.parameterTypes.map { t ->
                    when (t) {
                        android.content.ClipData::class.java -> clip
                        String::class.java -> if (strings++ == 0) "com.android.shell" else null
                        Int::class.javaPrimitiveType -> if (ints++ == 0) android.os.Process.myUid() / 100_000 else 0
                        else -> null
                    }
                }
            m.invoke(cb, *args.toTypedArray())
            true
        } catch (t: Throwable) {
            fileLog("setPhoneClipboard failed: ${t.cause ?: t}")
            false
        }

    private fun rootTasksOn(displayId: Int): List<*> {
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        return atm.javaClass
            .getMethod("getAllRootTaskInfosOnDisplay", Int::class.javaPrimitiveType)
            .invoke(atm, displayId) as List<*>
    }

    override fun forgetBond(address: String): String = discoverable.forgetBond(address)

    override fun setSlowDisplayRefreshRate(hz: Float) {
        VirtualDeviceSession.slowRefreshRate = hz.coerceIn(15f, 60f)
    }

    override fun recorderRoutes(): String =
        try {
            // getClientPackageName is @hide; real names need MODIFY_AUDIO_ROUTING, which shell holds
            val nameOf = android.media.AudioRecordingConfiguration::class.java.getMethod("getClientPackageName")
            shellContext()
                .getSystemService(android.media.AudioManager::class.java)
                .activeRecordingConfigurations
                .joinToString { "${nameOf.invoke(it)} source=${it.clientAudioSource} device=${it.audioDevice?.type ?: "?"}" }
        } catch (t: Throwable) {
            "unknown (${t.javaClass.simpleName})"
        }

    override fun activeMicApps(): String {
        if (!recorderWatchStarted) startRecorderWatch()
        return activeRecorders.keys.joinToString(",")
    }

    /**
     * Built once: ringingApps is polled every 400 ms for the whole session and used to create a shell context, look up
     * the audio manager and two reflected methods on every call.
     */
    private val ringerProbe by lazy {
        val context = shellContext()
        val cls = android.media.AudioPlaybackConfiguration::class.java
        // getClientUid / getPlayerState are @SystemApi: reflection; PLAYER_STATE_STARTED = 2
        RingerProbe(
            context.getSystemService(android.media.AudioManager::class.java),
            context.packageManager,
            cls.getMethod("getClientUid"),
            cls.getMethod("getPlayerState"),
        )
    }

    private class RingerProbe(
        val audio: android.media.AudioManager,
        val pm: android.content.pm.PackageManager,
        val uidOf: java.lang.reflect.Method,
        val stateOf: java.lang.reflect.Method,
    )

    override fun ringingApps(): String =
        try {
            val probe = ringerProbe
            val pm = probe.pm
            val uidOf = probe.uidOf
            val stateOf = probe.stateOf
            probe.audio.activePlaybackConfigurations
                .asSequence()
                .filter { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE }
                .filter { (stateOf.invoke(it) as Int) == 2 }
                .map { uidOf.invoke(it) as Int }
                .filter { it >= android.os.Process.FIRST_APPLICATION_UID }
                .flatMap { pm.getPackagesForUid(it).orEmpty().asSequence() }
                .distinct()
                .joinToString(",")
        } catch (t: Throwable) {
            fileLog("ringingApps failed: $t")
            ""
        }

    @Synchronized
    private fun startRecorderWatch() {
        if (recorderWatchStarted) return
        try {
            val appOps = shellContext().getSystemService(android.app.AppOpsManager::class.java)
            appOps.startWatchingActive(
                arrayOf(android.app.AppOpsManager.OPSTR_RECORD_AUDIO),
                java.util.concurrent.Executors
                    .newSingleThreadExecutor(),
            ) { _, uid, packageName, active ->
                val key = "$uid:$packageName"
                if (active) activeRecorders[key] = true else activeRecorders.remove(key)
            }
            recorderWatchStarted = true
            fileLog("recorder watch started")
        } catch (t: Throwable) {
            fileLog("recorder watch failed: $t")
        }
    }

    /**
     * Apps outside [uids] play on the phone speaker instead of going to the car; null = everything goes to the car as
     * before. Owner's request 2026-12-22: music on the car while a game or a YouTube video plays on the phone.
     *
     * Uses Samsung's own "Separate app sound" (MultiSound: AudioManager.setMultiSoundOn / setAppDevice(uid, device), found
     * in the S24's framework.jar): every app that plays media or game sound and is not a car app is pinned to the built-in
     * speaker (AUDIO_DEVICE_OUT_SPEAKER 0x2) while the car keeps recording the rest. Two AOSP ways failed on the S24
     * (2026-12-22): a loopback of the car apps only needs privileged capture for apps that refuse playback capture
     * (Spotify), which Android caps at 16 kHz; a render mix to the speaker was registered but not applied, even to a
     * track created after it. The owner's own MultiSound state (on / off and every app it changed) is noted first and put
     * back when the option goes off or the connection ends. Not on other makers' phones (logged).
     */
    @Synchronized
    override fun setCarAudioApps(uids: IntArray?) {
        val identity = android.os.Binder.clearCallingIdentity()
        try {
            loadMultiSound()
            if (uids == null) {
                if (multiSoundWasOn != null) {
                    endMultiSound()
                    fileLog("phone keeps its sound: off")
                }
                return
            }
            carUidSet = uids.toSet()
            if (multiSoundWasOn == null) {
                multiSoundWasOn = audio("isMultiSoundOn") as? Boolean ?: error("no MultiSound on this phone")
                saveMultiSound()
            }
            if (playbackCallback == null) {
                audio("setMultiSoundOn", true)
                val callback =
                    object : android.media.AudioManager.AudioPlaybackCallback() {
                        override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>?) {
                            synchronized(this@CarInputServiceImpl) { pinPhonePlayers() }
                        }
                    }
                context
                    .getSystemService(android.media.AudioManager::class.java)
                    .registerAudioPlaybackCallback(callback, android.os.Handler(micLooper()))
                playbackCallback = callback
            }
            // Apps that became car apps go back to where they were
            for (uid in pinnedOriginal.keys.filter { it in uids }) unpin(uid)
            // Playing ones first: they are moved by restarting the capture
            pinPhonePlayers()
            pinAhead()
            fileLog("phone keeps its sound: car apps ${uids.joinToString()}, MultiSound was $multiSoundWasOn")
        } catch (error: Throwable) {
            fileLog("phone sound split not applied: ${rootCause(error)}")
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Synchronized
    override fun setPhoneAudioApps(uids: IntArray?) {
        val identity = android.os.Binder.clearCallingIdentity()
        try {
            likelyPhoneUids = uids?.toSet().orEmpty()
            if (carUidSet != null) pinAhead()
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Volatile
    private var carUidSet: Set<Int>? = null

    /** Media and game apps the app side found, and those caught playing on the phone before ([PHONE_PLAYERS_FILE]). */
    private var likelyPhoneUids: Set<Int> = emptySet()

    /**
     * Keeps apps on the phone speaker before they play. One UI has one audio focus stack per output, and an app joins the
     * car's until it is pinned: YouTube's first play on the phone stopped Spotify on the car, although it was pinned 0.5 s
     * later; from the second play on both ran together (S24 + ChairPlay, 2026-12-24).
     */
    private fun pinAhead() {
        val car = carUidSet ?: return
        val seen =
            runCatching { PHONE_PLAYERS_FILE.readLines().mapNotNull { it.trim().toIntOrNull() } }.getOrDefault(emptyList())
        val wanted = (likelyPhoneUids + seen).filter { it !in car && it !in pinnedOriginal }
        if (wanted.isEmpty()) return
        val done = wanted.count { pin(it) }
        fileLog("phone keeps its sound: $done of ${wanted.size} app(s) kept on the phone speaker ahead of playing")
    }

    /** False when One UI refused it (an app that is gone). */
    private fun pin(uid: Int): Boolean =
        runCatching {
            val before = audio("getAppDevice", uid) as? Int ?: 0
            pinnedOriginal[uid] = before
            saveMultiSound()
            audio("setAppDevice", uid, MULTISOUND_SPEAKER)
        }.onFailure {
            pinnedOriginal.remove(uid)
            fileLog("phone keeps its sound: uid $uid not pinned: ${rootCause(it)}")
        }.isSuccess

    private var multiSoundWasOn: Boolean? = null
    private var playbackCallback: android.media.AudioManager.AudioPlaybackCallback? = null

    /** Uids we pinned to the speaker and the device they had before (getAppDevice). */
    private val pinnedOriginal = HashMap<Int, Int>()

    /** Calls a Samsung AudioManager method by name (the 1- and 2-argument forms exist on One UI). */
    private fun audio(
        name: String,
        vararg args: Any,
    ): Any? {
        val manager = context.getSystemService(android.media.AudioManager::class.java)
        val types =
            args
                .map {
                    when (it) {
                        is Int -> Int::class.javaPrimitiveType
                        is Boolean -> Boolean::class.javaPrimitiveType
                        else -> it.javaClass
                    }
                }.toTypedArray()
        return android.media.AudioManager::class.java
            .getMethod(name, *types)
            .invoke(manager, *args)
    }

    /** Pins every non-car app that plays media / game / unknown sound to the speaker (called on every playback change). */
    private fun pinPhonePlayers() {
        val car = carUidSet ?: return
        val manager = context.getSystemService(android.media.AudioManager::class.java)
        var pinned = false
        for (config in manager.activePlaybackConfigurations) {
            val usage = config.audioAttributes.usage
            if (usage != 1 && usage != 14 && usage != 0) continue
            val uid =
                runCatching { config.javaClass.getMethod("getClientUid").invoke(config) as Int }.getOrNull() ?: continue
            if (uid < android.os.Process.FIRST_APPLICATION_UID || uid in car || uid in pinnedOriginal) continue
            if (!pin(uid)) continue
            pinned = true
            // Too late for this time: its focus request has stopped the car's music already. Next time it is kept ahead
            runCatching { PHONE_PLAYERS_FILE.appendText("$uid\n") }
            fileLog("phone keeps its sound: uid $uid -> phone speaker (was 0x${pinnedOriginal[uid]?.toString(16)})")
        }
        if (pinned) restartOutputRecorder()
    }

    private fun unpin(uid: Int) {
        val before = pinnedOriginal.remove(uid) ?: return
        runCatching { audio("setAppDevice", uid, before) }
            .onFailure { fileLog("phone keeps its sound: uid $uid not restored: ${rootCause(it)}") }
        saveMultiSound()
    }

    /**
     * The owner's own settings on disk: One UI keeps the pins, so a service process that dies mid-session would leave
     * those apps on the phone speaker for good. The next connection reads the file back ([loadMultiSound]) and restores.
     */
    private fun saveMultiSound() {
        val was = multiSoundWasOn
        runCatching {
            if (was == null) {
                MULTISOUND_FILE.delete()
            } else {
                MULTISOUND_FILE.writeText("on=$was\n" + pinnedOriginal.entries.joinToString("") { "${it.key}=${it.value}\n" })
            }
        }.onFailure { fileLog("phone keeps its sound: state not saved: ${rootCause(it)}") }
    }

    private fun loadMultiSound() {
        if (multiSoundWasOn != null || !MULTISOUND_FILE.exists()) return
        runCatching {
            for (line in MULTISOUND_FILE.readLines()) {
                val (key, value) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
                if (key == "on") multiSoundWasOn = value.toBoolean() else pinnedOriginal[key.toInt()] = value.toInt()
            }
            fileLog("phone keeps its sound: found the state of a run that ended early (${pinnedOriginal.size} app(s))")
        }.onFailure { fileLog("phone keeps its sound: state not read: ${rootCause(it)}") }
    }

    private fun endMultiSound() {
        carUidSet = null
        playbackCallback?.let { cb ->
            runCatching { context.getSystemService(android.media.AudioManager::class.java).unregisterAudioPlaybackCallback(cb) }
        }
        playbackCallback = null
        for (uid in pinnedOriginal.keys.toList()) unpin(uid)
        multiSoundWasOn?.let { was -> runCatching { audio("setMultiSoundOn", was) } }
        val restored = multiSoundWasOn != null
        multiSoundWasOn = null
        saveMultiSound()
        if (restored) restartOutputRecorder()
    }

    /**
     * A new mix does not move players that already play: a YouTube video started before the option was switched on kept
     * going to the car (S24, 2026-12-22: its track from 16:46 stayed on the remote submix after the mix of 17:11). Stopping
     * the capture for a moment changes where media is routed, which makes Android re-route every playing track, and the
     * mix applies when it starts again. Same pipe; the car misses a fraction of a second.
     */
    @SuppressLint("MissingPermission", "WrongConstant")
    private fun restartOutputRecorder() {
        val old = outputRecorder ?: return
        if (outputPipe == null || outputRate == 0) return
        outputRestarting = true
        try {
            restartOutputRecorder(old)
        } finally {
            outputRestarting = false
        }
    }

    @SuppressLint("MissingPermission", "WrongConstant")
    private fun restartOutputRecorder(old: android.media.AudioRecord) {
        runCatching { old.stop() }
        Thread.sleep(150)
        val next =
            runCatching {
                val format =
                    android.media.AudioFormat
                        .Builder()
                        .setSampleRate(outputRate)
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                val builder =
                    android.media.AudioRecord
                        .Builder()
                        .setAudioSource(8)
                        .setAudioFormat(format)
                android.media.AudioRecord.Builder::class.java
                    .getMethod("setContext", Context::class.java)
                    .invoke(builder, shellContext())
                val minimum =
                    android.media.AudioRecord.getMinBufferSize(
                        outputRate,
                        android.media.AudioFormat.CHANNEL_IN_STEREO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT,
                    )
                builder.setBufferSizeInBytes(maxOf(minimum, 4096) * 4).build().also {
                    check(it.state == android.media.AudioRecord.STATE_INITIALIZED)
                    it.startRecording()
                }
            }.onFailure { fileLog("system audio restart failed: ${rootCause(it)}") }.getOrNull()
        if (next == null) {
            runCatching { old.startRecording() }
            return
        }
        outputRecorder = next
        runCatching { old.release() }
    }

    @Synchronized
    override fun stopAudioCapture() {
        val recorder = outputRecorder
        outputRecorder = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        runCatching { outputPipe?.close() }
        outputPipe = null
    }

    /**
     * Zombie self-reap (the real fix, 2026-10-16): Shizuku reuses the resident UserService process by
     * "component + process name + version (APK lastUpdateTime)". After an APK reinstall the old-version process is
     * unaffected by force-stop and Shizuku does not reap it, and the virtual displays it created **can only be released by itself**
     * (releaseDisplay checks only its own map), shown as "leftover displays detected after restart, cleanup releases 0/N".
     * This process periodically compares the "lastUpdateTime read at startup" with the currently installed value: a mismatch
     * means its own dex is stale, so it exits and lets the system reap the process, releasing every virtual display it holds.
     */
    private val startupLastUpdateTime: Long =
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(-1L)

    init {
        fileLog("service start: pkg=${context.packageName} lastUpdate=$startupLastUpdateTime pid=${android.os.Process.myPid()}")
        // A service killed during a call left the phone's call output off
        quietPhoneCall(false)
        Thread({
            while (true) {
                try {
                    Thread.sleep(STALE_CHECK_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val now =
                    runCatching {
                        @Suppress("DEPRECATION")
                        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                    }.getOrDefault(-1L)
                if (startupLastUpdateTime > 0 && now > 0 && now != startupLastUpdateTime) {
                    // If we turned the physical panel OFF it must be restored before exiting: otherwise the new-
                    // version process is not up yet
                    // and the phone sits on a "logically awake, physically dark" screen (recoverable only by pressing the power key twice).
                    if (physicalScreenOff) {
                        fileLog("stale self-reap: restoring physical panel power (avoid a black screen after the upgrade)")
                        runCatching { setPhysicalScreenPower(true) }
                    }
                    fileLog(
                        "stale self-reap: lastUpdateTime $startupLastUpdateTime -> $now, " +
                            "exiting pid=${android.os.Process.myPid()} (virtual displays it holds are released with the process)",
                    )
                    android.os.Process.killProcess(android.os.Process.myPid())
                    return@Thread
                }
            }
        }, "carinput-stale-check").apply {
            isDaemon = true
            start()
        }
    }

    private class Injector(
        val receiver: Any,
        val method: Method,
    )

    private val injector: Injector? by lazy {
        val im =
            try {
                context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            } catch (t: Throwable) {
                Log.d(TAG, "probe getSystemService(INPUT_SERVICE) exception", t)
                null
            }
        if (im != null) {
            val m = findInjectMethod(im.javaClass.methods)
            if (m != null) return@lazy Injector(im, m)
        }
        try {
            val cls = Class.forName("android.hardware.input.InputManagerGlobal")
            val global = cls.getMethod("getInstance").invoke(null)
            val m = findInjectMethod(cls.methods)
            if (m != null) return@lazy Injector(global, m)
        } catch (t: Throwable) {
            Log.d(TAG, "probe InputManagerGlobal exception", t)
        }
        null
    }

    private fun findInjectMethod(methods: Array<Method>): Method? =
        methods.firstOrNull {
            it.name == "injectInputEvent" &&
                it.parameterTypes.size >= 2 &&
                it.parameterTypes[0] == InputEvent::class.java &&
                it.parameterTypes[1] == Integer.TYPE
        }

    private val setDisplayIdMethod: Method? by lazy {
        (InputEvent::class.java.methods + MotionEvent::class.java.methods)
            .firstOrNull { it.name == "setDisplayId" && it.parameterTypes.size == 1 }
    }

    private var injectFailLogged = false

    private fun inject(
        event: InputEvent,
        displayId: Int,
    ): Boolean {
        val inj = injector
        if (inj == null) {
            recycle(event)
            return false
        }
        return try {
            setDisplayIdMethod?.invoke(event, displayId)
            val m = inj.method
            // Mode 0 = INJECT_INPUT_EVENT_MODE_ASYNC (same as scrcpy). Mode 2 (WAIT_FOR_FINISH) was used once:
            // every event waited until the target app finished handling it. Holding and dragging on Google Maps (spinner)
            // redraws the map heavily every frame, MOVEs queued up one by one and the touch reader thread was held back,
            // showing as "can't drag, and after release the map keeps spinning on its own" (2026-11-20 user test).
            val result: Boolean =
                when {
                    m.parameterTypes.size == 2 -> m.invoke(inj.receiver, event, INJECT_MODE_ASYNC) as Boolean
                    m.parameterTypes[2] == java.lang.Long.TYPE ->
                        m.invoke(inj.receiver, event, INJECT_MODE_ASYNC, 0L) as Boolean
                    else -> m.invoke(inj.receiver, event, INJECT_MODE_ASYNC, displayId) as Boolean
                }
            if (!result && !injectFailLogged) {
                injectFailLogged = true
                Log.d(TAG, "injectInputEvent returned false method=$m")
            }
            result
        } catch (t: Throwable) {
            if (!injectFailLogged) {
                injectFailLogged = true
                Log.d(TAG, "inject exception method=${inj.method}", t)
            }
            false
        } finally {
            recycle(event)
        }
    }

    /** KeyEvent has no reusable pooling semantics (recycle is deprecated); only MotionEvent needs recycling. */
    private fun recycle(event: InputEvent) {
        (event as? MotionEvent)?.recycle()
    }

    /**
     * Key injection (iDrive knob -> D-pad/confirm key): shares injectInputEvent with touch;
     * the only difference is the event is a KeyEvent, likewise setDisplayId'd to the target virtual display.
     */
    override fun keyEvent(
        displayId: Int,
        keyCode: Int,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        if (!inject(down, displayId)) return false
        val up = KeyEvent(now, now + 24, KeyEvent.ACTION_UP, keyCode, 0)
        return inject(up, displayId)
    }

    @Suppress("DEPRECATION")
    private fun build(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ): MotionEvent? =
        try {
            // One finger, built like the multi-pointer events: the short obtain() leaves toolType UNKNOWN, so a pinch started
            // as a single-pointer stream changed pointer 0 from UNKNOWN to FINGER mid-gesture, and Waze dropped the whole pinch
            // (Google Maps tolerated it; user report 2026-11-25). A real touchscreen reports FINGER throughout.
            val properties =
                arrayOf(
                    MotionEvent.PointerProperties().apply {
                        id = 0
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    },
                )
            val coords =
                arrayOf(
                    MotionEvent.PointerCoords().apply {
                        this.x = x
                        this.y = y
                        pressure = 1f
                        size = 1f
                        touchMajor = 40f
                        touchMinor = 40f
                        toolMajor = 40f
                        toolMinor = 40f
                    },
                )
            MotionEvent
                .obtain(
                    downTime,
                    eventTime,
                    action,
                    1,
                    properties,
                    coords,
                    0, // metaState
                    0, // buttonState
                    1f, // xPrecision
                    1f, // yPrecision
                    0, // deviceId
                    0, // edgeFlags
                    InputDevice.SOURCE_TOUCHSCREEN,
                    0, // flags
                ).apply { setSource(InputDevice.SOURCE_TOUCHSCREEN) }
        } catch (t: Throwable) {
            Log.d(TAG, "build MotionEvent exception", t)
            null
        }

    override fun tap(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = build(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat()) ?: return false
        if (!inject(down, displayId)) return false
        val up = build(now, now + 50, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat()) ?: return false
        return inject(up, displayId)
    }

    override fun swipe(
        displayId: Int,
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Int,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        val duration = durationMs.coerceIn(50, 1500)
        val down = build(now, now, MotionEvent.ACTION_DOWN, startX.toFloat(), startY.toFloat()) ?: return false
        if (!inject(down, displayId)) return false
        val steps = 8
        for (i in 1 until steps) {
            val t = duration * i / steps
            val ix = startX + (endX - startX) * i / steps
            val iy = startY + (endY - startY) * i / steps
            val move = build(now, now + t, MotionEvent.ACTION_MOVE, ix.toFloat(), iy.toFloat()) ?: return false
            if (!inject(move, displayId)) return false
        }
        val up = build(now, now + duration, MotionEvent.ACTION_UP, endX.toFloat(), endY.toFloat()) ?: return false
        return inject(up, displayId)
    }

    private var dragDownTime = 0L
    private var dragDisplay = -1

    override fun pointerDown(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        dragDownTime = now
        dragDisplay = displayId
        val down = build(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat()) ?: return false
        return inject(down, displayId)
    }

    override fun pointerMove(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        if (dragDisplay != displayId) return false
        val now = SystemClock.uptimeMillis()
        val move = build(dragDownTime, now, MotionEvent.ACTION_MOVE, x.toFloat(), y.toFloat()) ?: return false
        return inject(move, displayId)
    }

    override fun pointerUp(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        if (dragDisplay != displayId) return false
        dragDisplay = -1
        val now = SystemClock.uptimeMillis()
        val up = build(dragDownTime, now, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat()) ?: return false
        return inject(up, displayId)
    }

    // ---- Multi-touch: one stream, pointers keyed by contact slot (upstream shaonialife/cardeck 3a83dc6) ----

    private class SlotTouch(
        val pointerId: Int,
        val displayId: Int,
        var x: Float,
        var y: Float,
    )

    private val slotTouches = java.util.TreeMap<Int, SlotTouch>()
    private var touchDownTime = 0L

    /** The stream has carried two or more pointers: from then on every event lists all pointers (multi form). */
    private var multiStream = false

    @Synchronized
    override fun touchDown(
        slot: Int,
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        // Only a new finger comes here, so a finger with this slot is left over from a gesture whose UP was lost
        if (slotTouches.containsKey(slot)) releaseTouches()
        val now = SystemClock.uptimeMillis()
        if (slotTouches.isEmpty()) {
            val down = build(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat()) ?: return false
            val ok = inject(down, displayId)
            if (ok) {
                touchDownTime = now
                multiStream = false
                // The single-pointer obtain always uses pointer id 0
                slotTouches[slot] = SlotTouch(0, displayId, x.toFloat(), y.toFloat())
            }
            return ok
        }
        // Both fingers of a pinch are on one display; another display cannot join this stream
        if (slotTouches.values.first().displayId != displayId) return false
        val used = slotTouches.values.map { it.pointerId }.toSet()
        val id = (0..31).first { it !in used }
        slotTouches[slot] = SlotTouch(id, displayId, x.toFloat(), y.toFloat())
        multiStream = true
        val event = buildMulti(now, MotionEvent.ACTION_POINTER_DOWN, slot)
        val ok = event != null && inject(event, displayId)
        if (!ok) slotTouches.remove(slot)
        return ok
    }

    @Synchronized
    override fun touchMove(
        slot: Int,
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        val touch = slotTouches[slot] ?: return true // stale MOVE after its stream ended
        if (touch.displayId != displayId) return true
        touch.x = x.toFloat()
        touch.y = y.toFloat()
        val now = SystemClock.uptimeMillis()
        val event =
            if (multiStream) {
                buildMulti(now, MotionEvent.ACTION_MOVE, slot)
            } else {
                build(touchDownTime, now, MotionEvent.ACTION_MOVE, touch.x, touch.y)
            } ?: return false
        return inject(event, displayId)
    }

    @Synchronized
    override fun touchUp(
        slot: Int,
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        val touch = slotTouches[slot] ?: return true
        // Lifted on another display than it was pressed on: end it where it is, never keep it
        if (touch.displayId != displayId) return touchUp(slot, touch.displayId, 0, 0)
        if (x != 0 || y != 0) {
            touch.x = x.toFloat()
            touch.y = y.toFloat()
        }
        val now = SystemClock.uptimeMillis()
        val remaining = slotTouches.size - 1
        // The lifting pointer must still be in the event, so it is removed only afterwards. In a multi stream a
        // single-pointer UP would carry only id 0 and leave the other pointer stuck down (upstream device finding).
        val event =
            if (multiStream) {
                buildMulti(now, if (remaining > 0) MotionEvent.ACTION_POINTER_UP else MotionEvent.ACTION_UP, slot)
            } else {
                build(touchDownTime, now, MotionEvent.ACTION_UP, touch.x, touch.y)
            }
        val ok = event != null && inject(event, displayId)
        slotTouches.remove(slot)
        if (slotTouches.isEmpty()) multiStream = false
        return ok
    }

    @Synchronized
    override fun releaseTouches(): Int {
        val count = slotTouches.size
        if (count == 0) return 0
        val (slot, first) = slotTouches.entries.first().let { it.key to it.value }
        val now = SystemClock.uptimeMillis()
        val cancel =
            if (multiStream) {
                buildMulti(now, MotionEvent.ACTION_CANCEL, slot)
            } else {
                build(touchDownTime, now, MotionEvent.ACTION_CANCEL, first.x, first.y)
            }
        if (cancel != null) inject(cancel, first.displayId)
        slotTouches.clear()
        multiStream = false
        fileLog("TOUCH: cancelled $count touch(es) that were never lifted (display ${first.displayId})")
        return count
    }

    /**
     * All active pointers of the stream, sorted by slot. toolType must be FINGER (the default UNKNOWN made apps ignore
     * the injected pinch upstream) and the contact size fields non-zero. Uses the public 14-argument obtain; the target
     * display is set in [inject].
     */
    private fun buildMulti(
        now: Long,
        action: Int,
        actionSlot: Int,
    ): MotionEvent? =
        try {
            val entries = slotTouches.entries.toList()
            val count = entries.size
            val properties = Array(count) { MotionEvent.PointerProperties() }
            val coords = Array(count) { MotionEvent.PointerCoords() }
            var actionIndex = 0
            entries.forEachIndexed { index, (slot, touch) ->
                properties[index].id = touch.pointerId
                properties[index].toolType = MotionEvent.TOOL_TYPE_FINGER
                coords[index].x = touch.x
                coords[index].y = touch.y
                coords[index].pressure = 1f
                coords[index].size = 1f
                coords[index].touchMajor = 40f
                coords[index].touchMinor = 40f
                coords[index].toolMajor = 40f
                coords[index].toolMinor = 40f
                if (slot == actionSlot) actionIndex = index
            }
            val fullAction =
                if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
                    action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                } else {
                    action
                }
            MotionEvent
                .obtain(
                    touchDownTime,
                    now,
                    fullAction,
                    count,
                    properties,
                    coords,
                    0, // metaState
                    0, // buttonState
                    1f, // xPrecision
                    1f, // yPrecision
                    0, // deviceId
                    0, // edgeFlags
                    InputDevice.SOURCE_TOUCHSCREEN,
                    0, // flags
                ).apply { setSource(InputDevice.SOURCE_TOUCHSCREEN) }
        } catch (t: Throwable) {
            Log.d(TAG, "build multi-pointer MotionEvent exception", t)
            null
        }

    // ---- Trusted virtual display ----

    // VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 << 30 (@hide/@SystemApi, not referable at compile time, so the raw value is written)
    private val virtualDisplays = HashMap<Int, android.hardware.display.VirtualDisplay>()

    // ---- IME display policy ----

    /**
     * A trusted virtual display's IME policy defaults to FALLBACK: the system routes the keyboard to the phone's default
     * display and the car never sees it (pinned down 2026-10-17: why tapping the "Settings" search box showed no keyboard on the car).
     * After creating a trusted display we explicitly set LOCAL so the keyboard is drawn on this display and streamed
     * to the car with the composition.
     *
     * The enum value is reflected from the SystemApi constant instead of hard-coding 0: vendor ROMs may tamper with the enum values
     * (a defensive choice from the 2026-10-17 investigation; this phone matches AOSP = 0). If it cannot be read, fall back to 0 and log it.
     */
    private val imePolicyLocal: Int by lazy {
        val value =
            try {
                Class
                    .forName("android.view.WindowManager")
                    .getField("DISPLAY_IME_POLICY_LOCAL")
                    .getInt(null)
            } catch (t: Throwable) {
                fileLog("DISPLAY_IME_POLICY_LOCAL reflection failed, falling back to the AOSP value 0: $t")
                0
            }
        fileLog("DISPLAY_IME_POLICY_LOCAL=$value")
        value
    }

    /**
     * Keeps the car displays' power group awake while this process holds them (issue #13, Motorola Android 16 with DiPlay,
     * 2026-12-19): displays made with OWN_DISPLAY_GROUP form their own power group, which goes to Dozing after the
     * screen-off timeout without user activity (dumpsys power: group 2 POLICY_DIM -> POLICY_OFF, 982 s after the last
     * touch) and is not woken again by injected touches or `cmd power wakeup`, so every public car display stayed OFF
     * (black) while the private dock, which the system marks NEVER_BLANK, kept drawing. A long drive with only the map in
     * front gives the same idle stretch. So user activity is reported on every held display every 10 s
     * (IPowerManager.userActivity(displayId, ...), Android 12+, DEVICE_POWER: shell has it). It only prevents dozing; a
     * group that already dozes is not woken by it. Upstream's Honor watchdog (requestDisplayPower(ON)) was the same idea.
     */
    @Volatile
    private var awakeThread: Thread? = null

    private val powerManagerProxy: Any? by lazy {
        try {
            val binder =
                Class
                    .forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "power")
            Class
                .forName("android.os.IPowerManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        } catch (t: Throwable) {
            fileLog("IPowerManager reflection failed (car displays may doze when idle): $t")
            null
        }
    }

    private val userActivityMethod: Method? by lazy {
        powerManagerProxy?.javaClass?.methods?.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.size == 4 && it.parameterTypes[0] == Int::class.javaPrimitiveType
        }
    }

    /** The display's power / display group (DisplayInfo.displayGroupId, Android 12+), null when it cannot be read. */
    private fun displayGroupOf(displayId: Int): Int? =
        runCatching {
            val global =
                Class
                    .forName("android.hardware.display.DisplayManagerGlobal")
                    .getMethod("getInstance")
                    .invoke(null)
            val info = global.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(global, displayId)
            info?.javaClass?.getField("displayGroupId")?.getInt(info)
        }.getOrNull()

    @Synchronized
    private fun keepCarDisplaysAwake() {
        if (awakeThread?.isAlive == true) return
        awakeThread =
            Thread {
                var failed = false
                while (true) {
                    val ids = synchronized(virtualDisplays) { virtualDisplays.keys.toList() }
                    // Decided under the same lock keepCarDisplaysAwake holds, so a display added right now starts a new loop
                    if (ids.isEmpty()) {
                        synchronized(this@CarInputServiceImpl) {
                            if (synchronized(virtualDisplays) { virtualDisplays.isEmpty() }) awakeThread = null
                        }
                        if (awakeThread == null) return@Thread
                        continue
                    }
                    val method = userActivityMethod
                    if (method == null) {
                        fileLog("userActivity(displayId) not available - car displays may doze when idle")
                        return@Thread
                    }
                    // Only displays in a group of their own: activity on a display of the phone's group (fallback
                    // displays) would keep the phone's own screen from timing out
                    for (id in ids.filter { displayGroupOf(it).let { group -> group != null && group != 0 } }) {
                        try {
                            // USER_ACTIVITY_EVENT_OTHER = 0, no flags
                            method.invoke(powerManagerProxy, id, android.os.SystemClock.uptimeMillis(), 0, 0)
                        } catch (t: Throwable) {
                            if (!failed) fileLog("userActivity on display $id failed: ${rootCause(t)}")
                            failed = true
                        }
                    }
                    try {
                        Thread.sleep(AWAKE_INTERVAL_MS)
                    } catch (_: InterruptedException) {
                        synchronized(this@CarInputServiceImpl) { awakeThread = null }
                        return@Thread
                    }
                }
            }.apply {
                name = "car-displays-awake"
                isDaemon = true
                start()
            }
    }

    /**
     * IWindowManager proxy (reflected by method name, independent of AIDL transaction numbers).
     * On this ROM it goes through ServiceManager+Stub.asInterface; the WindowManagerGlobal.getWindowManagerService
     * path gets the process killed (observed 2026-10-17), do not use it.
     */
    private val windowManagerProxy: Any? by lazy {
        try {
            val binder =
                Class
                    .forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "window")
            Class
                .forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        } catch (t: Throwable) {
            fileLog("IWindowManager reflection failed (the IME policy will not take effect): $t")
            null
        }
    }

    /**
     * Sets a trusted virtual display's IME policy to LOCAL (keyboard drawn on this display).
     * A failure does not affect the main path: worst case is the same as before the change, the keyboard stays on
     * the phone's main display and is invisible on the car.
     */
    private fun applyImePolicyLocal(displayId: Int) {
        val proxy = windowManagerProxy ?: return
        try {
            proxy.javaClass
                .getMethod("setDisplayImePolicy", Integer.TYPE, Integer.TYPE)
                .invoke(proxy, displayId, imePolicyLocal)
            val readBack =
                runCatching {
                    proxy.javaClass
                        .getMethod("getDisplayImePolicy", Integer.TYPE)
                        .invoke(proxy, displayId)
                }.getOrNull()
            fileLog("setDisplayImePolicy($displayId, LOCAL=$imePolicyLocal) ok, read back=$readBack")
        } catch (t: Throwable) {
            fileLog("setDisplayImePolicy($displayId, LOCAL=$imePolicyLocal) failed: $t")
        }
    }

    /** File log: logcat in the shell process is HKS-encrypted, so write to /data/local/tmp for adb to read. */
    override fun recentLog(): String =
        "uid=${android.os.Process.myUid()} pid=${android.os.Process.myPid()}\n" + synchronized(recent) { recent.joinToString("\n") }

    private fun fileLog(message: String) {
        synchronized(recent) {
            recent.addLast(message.take(300))
            while (recent.size > 40) recent.removeFirst()
        }
        try {
            java.io.FileWriter("/data/local/tmp/carinput_svc.log", true).use { w ->
                w
                    .append(
                        android.text.format.DateFormat
                            .format("HH:mm:ss.SSS", System.currentTimeMillis())
                            .toString(),
                    ).append(' ')
                    .append(message)
                    .append('\n')
            }
        } catch (_: Throwable) {
        }
    }

    // ---- Pocket guard: system gestures locked while the dim cover is up ----

    /** Our disable token: StatusBarManagerService clears its flags when this process dies (no stuck lock after an update). */
    private val gestureLockToken = android.os.Binder()
    private var gestureLockClient: android.os.IBinder? = null
    private val gestureLockDeath = android.os.IBinder.DeathRecipient { setSystemGesturesLocked(false, null) }

    override fun setSystemGesturesLocked(
        locked: Boolean,
        client: android.os.IBinder?,
    ): Boolean {
        synchronized(gestureLockToken) {
            gestureLockClient?.let { runCatching { it.unlinkToDeath(gestureLockDeath, 0) } }
            gestureLockClient = null
            if (locked && client != null) {
                // DroidCar died with the cover up: the cover went with it, the lock must too
                if (runCatching { client.linkToDeath(gestureLockDeath, 0) }.isSuccess) gestureLockClient = client
            }
        }
        val identity = android.os.Binder.clearCallingIdentity()
        return try {
            val binder =
                Class
                    .forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "statusbar") as android.os.IBinder
            val statusBar =
                Class
                    .forName("com.android.internal.statusbar.IStatusBarService\$Stub")
                    .getMethod("asInterface", android.os.IBinder::class.java)
                    .invoke(null, binder)
            val what = if (locked) STATUS_BAR_DISABLE_FLAGS else 0
            val what2 = if (locked) STATUS_BAR_DISABLE2_FLAGS else 0
            val types = arrayOf(Int::class.javaPrimitiveType, android.os.IBinder::class.java, String::class.java)
            statusBar.javaClass.getMethod("disable", *types).invoke(statusBar, what, gestureLockToken, "com.android.shell")
            runCatching {
                statusBar.javaClass.getMethod("disable2", *types).invoke(statusBar, what2, gestureLockToken, "com.android.shell")
            }.onFailure { fileLog("GESTURELOCK: disable2 failed: $it") }
            fileLog("GESTURELOCK: ${if (locked) "locked" else "unlocked"}")
            true
        } catch (t: Throwable) {
            fileLog("GESTURELOCK: ${if (locked) "lock" else "unlock"} failed: ${t.cause ?: t}")
            false
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    private val discoverable by lazy { ShellDiscoverable(::shellContext, ::fileLog) }

    private val bluetoothLogs = listOf("/data/log/bt/btsnoop_hci.log", "/data/misc/bluetooth/logs/btsnoop_hci.log")

    override fun openBluetoothReport(path: String): android.os.ParcelFileDescriptor? {
        val files = if (path.isEmpty()) bluetoothLogs.map { java.io.File(it) } else listOfNotNull(bugReport(path))
        return files.firstNotNullOfOrNull { file ->
            runCatching {
                android.os.ParcelFileDescriptor
                    .open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                    .takeIf { file.length() > 0 }
            }.getOrNull()
        }
    }

    override fun deleteBluetoothReport(path: String) {
        val file = bugReport(path) ?: return
        runCatching { file.delete() }
        // The report's text version lies next to it under the same name
        runCatching { java.io.File(file.path.removeSuffix(".zip") + ".txt").delete() }
    }

    /** Only what bugreportz writes: a zip called bugreport- / dumpstate- in the shell's folder. */
    private fun bugReport(path: String): java.io.File? =
        runCatching { java.io.File(path).canonicalFile }.getOrNull()?.takeIf {
            it.path.contains("com.android.shell/files/bugreports/") &&
                it.name.endsWith(".zip") &&
                (it.name.startsWith("bugreport") || it.name.startsWith("dumpstate"))
        }

    override fun setDiscoverable(
        on: Boolean,
        seconds: Int,
        client: android.os.IBinder?,
    ): String {
        val identity = android.os.Binder.clearCallingIdentity()
        return try {
            if (on) discoverable.show(seconds, client) else discoverable.hide()
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    // ---- Wake keys under the dim cover (approach from Extinguish, GPL-3.0: read hardware keys with getevent) ----

    private val wakeKeyLock = Any()
    private var wakeKeyProcess: Process? = null
    private val wakeKeys = java.util.concurrent.LinkedBlockingQueue<Int>()

    override fun awaitWakeKey(timeoutMs: Int): Int {
        // -1: no reader (getevent missing / refused), so the caller stops asking instead of spinning
        if (!ensureWakeKeyReader()) return -1
        return wakeKeys.poll(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS) ?: 0
    }

    override fun stopWakeKeyWatch() {
        val process =
            synchronized(wakeKeyLock) {
                wakeKeyProcess.also { wakeKeyProcess = null }
            } ?: return
        runCatching { process.destroy() }
        wakeKeys.clear()
        fileLog("WAKEKEY: reader stopped")
    }

    /** One `getevent -ql` per watch; the reader thread blocks on its output (no polling) and ends with the process. */
    private fun ensureWakeKeyReader(): Boolean {
        synchronized(wakeKeyLock) {
            if (wakeKeyProcess?.isAlive == true) return true
            val process =
                runCatching { ProcessBuilder("getevent", "-ql").redirectErrorStream(true).start() }
                    .onFailure { fileLog("WAKEKEY: getevent failed to start: $it") }
                    .getOrNull() ?: return false
            wakeKeyProcess = process
            wakeKeys.clear()
            if (!wakeKeyHookAdded) {
                wakeKeyHookAdded = true
                // The service exits with exitProcess on updates: do not leave getevent running as an orphan
                Runtime.getRuntime().addShutdownHook(Thread { runCatching { wakeKeyProcess?.destroy() } })
            }
            Thread({
                runCatching {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        wakeKeyCodeOf(line)?.let { wakeKeys.offer(it) }
                    }
                }
            }, "wake-key-reader").apply { isDaemon = true }.start()
            fileLog("WAKEKEY: reader started")
            return true
        }
    }

    @Volatile
    private var wakeKeyHookAdded = false

    /** "/dev/input/event3: EV_KEY       KEY_VOLUMEDOWN       DOWN" -> KEYCODE_VOLUME_DOWN; anything else -> null. */
    private fun wakeKeyCodeOf(line: String): Int? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 4 || parts[1] != "EV_KEY" || parts[3] != "DOWN") return null
        return when (parts[2]) {
            "KEY_VOLUMEUP" -> android.view.KeyEvent.KEYCODE_VOLUME_UP
            "KEY_VOLUMEDOWN" -> android.view.KeyEvent.KEYCODE_VOLUME_DOWN
            else -> null
        }
    }

    // ---- Lock-screen streaming: displays on a VirtualDeviceManager device (see VirtualDeviceSession) ----

    @Volatile
    private var companionMac: String? = null

    @Volatile
    private var vdmFailedThisSession = false

    private val vdmLock = Any()
    private var vdmSession: VirtualDeviceSession? = null

    override fun setCompanionDevice(btMac: String?) {
        val mac = btMac?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(vdmLock) {
            if (!mac.equals(companionMac, ignoreCase = true)) {
                // Another car: the old device and its displays (a parked map of that car) go
                vdmSession?.let { old -> runCatching { old.close() } }
                vdmSession = null
            }
            vdmSession?.closeWhenEmpty = false
            companionMac = mac
            vdmFailedThisSession = false
        }
        fileLog("VDM: companion device " + (mac ?: "none, legacy displays"))
    }

    override fun closeVirtualDevice(): Boolean {
        synchronized(vdmLock) {
            val session = vdmSession ?: return true
            if (session.displayCount() > 0) {
                // A display stays parked (navigation map kept across a disconnect): close when it is released
                session.closeWhenEmpty = true
                fileLog("VDM: close deferred, ${session.displayCount()} display(s) still on the device")
                return true
            }
            vdmSession = null
            return runCatching { session.close() }.isSuccess
        }
    }

    private fun obtainVdmSession(): VirtualDeviceSession? {
        if (!VirtualDeviceRoute.shouldAttempt(Build.VERSION.SDK_INT, companionMac, vdmFailedThisSession)) return null
        synchronized(vdmLock) {
            if (vdmFailedThisSession) return null
            val mac = companionMac ?: return null
            vdmSession?.let { if (it.mac.equals(mac, ignoreCase = true)) return it }
            return try {
                VirtualDeviceSession(shellContext(), mac, ::fileLog).also {
                    it.ensure()
                    vdmSession = it
                    fileLog("VDM: ready ${it.describe()}")
                }
            } catch (t: Throwable) {
                vdmFailedThisSession = true
                fileLog("VDM: unavailable this session, legacy displays (${rootCause(t)})")
                null
            }
        }
    }

    private fun rootCause(t: Throwable): String {
        var cause = t
        var depth = 0
        while (cause.cause != null && cause.cause !== cause && depth++ < 5) cause = cause.cause!!
        return "${cause.javaClass.name}: ${cause.message}"
    }

    /** Display on the virtual device, or null to fall back to the legacy path. */
    private fun createVdmDisplay(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface,
        trusted: Boolean,
    ): Int? {
        val session = obtainVdmSession() ?: return null
        val candidates = if (trusted) VirtualDeviceRoute.trustedFlagCandidates else VirtualDeviceRoute.dockFlagCandidates
        for (flags in candidates) {
            val display =
                runCatching { session.createDisplay(name, width, height, dpi, surface, flags) }
                    .onFailure { fileLog("VDM: $name flags=0x${flags.toString(16)} failed: ${rootCause(it)}") }
                    .getOrNull() ?: continue
            val id = display.display.displayId
            synchronized(virtualDisplays) { virtualDisplays[id] = display }
            keepCarDisplaysAwake()
            if (trusted) applyImePolicyLocal(id)
            fileLog("VDM: $name id=$id flags=0x${flags.toString(16)} on the virtual device")
            return id
        }
        vdmFailedThisSession = true
        fileLog("VDM: $name could not be created on the virtual device - legacy displays this session")
        return null
    }

    // WrongConstant: TRUSTED/ALWAYS_UNLOCKED/OWN_DISPLAY_GROUP in flags are @hide constants
    // (runtime viability confirmed on a real device); lint's IntDef model only knows the public API.
    @android.annotation.SuppressLint("WrongConstant")
    override fun createDisplay(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface,
        trusted: Boolean,
    ): Int {
        return try {
            fileLog("createDisplay $name ${width}x$height@$dpi start")
            // Virtual device first (keeps streaming while the phone is locked or asleep); any failure -> legacy below
            createVdmDisplay(name, width, height, dpi, surface, trusted)?.let { return it }
            // Key point: the "shell package Context" must be used: the system checks that packageName matches the calling uid (2000),
            // and the app's own Context throws SecurityException('packageName must match the owner uid')
            val shellContext =
                try {
                    context.createPackageContext("com.android.shell", 0)
                } catch (t: Throwable) {
                    fileLog("createPackageContext(com.android.shell) failed: $t, falling back to the app context")
                    context
                }
            fileLog("ctx package=${shellContext.packageName}")
            val dm = shellContext.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            // VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH = 1 << 6 (@hide):
            // when not declared, apps see a "-touch" configuration (no touch device) and some apps (e.g. Toutiao)
            // switch to a TV/desktop-style layout with a huge header (2026-10-11 field test: root cause of the search
            // area filling half the screen).
            //
            // VIRTUAL_DISPLAY_FLAG_PUBLIC (public API = 1) must be declared along with the trusted display (pinned down 2026-10-17):
            // without it DisplayDeviceInfo carries FLAG_PRIVATE (owner=shell 2000), and the access gate of WMS.addWindow,
            // displayContent.hasAccess(session.mUid) -> Display.hasAccess, lets only owner/system/root/UID-present into a private display,
            // so a third-party IME's (uid 10xxx) keyboard window is refused with
            // ADD_INVALID_DISPLAY(-9) and can never be added to this display (the final root cause of no keyboard when tapping the
            // "Settings" search box on the car: policy already LOCAL, token already moved, IME service already called
            // showWindow, yet the window cannot be added).
            // Making it public only relaxes window access; the ROM's "public displays auto-mirror by default" applies only when
            // OWN_CONTENT_ONLY is not declared, which we do declare, so it is unaffected. The dock display is untrusted and has no input
            // scenario, so it stays private (this also keeps unrelated windows from attaching).
            val baseFlags =
                (if (trusted) FLAG_TRUSTED or android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC else 0) or
                    FLAG_SUPPORTS_TOUCH or
                    FLAG_DESTROY_CONTENT_ON_REMOVAL or
                    android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            // Trusted displays additionally need "own display group + always unlocked":
            //  - OWN_DISPLAY_GROUP: the virtual display does not sleep with the phone's main display (frames continue
            //  after the panel is powered off);
            //  - ALWAYS_UNLOCKED: when the device is locked this display does not draw Keyguard (otherwise the car
            //  sees a lock screen/black).
            // OWN_DISPLAY_GROUP reuses ADD_TRUSTED_DISPLAY (trusted displays need it anyway); ALWAYS_UNLOCKED
            // also needs ADD_ALWAYS_UNLOCKED_DISPLAY, which some ROMs do not grant to shell and passing it throws
            // SecurityException that kills the whole display, hence the stepwise degrade-and-retry.
            var vd: android.hardware.display.VirtualDisplay? = null
            if (trusted) {
                vd =
                    createVirtualDisplayAttempt(
                        dm,
                        name,
                        width,
                        height,
                        dpi,
                        surface,
                        baseFlags or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED,
                        "trusted+own group+ALWAYS_UNLOCKED",
                    )
                if (vd == null) {
                    fileLog("$name with ALWAYS_UNLOCKED failed - degrading to own group (the ROM may not grant shell that permission)")
                    vd =
                        createVirtualDisplayAttempt(
                            dm,
                            name,
                            width,
                            height,
                            dpi,
                            surface,
                            baseFlags or FLAG_OWN_DISPLAY_GROUP,
                            "trusted+own group",
                        )
                }
                if (vd == null) {
                    fileLog("$name with OWN_DISPLAY_GROUP failed - falling back to base flags")
                    vd = createVirtualDisplayAttempt(dm, name, width, height, dpi, surface, baseFlags, "trusted base")
                }
            } else {
                // The dock display (untrusted) lands in the **default display group** by default: when the physical
                // main display is powered off/locked the whole group goes dark,
                // shown on the car as "app display fine, dock bar all black", recovering after unlock (2026-10-23 field test).
                // Same three-step degradation as the trusted display: group+unlocked -> group -> base.
                //  - AOSP clears OWN_DISPLAY_GROUP only with AUTO_MIRROR, and AUTO_MIRROR is set automatically only with
                //    PUBLIC; the dock does not declare PUBLIC, so the flag is kept;
                //  - both only require permissions (ADD_TRUSTED_DISPLAY / ADD_ALWAYS_UNLOCKED_DISPLAY) and
                //    do not change the dock's "untrusted" semantics (third-party tasks still cannot get onto it).
                vd =
                    createVirtualDisplayAttempt(
                        dm,
                        name,
                        width,
                        height,
                        dpi,
                        surface,
                        baseFlags or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED,
                        "untrusted+own group+ALWAYS_UNLOCKED",
                    )
                if (vd == null) {
                    fileLog("$name with ALWAYS_UNLOCKED failed - degrading to own group (the ROM may not grant shell that permission)")
                    vd =
                        createVirtualDisplayAttempt(
                            dm,
                            name,
                            width,
                            height,
                            dpi,
                            surface,
                            baseFlags or FLAG_OWN_DISPLAY_GROUP,
                            "untrusted+own group",
                        )
                }
                if (vd == null) {
                    fileLog(
                        "$name with OWN_DISPLAY_GROUP failed - falling back to base flags " +
                            "(this display will sleep with the main display when it powers off)",
                    )
                    vd = createVirtualDisplayAttempt(dm, name, width, height, dpi, surface, baseFlags, "untrusted")
                }
            }
            val created = vd
            val id = created?.display?.displayId ?: -1
            fileLog("createVirtualDisplay -> vd=$created id=$id")
            // Read-back check (2026-10-23 Honor field test): when the flag takes effect the Display-layer flags should include
            // ALWAYS_UNLOCKED (1 << 9); without OWN_DISPLAY_GROUP the system silently strips
            // ALWAYS_UNLOCKED (creation succeeds with no exception but the read-back lacks it), so only a read-back can reveal it.
            if (id >= 0) {
                val realFlags =
                    try {
                        dm.getDisplay(id)?.flags ?: 0
                    } catch (_: Throwable) {
                        0
                    }
                val effective = (realFlags and 0x200) != 0
                fileLog(
                    "ALWAYS_UNLOCKED read-back display.flags=0x${realFlags.toString(16)} -> " +
                        if (effective) "in effect" else "not in effect (lock screen still affects this display)",
                )
            }
            if (created == null || id < 0) {
                Log.w(TAG, "createDisplay $name -> null")
                return -1
            }
            synchronized(virtualDisplays) { virtualDisplays[id] = created }
            keepCarDisplaysAwake()
            // Only trusted displays can set the IME policy (WMS throws SecurityException for untrusted ones), and they need it:
            // the dock display hosts only its own DockActivity, no input scenario
            if (trusted) applyImePolicyLocal(id)
            Log.i(TAG, "createDisplay $name id=$id size=${width}x$height@$dpi")
            id
        } catch (t: Throwable) {
            fileLog("createDisplay $name failed: $t")
            Log.w(TAG, "createDisplay $name failed: $t")
            -1
        }
    }

    override fun resizeDisplay(
        displayId: Int,
        width: Int,
        height: Int,
        dpi: Int,
    ): Boolean {
        val vd = synchronized(virtualDisplays) { virtualDisplays[displayId] } ?: return false
        return try {
            vd.resize(width, height, dpi)
            Log.i(TAG, "resizeDisplay id=$displayId -> ${width}x$height@$dpi")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "resizeDisplay $displayId failed: $t")
            false
        }
    }

    /** Assistant package name -> uid cache (-1 = not installed). */
    private val assistantUids = HashMap<String, Int>()

    /** Created once: isAssistantListening is polled every 400 ms and built a new package context per call. */
    private val assistantAppOps by lazy {
        val shellContext =
            try {
                context.createPackageContext("com.android.shell", 0)
            } catch (_: Throwable) {
                context
            }
        shellContext.getSystemService(android.app.AppOpsManager::class.java)
    }

    private var assistantPackages = ASSISTANT_PACKAGES
    private var nextAssistantCheck = 0L

    /** Respect changes of the system assistant without querying settings on every microphone sample. */
    @Synchronized
    private fun activeAssistantPackages(): List<String> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextAssistantCheck) return assistantPackages
        nextAssistantCheck = now + 15_000L
        val pkg =
            runCatching {
                val resolver = context.contentResolver
                val service =
                    android.provider.Settings.Secure
                        .getString(resolver, "voice_interaction_service")
                        ?.takeIf { it.isNotBlank() } ?: android.provider.Settings.Secure
                        .getString(resolver, "assistant")
                service?.let {
                    android.content.ComponentName
                        .unflattenFromString(it)
                        ?.packageName
                }
            }.getOrNull()
        assistantPackages = if (pkg == null || pkg in ASSISTANT_PACKAGES) ASSISTANT_PACKAGES else listOf(pkg)
        synchronized(assistantUids) { assistantUids.clear() }
        return assistantPackages
    }

    override fun isAssistantListening(): Boolean =
        try {
            val appOps = assistantAppOps
            val packages = activeAssistantPackages()
            if (!recorderWatchStarted) startRecorderWatch()
            // A HOTWORD session may be attributed to an isolated UID rather than the Google app UID.
            activeRecorders.keys.any { it.substringAfter(':') in packages } ||
                packages.any { pkg ->
                    val uid =
                        synchronized(assistantUids) {
                            assistantUids.getOrPut(pkg) {
                                try {
                                    context.packageManager.getPackageUid(pkg, 0)
                                } catch (_: Throwable) {
                                    -1
                                }
                            }
                        }
                    uid >= 0 && ASSISTANT_MIC_OPS.any { op -> runCatching { appOps.isOpActive(op, uid, pkg) }.getOrDefault(false) }
                }
        } catch (t: Throwable) {
            fileLog("isAssistantListening failed: $t")
            false
        }

    override fun detachDisplaySurface(displayId: Int): Boolean =
        synchronized(virtualDisplays) {
            val display = virtualDisplays[displayId] ?: return@synchronized false
            runCatching { display.setSurface(null) }
                .onFailure { fileLog("detachDisplaySurface #$displayId failed: $it") }
                .isSuccess
        }

    override fun releaseDisplay(displayId: Int): Boolean {
        val vd = synchronized(virtualDisplays) { virtualDisplays.remove(displayId) }
        if (vd == null) {
            // Not in this process's map: the display was created by another (old-version) UserService process, and
            // only its creator can release it.
            // The app-side fallback is CarInputClient.reapStaleUserServices (kills the holding process).
            fileLog("releaseDisplay id=$displayId -> not held by this process (cannot be released across processes)")
            return false
        }
        return try {
            vd.release()
            Log.i(TAG, "releaseDisplay id=$displayId")
            synchronized(vdmLock) {
                val session = vdmSession
                if (session != null && session.discard(displayId)) {
                    vdmSession = null
                    runCatching { session.close() }
                }
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "releaseDisplay $displayId failed: $t")
            false
        }
    }

    /**
     * Android 14+: the same display with its own requested refresh rate (60 Hz, map and media 30 Hz, see
     * [VirtualDeviceSession.refreshRateFor]). Without one a legacy virtual display follows the phone panel, which on a
     * 120 Hz phone let a map app draw up to 120 fps nobody sees. Null when unavailable; the caller then creates it the
     * old way. A SecurityException is rethrown so the flag degrade steps still see it.
     */
    private fun createWithRefreshRate(
        dm: android.hardware.display.DisplayManager,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface,
        flags: Int,
    ): android.hardware.display.VirtualDisplay? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val config =
            runCatching {
                android.hardware.display.VirtualDisplayConfig
                    .Builder(name, width, height, dpi)
                    .setSurface(surface)
                    .setFlags(flags)
                    .setRequestedRefreshRate(VirtualDeviceSession.refreshRateFor(name))
                    .build()
            }.getOrElse {
                fileLog("createDisplay($name) refresh rate config unavailable: $it")
                return null
            }
        return dm.createVirtualDisplay(config, null, null)
    }

    /**
     * Creates a virtual display once; on failure (including SecurityException / ROM silently returning null) returns
     * null and leaves a trace.
     */
    private fun createVirtualDisplayAttempt(
        dm: android.hardware.display.DisplayManager,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface,
        flags: Int,
        label: String,
    ): android.hardware.display.VirtualDisplay? =
        try {
            fileLog("createDisplay($name) $label flags=0x${flags.toString(16)}")
            createWithRefreshRate(dm, name, width, height, dpi, surface, flags)
                ?: dm.createVirtualDisplay(name, width, height, dpi, surface, flags, null, null)
        } catch (t: Throwable) {
            fileLog("createDisplay($name) $label exception: $t")
            null
        }

    // ---- Physical main display power (true screen-off; the system stays awake) ----

    /**
     * Hardware-level power off/on of the **physical main display** (same as scrcpy `-S/--turn-screen-off`):
     * instead of pressing the power key (which locks the screen) it calls SurfaceFlinger's setDisplayPowerMode directly.
     * The system still believes the screen is on -> no lock, no Doze, and virtual displays keep producing frames.
     */
    override fun setPhysicalScreenPower(on: Boolean): Boolean {
        val ok = setPanelPower(on)
        if (ok) physicalScreenOff = !on
        fileLog("setPhysicalScreenPower($on) ok=$ok")
        return ok
    }

    /**
     * Core of panel power (merge point of two implementations, 2026-10-24):
     * the three token paths are ordered by measured pass rate (any ROM works as long as one path is usable);
     * power off/on all go through SurfaceControl.setDisplayPowerMode by reflection.
     */
    private fun setPanelPower(on: Boolean): Boolean {
        val token =
            physicalDisplayToken() ?: run {
                fileLog("setPanelPower($on) failed: no entry point gave the built-in display token")
                return false
            }
        val mode = if (on) POWER_MODE_NORMAL else POWER_MODE_OFF
        return try {
            Class
                .forName("android.view.SurfaceControl")
                .getMethod("setDisplayPowerMode", IBinder::class.java, Integer.TYPE)
                .invoke(null, token, mode)
            true
        } catch (t: Throwable) {
            fileLog("setPanelPower($on) failed: $t")
            false
        }
    }

    /**
     * Physical main display token, three paths tried in order (different ROMs remove different surfaces, trying all is the most robust):
     * 1. SurfaceControl.getInternalDisplayToken: the only one that worked on Honor A17 (SDK 37),
     *    put first (MagicOS kept this "older" API);
     * 2. DisplayControl class loader: the canonical SDK 34+ entry (same as scrcpy: classes in services.jar
     *    are visible only via ClassLoaderFactory + android_servers JNI);
     * 3. SurfaceControl.getPhysicalDisplayIds/getPhysicalDisplayToken: the old Android 11~14 entry.
     * The first physical display id is the built-in one (AOSP convention: the first array element is the default display).
     */
    // BlockedPrivateApi/DEPRECATION: this method deliberately uses hidden/deprecated APIs (the UserService runs in the shell
    // domain and is not bound by the app-layer hidden-API enforcement; the runtime behavior of the three paths is
    // confirmed on a real device).
    @android.annotation.SuppressLint("BlockedPrivateApi")
    @Suppress("DEPRECATION")
    private fun physicalDisplayToken(): IBinder? {
        // 1. getInternalDisplayToken (still kept in SurfaceControl on some ROMs)
        runCatching {
            val sc = SurfaceControl::class.java
            (sc.getDeclaredMethod("getInternalDisplayToken").invoke(null) as? IBinder)?.let {
                fileLog("token via getInternalDisplayToken")
                return it
            }
        }.onFailure { fileLog("getInternalDisplayToken entry failed: ${it.message}") }
        // 2. DisplayControl (newer systems: the methods moved out of SurfaceControl)
        displayControlClass?.let { cls ->
            runCatching {
                val ids = cls.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
                val id = ids.firstOrNull() ?: return@runCatching
                (cls.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType!!).invoke(null, id) as? IBinder)?.let {
                    fileLog("token via DisplayControl id=$id")
                    return it
                }
            }.onFailure { fileLog("DisplayControl token entry failed: ${it.message}") }
        }
        // 3. getPhysicalDisplayIds/getPhysicalDisplayToken (Android 11~14)
        runCatching {
            val sc = SurfaceControl::class.java
            val ids = sc.getDeclaredMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            val id = ids.firstOrNull() ?: return@runCatching
            (sc.getDeclaredMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, id) as? IBinder)?.let {
                fileLog("token via SurfaceControl.getPhysicalDisplayToken id=$id")
                return it
            }
        }.onFailure { fileLog("getPhysicalDisplayToken entry failed: ${it.message}") }
        return null
    }

    /** DisplayControl class loader (for true screen-off): runs only inside the Shizuku UserService (shell uid). */
    private val displayControlClass: Class<*>? by lazy {
        try {
            val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
            val create =
                factory.getDeclaredMethod(
                    "createClassLoader",
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    ClassLoader::class.java,
                    Integer.TYPE,
                    java.lang.Boolean.TYPE,
                    String::class.java,
                )
            val classpath = System.getenv("SYSTEMSERVERCLASSPATH")
            if (classpath.isNullOrEmpty()) {
                fileLog("SYSTEMSERVERCLASSPATH is empty - cannot load DisplayControl")
                return@lazy null
            }
            val loader =
                create.invoke(
                    null,
                    classpath,
                    null,
                    null,
                    ClassLoader.getSystemClassLoader(),
                    0,
                    true,
                    null,
                ) as ClassLoader
            val cls = loader.loadClass("com.android.server.display.DisplayControl")
            // The static JNI methods are registered in libandroid_servers.so; it must be loaded into this ClassLoader
            registerAndroidServersLibrary(cls)
            fileLog("DisplayControl ready")
            cls
        } catch (t: Throwable) {
            fileLog("DisplayControl load failed (SDK ${Build.VERSION.SDK_INT}): $t")
            null
        }
    }

    /**
     * Registers libandroid_servers.so's JNI into the ClassLoader of [cls] (same path as scrcpy).
     *
     * This class runs only in the Shizuku UserService (app_process of shell uid 2000) and is not subject to the app process's
     * hidden-API restrictions; lint's BlockedPrivateApi judges by the targetSdk app process, hence the exemption here.
     */
    @SuppressLint("BlockedPrivateApi")
    private fun registerAndroidServersLibrary(cls: Class<*>) {
        val loadLibrary0 =
            Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        loadLibrary0.isAccessible = true
        loadLibrary0.invoke(Runtime.getRuntime(), cls, "android_servers")
    }

    override fun ping(): Boolean = injector != null

    override fun setScreenPower(on: Boolean): Boolean {
        val ok = setPanelPower(on)
        fileLog("setScreenPower($on) ok=$ok")
        return ok
    }

    override fun diag(): String =
        "injector=" + (injector?.let { "${it.receiver.javaClass.name} ${it.method}" } ?: "null") +
            " setDisplayId=${setDisplayIdMethod != null}"

    override fun pid(): Int = android.os.Process.myPid()

    companion object {
        // StatusBarManager DISABLE_EXPAND | DISABLE_HOME | DISABLE_BACK | DISABLE_RECENT: the shade, the home / recents
        // swipe and the back gesture (gesture navigation reads the same flags), as lock task uses them. Not DISABLE_SEARCH
        // (0x02000000), which lock task adds too: it also blocks KEYCODE_ASSIST, so with the cover up the car's voice key
        // no longer opened Gemini (S24 + ChairPlay, 2026-12-22: the first press worked, the cover came up 10 s later and
        // every press after it sent the key without a Gemini window).
        private const val STATUS_BAR_DISABLE_FLAGS = 0x00010000 or 0x00200000 or 0x00400000 or 0x01000000

        // DISABLE2_QUICK_SETTINGS | DISABLE2_NOTIFICATION_SHADE
        private const val STATUS_BAR_DISABLE2_FLAGS = 0x1 or 0x4
        private const val TAG = "CarInputSvc"

        /** AudioManager.CALL_REDIRECT_PSTN (@hide). */
        private const val CALL_REDIRECT_PSTN = 1

        /** AUDIO_DEVICE_OUT_SPEAKER, the device MultiSound's setAppDevice takes. */
        private const val MULTISOUND_SPEAKER = 0x2
        private val CALL_QUIET_FILE = java.io.File("/data/local/tmp/droidcar_call_quiet")
        private val MULTISOUND_FILE = java.io.File("/data/local/tmp/droidcar_multisound")

        /** One uid per line: apps outside the declared media / game categories that played on the phone before. */
        private val PHONE_PLAYERS_FILE = java.io.File("/data/local/tmp/droidcar_phone_players")

        /** Well under the shortest screen-off timeout (15 s) that a power group dims after. */
        private const val AWAKE_INTERVAL_MS = 10_000L

        /** AudioAttributes.USAGE_CALL_ASSISTANT (@SystemApi). */
        private const val USAGE_CALL_ASSISTANT = 17

        /** InputManager.INJECT_INPUT_EVENT_MODE_ASYNC (@hide, always 0 in AOSP). */
        private const val INJECT_MODE_ASYNC = 0

        /** Self-reap patrol period: after an APK reinstall the old process exits on its own within ~15s at most (cost: one PM query). */
        private const val STALE_CHECK_INTERVAL_MS = 15_000L

        /** VIRTUAL_DISPLAY_FLAG_TRUSTED (@hide; AOSP defines = 1 << 10 = 0x400). */
        /** Apps that pop up the voice-assistant overlay: the Google app (Gemini overlay host) and the standalone Gemini app. */
        private val ASSISTANT_PACKAGES = listOf("com.google.android.googlequicksearchbox", "com.google.android.apps.bard")

        /** Mic-related AppOps (as strings; hotword is a hidden constant, but passing it as a string works just as well). */
        private val ASSISTANT_MIC_OPS = listOf("android:record_audio", "android:record_audio_hotword")

        private const val FLAG_TRUSTED = 1 shl 10

        /** VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH (@hide; AOSP defines = 1 << 6 = 0x40). */
        private const val FLAG_SUPPORTS_TOUCH = 1 shl 6

        /**
         * VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL (@hide; AOSP defines = 1 << 8 = 0x100).
         * When not declared, releasing a virtual display makes the system **move its tasks to the phone's main display**, adding
         * one map/music card to the phone's recents on every disconnect (2026-11-18 user test). When declared the tasks are destroyed
         * with the display (the process is not killed; navigation/music foreground services carry on).
         */
        private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8

        /**
         * VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP (@hide; AOSP defines = 1 << 11 = 0x800).
         * The virtual display joins its own DisplayGroup: when the phone's main display sleeps/powers off it does not go OFF with it.
         * Needs ADD_TRUSTED_DISPLAY (trusted displays need it anyway); see the check in DisplayManagerService.
         */
        private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11

        /**
         * VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED (@hide; AOSP defines = 1 << 12 = 0x1000).
         * While the device is locked this display does not show Keyguard. **Also needs ADD_ALWAYS_UNLOCKED_DISPLAY**,
         * which some ROMs do not grant to shell; createDisplay must be able to degrade and retry, or the whole display fails to be created.
         */
        private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12

        /** SurfaceControl display power modes: OFF = hardware power off, NORMAL = lit normally. */
        private const val POWER_MODE_OFF = 0
        private const val POWER_MODE_NORMAL = 2

        /** SurfaceControl display power modes (@hide; AOSP defines OFF=0 / NORMAL=2, used as a fallback when reflection fails). */
    }
}

/** Injected recording sources: MIC / VOICE_RECOGNITION / VOICE_COMMUNICATION / DEFAULT / UNPROCESSED / CAMCORDER. */
private val MIC_INJECT_PRESETS = intArrayOf(1, 6, 7, 0, 9, 5)
