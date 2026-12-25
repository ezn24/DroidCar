package io.github.ezn24.droidcar.audio

/**
 * Whether the phone's own call output is silenced while the car plays the far end. Recording the far end does not take it
 * off the earpiece, so a call was heard on both (owner, S24 + ChairPlay, 2026-12-24). It is silenced only once far-end
 * sound has arrived, and given back for the rest of the call when nothing but zeros follows for [LOST_MS]: a phone may
 * apply it before the point we record at, and a call nobody hears is worse than one heard twice. Sound that still arrives
 * [PROOF_MS] after it shows that this phone does not: from then on silence is a pause in the call (a weather line paused
 * for 3 s and got its sound back on the earpiece, S24, 2026-12-25).
 */
internal class CallQuiet {
    enum class Step { NONE, MUTE, UNMUTE }

    private var muted = false
    private var givenUp = false
    private var proven = false
    private var lastSoundAt = 0L
    private var mutedAt = 0L

    fun next(
        sound: Boolean,
        now: Long,
    ): Step {
        if (sound) lastSoundAt = now
        if (givenUp) return Step.NONE
        if (!muted) {
            if (!sound) return Step.NONE
            muted = true
            mutedAt = now
            return Step.MUTE
        }
        if (sound && now - mutedAt >= PROOF_MS) proven = true
        if (proven || now - lastSoundAt < LOST_MS) return Step.NONE
        givenUp = true
        return Step.UNMUTE
    }

    companion object {
        const val LOST_MS = 3_000L

        /** Longer than what was recorded before it can still be on its way. */
        const val PROOF_MS = 1_000L

        /**
         * The audio HAL's own switch for the earpiece of a cellular call, null where none is known. Muting the voice call
         * stream does not do it: One UI reports it muted and plays on at full volume (S24, 2026-12-25; Galaxy A73,
         * amirwmr/tether #13), and on other Qualcomm phones it also silences what is played into the call (#37 there).
         *  - Samsung with a Qualcomm chip: the voice Rx device mute of Qualcomm's HAL, after the point the call is recorded
         *    at. Silent at once in a real call on a Galaxy A73 (tether 1.3.7).
         *  - Samsung with its own chip: One UI's receive control (tether, Galaxy A54).
         * Every phone also gets the lowest call volume, which is quiet but not silent (minimum 1).
         */
        fun earpieceKey(
            manufacturer: String,
            qualcomm: Boolean,
            off: Boolean,
        ): String? =
            when {
                !manufacturer.equals("samsung", ignoreCase = true) -> null
                qualcomm -> "device_mute=$off;direction=rx"
                else -> "l_voice_rx_control_mode=${if (off) 1 else 0}"
            }
    }
}
