package io.github.ezn24.droidcar.airplay

/** Reads the car's `requestSiri` command (siriAction: 1 = Prewarm, 2 = ButtonDown, 3 = ButtonUp; CarPlayStation). */
internal object VoiceKey {
    const val PREWARM = 1
    const val BUTTON_DOWN = 2
    const val BUTTON_UP = 3

    /**
     * Whether this command is the press that wakes the assistant. A command without siriAction counts (older senders
     * send none). A release after a prewarm counts only for cars that never send ButtonDown
     * ([io.github.ezn24.droidcar.HeadUnitProfile.voiceKeyOnRelease]): elsewhere a prewarm + release is the car opening
     * its own assistant (Jetour T-1, issue #9).
     */
    fun isPress(
        action: Int?,
        previous: Int?,
        releaseCounts: Boolean,
    ): Boolean = action == null || action == BUTTON_DOWN || (releaseCounts && action == BUTTON_UP && previous == PREWARM)
}
