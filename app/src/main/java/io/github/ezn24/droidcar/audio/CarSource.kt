package io.github.ezn24.droidcar.audio

import android.os.SystemClock
import android.view.KeyEvent
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.airplay.AirPlayClient
import io.github.ezn24.droidcar.airplay.ModeTransfer
import io.github.ezn24.droidcar.media.MediaSessionsState
import io.github.ezn24.droidcar.util.Bg

/**
 * Who plays while the car uses a source of its own. Switching a car to its radio sends changeModes TAKE for main audio and
 * nothing else (BMW i8, hatak30/cp-bridge, log of 2026-10-29); an iPhone pauses then, and asks for main audio again when
 * the music is started. DroidCar only noted the new owner: the music ran on unheard, and playing it did not bring it back.
 *
 * A TAKE does not always mean another source. The Magic-Car-Link box of issue #16 sends one with reason `InitMode` at
 * every start and another a second after its return to CarPlay, and its music plays on, so [pauses] is for cars where
 * the radio was seen to do it. Claiming needs a real pause first: a track change must not take the radio off the air.
 */
internal class CarSource(
    private val pauses: Boolean,
    private val claims: Boolean,
) {
    /** The car has main audio for good (not lent for a prompt or the reversing camera). */
    var taken = false
        private set
    private var takenAt = 0L
    private var quietSince: Long? = null

    /** The car's transfer of main audio; true = pause the phone's music now. */
    @Synchronized
    fun onTransfer(
        transfer: ModeTransfer,
        reason: String?,
        playing: Boolean,
        now: Long,
    ): Boolean {
        when (transfer) {
            ModeTransfer.TAKE -> {
                if (reason == INIT) return false
                taken = true
                takenAt = now
                quietSince = if (playing) null else now
                return pauses && playing
            }
            ModeTransfer.UNTAKE -> taken = false
            else -> Unit
        }
        return false
    }

    /** The phone's player state; true = ask for main audio again. */
    @Synchronized
    fun onPlaying(
        playing: Boolean,
        now: Long,
    ): Boolean {
        if (!taken || !claims) return false
        if (!playing) {
            if (quietSince == null) quietSince = now
            return false
        }
        val quiet = quietSince
        quietSince = null
        if (quiet == null || now - quiet < MIN_PAUSE_MS) return false
        taken = false
        return true
    }

    /** The BMW's own switch to the radio also sends play / pause: after our pause it would start the music again. */
    @Synchronized
    fun dropsKey(
        keyCode: Int,
        now: Long,
    ): Boolean = pauses && taken && keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && now - takenAt < SWITCH_KEY_MS

    companion object {
        private const val INIT = "InitMode"
        private const val MIN_PAUSE_MS = 1_000L
        private const val SWITCH_KEY_MS = 1_500L

        private class Bound(
            val client: AirPlayClient,
            val source: CarSource,
            val restart: () -> Unit,
        ) {
            val listener: () -> Unit = { playerChanged(this) }
        }

        @Volatile
        private var bound: Bound? = null

        /** [restart] sets the media stream up again where it was ended for the car's source. */
        fun attach(
            client: AirPlayClient,
            restart: () -> Unit,
        ) {
            detach()
            val b = Bound(client, CarSource(client.pausesForCarSource(), client.claimsAudioOnPlay()), restart)
            bound = b
            client.onCarAudio = { transfer, reason -> carMoved(b, transfer, reason) }
            client.audioWithCarSource = { bound === b && b.source.taken && client.pausesForCarSource() }
            MediaSessionsState.addListener(b.listener)
        }

        fun detach() {
            bound?.let {
                MediaSessionsState.removeListener(it.listener)
                it.client.onCarAudio = null
                it.client.audioWithCarSource = null
            }
            bound = null
        }

        fun dropsKey(keyCode: Int): Boolean = bound?.source?.dropsKey(keyCode, SystemClock.uptimeMillis()) == true

        private fun playing() = MediaSessionsState.nowPlaying?.playing == true

        private fun carMoved(
            b: Bound,
            transfer: ModeTransfer,
            reason: String?,
        ) {
            if (bound !== b || !b.source.onTransfer(transfer, reason, playing(), SystemClock.uptimeMillis())) return
            SessionController.appendLog("MEDIA: the car plays a source of its own - pausing the phone's music")
            Bg.run("car-source-pause") { SessionController.dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE) }
        }

        private fun playerChanged(b: Bound) {
            if (bound !== b || !b.source.onPlaying(playing(), SystemClock.uptimeMillis())) return
            Bg.run("car-source-claim") {
                if (bound !== b) return@run
                val ok = b.client.claimMainAudio()
                SessionController.appendLog("MEDIA: music started while the car had main audio - asked for it back ok=$ok")
                b.restart()
            }
        }
    }
}

/**
 * Drops the second report of one press. iDrive 6 (NBT Evo) sends every steering-wheel PLAY as two press / release pairs
 * about 20 ms apart (cp-bridge, car log of 2026-10-29): play, then pause.
 */
internal class KeyRepeatGuard(
    private val windowMs: Long = 300L,
) {
    private var lastKey = 0
    private var lastAt = Long.MIN_VALUE / 2

    @Synchronized
    fun accepts(
        keyCode: Int,
        now: Long,
    ): Boolean {
        val again = keyCode == lastKey && now - lastAt < windowMs
        lastKey = keyCode
        lastAt = now
        return !again
    }
}
