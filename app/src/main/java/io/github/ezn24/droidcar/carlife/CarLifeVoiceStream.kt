/*
 * Message order ported from FT (https://github.com/OneAboveAll1964/ft-app), Copyright 2026 OneAboveAll1964,
 * licensed under the Apache License, Version 2.0; see NOTICE. Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carlife

/**
 * One of CarLife's voice channels, so the car lowers its music for it: [Line.NAVI] carries spoken directions and
 * notification sounds, [Line.VR] the assistant's replies. A prompt is module on, INIT, PCM, and after [QUIET_MS] of
 * silence END, module off (Baidu's guide V2.1.1, 10.4.3 and 10.5.3.4). One thread feeds it.
 */
internal class CarLifeVoiceStream(
    private val line: Line,
    private val ready: () -> Boolean,
    private val send: (serviceId: Int, payload: ByteArray) -> Unit,
    private val speaking: (Boolean) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    enum class Line(
        val channel: Int,
        val init: Int,
        val data: Int,
        val end: Int,
    ) {
        NAVI(CarLifeProtocol.CH_TTS, CarLifeProtocol.TTS_INIT, CarLifeProtocol.TTS_DATA, CarLifeProtocol.TTS_END),
        VR(CarLifeProtocol.CH_VR, CarLifeProtocol.VR_AUDIO_INIT, CarLifeProtocol.VR_AUDIO_DATA, CarLifeProtocol.VR_AUDIO_STOP),
    }

    private var open = false
    private var lastVoiceAt = 0L

    /** False when the car does not have this channel up: the caller sends the sound another way. */
    fun frame(
        pcm: ByteArray,
        voice: Boolean,
    ): Boolean {
        if (!open && !voice) return true
        if (!open) {
            if (!ready()) return false
            speaking(true)
            send(line.init, INIT)
            open = true
        }
        if (voice) {
            lastVoiceAt = clock()
        } else if (clock() - lastVoiceAt >= QUIET_MS) {
            open = false
            send(line.end, ByteArray(0))
            speaking(false)
            return true
        }
        // A full queue drops this packet: a prompt must stay in real time
        send(line.data, pcm)
        return true
    }

    companion object {
        /** The rate Baidu's integration guide (V2.1.1) gives for both. */
        const val SAMPLE_RATE = 16_000
        const val QUIET_MS = 1_500L
        val INIT: ByteArray =
            ProtoWriter()
                .int32(1, SAMPLE_RATE)
                .int32(2, 1)
                .int32(3, 16)
                .toByteArray()
    }
}
