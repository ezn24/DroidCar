package io.github.ezn24.droidcar.assist

internal data class GeminiMic(
    val x: Int,
    val y: Int,
    val listening: Boolean,
)

private val node = Regex("""^( +)\S+\{\w+ (\S+) \S+ (-?\d+),(-?\d+)-(-?\d+),(-?\d+)""")
private const val FLOATY =
    "com.google.android.googlequicksearchbox/" +
        "com.google.android.apps.search.assistant.surfaces.voice.robin.ui.floaty.activity.FloatyActivity"

private data class Box(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val visible: Boolean,
    val mic: Boolean,
)

/** Parse only Gemini's foreground view hierarchy. Android reports child bounds relative to the parent. */
internal fun geminiMic(
    tree: String,
    display: Int,
): GeminiMic? {
    if (display <= 0) return null
    val stack = mutableListOf<Box>()
    var target = false
    var resumed = false
    var hierarchy = false
    var listening = false
    for (line in tree.lineSequence()) {
        val text = line.trimStart()
        if (text.startsWith("ACTIVITY ")) {
            target = text.startsWith("ACTIVITY $FLOATY ") && " displayId=$display(" in text
            resumed = false
            hierarchy = false
            stack.clear()
            listening = false
            continue
        }
        if (!target) continue
        if ("mResumed=true mStopped=false mFinished=false" in text) resumed = true
        if (text == "View Hierarchy:") hierarchy = true
        if (!resumed || !hierarchy) continue

        val match = node.find(line) ?: continue
        val (spaces, flags, l, y, r, b) = match.destructured
        val depth = (spaces.length - 6) / 2
        if (spaces.length % 2 != 0 || depth !in 0..stack.size) return null
        if (depth == 0 && !text.startsWith("com.android.internal.policy.DecorView{")) return null
        while (stack.size > depth) stack.removeAt(stack.lastIndex)
        val parent = stack.lastOrNull()
        val left = parent?.left ?: 0
        val top = parent?.top ?: 0
        val id = text.substringAfter(" app:id/", "").substringBefore('}').substringBefore(' ')
        val visible = flags.startsWith("V") && parent?.visible != false
        val box =
            Box(
                left + (l.toIntOrNull() ?: return null),
                top + (y.toIntOrNull() ?: return null),
                left + (r.toIntOrNull() ?: return null),
                top + (b.toIntOrNull() ?: return null),
                visible,
                id == "assistant_robin_floaty_single_line_mic_button",
            )
        stack.add(box)
        if (!visible) continue
        if (id == "assistant_robin_floaty_single_line_voice_wave_view") listening = true
        if (id != "assistant_robin_mic_button" || stack.none { it.mic }) continue
        if (flags.getOrNull(2) != 'E' || flags.getOrNull(6) != 'C') return null
        val x = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        if (stack.any { x !in it.left until it.right || cy !in it.top until it.bottom }) return null
        return GeminiMic(x, cy, listening)
    }
    return null
}

internal fun allowGeminiTap(
    routes: String,
    listening: Boolean,
): Boolean {
    if (listening) return false
    return routes.isBlank() || routes.split(", ").all { it.startsWith("com.google.android.googlequicksearchbox source=1999 ") }
}

internal const val GOOGLE_APP = "com.google.android.googlequicksearchbox"

/**
 * Google records for a question asked with "OK Google": its HOTWORD session, which the list of recorders ([routes], see
 * `ICarInput.recorderRoutes`) does not show on the S24 or shows as source 1999. The car's microphone cannot be given to
 * it, and with the injection running beside it Gemini heard nothing (2026-12-25). An unreadable list counts as no.
 */
internal fun hotwordOnlyRecording(routes: String?): Boolean =
    routes != null &&
        !routes.startsWith("unknown") &&
        routes.split(", ").none { it.startsWith("$GOOGLE_APP source=") && !it.startsWith("$GOOGLE_APP source=1999 ") }
