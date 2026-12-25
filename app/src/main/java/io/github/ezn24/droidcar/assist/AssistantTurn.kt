package io.github.ezn24.droidcar.assist

/**
 * What the assistant is doing, in the driver's terms. Its chimes alone did not tell whether it had heard anything, had
 * stopped listening or was working on the answer (owner, 2026-12-25). Only from signals we observe: its microphone, the
 * car's voice we feed it, and its reply. It cannot know what was understood.
 */
internal enum class AssistantNote {
    NONE,

    /** Called, or being switched from the phone's microphone to the car's: talking now would be lost. */
    PREPARING,

    /** Listening, nothing said yet. */
    SPEAK,

    /** Listening, and the car's microphone carried a voice. */
    HEARING,

    /** Stopped listening after a voice. */
    THINKING,

    /** Stopped listening and no voice had arrived. */
    NOT_HEARD,

    /** A voice arrived and the conversation ended without a reply. */
    NO_ANSWER,

    /** The phone reaches no server: Gemini cannot answer, whatever it hears. */
    OFFLINE,
    ANSWERING,
}

/** Follows one conversation; times are uptime, 0 = never. One thread feeds it. */
internal class AssistantTurn {
    data class Signals(
        val preparing: Boolean,
        val listening: Boolean,
        val replying: Boolean,
        /** Last sound frame from the car's microphone and last voice in it, see [VoiceLevel]; 0 on the phone's own. */
        val micAt: Long,
        val voiceAt: Long,
        /** The system says that the assistant has closed the conversation. */
        val over: Boolean = false,
        val offline: Boolean = false,
    )

    private var listeningSince = 0L
    private var ended = AssistantNote.NONE
    private var endedAt = 0L

    fun reset() {
        listeningSince = 0L
        ended = AssistantNote.NONE
    }

    fun next(
        s: Signals,
        now: Long,
    ): AssistantNote {
        if (s.preparing) {
            reset()
            return AssistantNote.PREPARING
        }
        if (s.listening) {
            if (listeningSince == 0L) listeningSince = now
            ended = AssistantNote.NONE
            if (s.offline) return AssistantNote.OFFLINE
            return if (s.voiceAt >= listeningSince) AssistantNote.HEARING else AssistantNote.SPEAK
        }
        if (s.replying) {
            reset()
            return AssistantNote.ANSWERING
        }
        if (listeningSince != 0L) {
            // On the phone's own microphone nothing passes through here, but Gemini gives up on silence after 10 s
            val silent =
                if (s.micAt >= listeningSince) s.voiceAt < listeningSince else now - listeningSince in GAVE_UP_MS
            ended = if (silent) AssistantNote.NOT_HEARD else AssistantNote.THINKING
            endedAt = now
            listeningSince = 0L
        }
        if (ended == AssistantNote.THINKING && (s.over || s.offline)) {
            ended = AssistantNote.NO_ANSWER
            endedAt = now
        }
        if (s.offline && ended != AssistantNote.NONE) ended = AssistantNote.OFFLINE
        val shownFor = if (ended == AssistantNote.THINKING) THINKING_MS else NOT_HEARD_MS
        if (now - endedAt >= shownFor) ended = AssistantNote.NONE
        return ended
    }

    companion object {
        const val NOT_HEARD_MS = 4_000L

        /** Three questions it did not hear ended after 10.1, 10.4 and 10.4 s (S24, 2026-12-25), seen 0.4 s apart. */
        val GAVE_UP_MS = 9_300L..11_300L

        /** Gemini began its answer 3.3 and 4.3 s after listening (S24, 2026-12-24). */
        const val THINKING_MS = 12_000L
    }
}

/**
 * Tells a sentence from a chime in one stream of frames: true from [minMs] of sound on, with gaps up to [gapMs]
 * bridged.
 */
internal class SustainedSound(
    private val minMs: Long,
    private val gapMs: Long,
) {
    private var since = 0L
    private var lastAt = 0L

    fun feed(
        sound: Boolean,
        now: Long,
    ): Boolean {
        if (sound) {
            if (since == 0L || now - lastAt > gapMs) since = now
            lastAt = now
        }
        return sound && now - since >= minMs
    }
}
