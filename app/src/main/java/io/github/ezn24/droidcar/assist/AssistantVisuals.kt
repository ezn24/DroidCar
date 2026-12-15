package io.github.ezn24.droidcar.assist

/** Persist stable names so additional providers can use the same presentation modes. */
internal enum class AssistantMode { OFF, GLOW, NATIVE }

internal fun assistantMode(
    saved: String?,
    legacy: Boolean?,
): AssistantMode = AssistantMode.entries.firstOrNull { it.name == saved } ?: if (legacy == false) AssistantMode.OFF else AssistantMode.GLOW

/** Only observed signals. A visible window after mic release does not prove that speech is playing. */
internal enum class AssistantPhase { IDLE, REQUESTED, LISTENING, ACTIVE }

internal fun assistantPhase(
    requested: Boolean,
    listening: Boolean,
    visible: Boolean,
): AssistantPhase =
    when {
        listening -> AssistantPhase.LISTENING
        visible -> AssistantPhase.ACTIVE
        requested -> AssistantPhase.REQUESTED
        else -> AssistantPhase.IDLE
    }

/** Immutable snapshot shared with the compositor. No provider, window or audio access on the GL thread. */
internal data class AssistantGlow(
    val phase: AssistantPhase = AssistantPhase.IDLE,
    val changedAt: Long = 0,
    val initial: Float = 0f,
) {
    fun change(
        next: AssistantPhase,
        now: Long,
    ): AssistantGlow = if (next == phase) this else AssistantGlow(next, now, intensity(now))

    fun intensity(now: Long): Float {
        val target =
            when (phase) {
                AssistantPhase.IDLE -> 0f
                AssistantPhase.REQUESTED -> 0.72f
                AssistantPhase.LISTENING -> 1f
                AssistantPhase.ACTIVE -> 0.58f
            }
        val duration = if (phase == AssistantPhase.IDLE) 360f else 240f
        val x = ((now - changedAt) / duration).coerceIn(0f, 1f)
        return initial + (target - initial) * x * x * (3f - 2f * x)
    }
}

/** Samsung records two independent sessions. An overlapping DSP event must not restart dictation. */
internal fun googleHotwordOnly(events: String): Boolean {
    val active = mutableMapOf<String, String>()
    for (line in events.lineSequence()) {
        if (!line.endsWith("pack:com.google.android.googlequicksearchbox")) continue
        if (!line.contains(" session:") || !line.contains(" src:")) continue
        val session = line.substringAfter(" session:").substringBefore(' ')
        val source = line.substringAfter(" src:").substringBefore(' ')
        if (" rec stop " in line || "not silenced" !in line) {
            active.remove(session)
        } else if (" rec start " in line || " rec update " in line) {
            active[session] = source
        }
    }
    return active.isNotEmpty() && active.values.all { it == "HOTWORD" }
}

/** Keep the last clean projection textures until the display move animation settles. */
internal fun assistantHoldDeadline(
    now: Long,
    previous: Long,
    moved: Boolean,
): Long = if (moved) minOf(previous, now + 400L) else now + 1800L
