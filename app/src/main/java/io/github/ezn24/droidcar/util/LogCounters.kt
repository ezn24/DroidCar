package io.github.ezn24.droidcar.util

/** Keep diagnostic counters from becoming GitHub issue references when pasted as plain text. */
internal object LogCounters {
    private val counter =
        Regex(
            """\b(frame|key|retry|attempt|keepAlive|ping|reply|feedback|msg|artwork|task|display|area|maneuver|guidance|data|resync|detachDisplaySurface|tx\(control channel\)) #(\d+)\b""",
        )
    private val parenthesized = Regex("""\(#(\d+)\b""")
    private val parameter = Regex("""(?<!\S)#(\d+)(?==|\(\d+B\))""")

    private val slot = Regex("""(?<!\S)#(\d+)(?=\(-?\d+,-?\d+\))""")
    private val display = Regex("""(opened on |: |; )#(\d+)(?= [^ ]+ t\d+| as car UI|: )""")

    fun format(text: String): String {
        if ('#' !in text) return text
        val labels = counter.replace(text, "$1=$2")
        val numbered = parenthesized.replace(labels, "(count=$1")
        val params = parameter.replace(numbered, "param[$1]")
        val touches = slot.replace(params, "slot=$1")
        return display.replace(touches, "$1display=$2").replace("removeTasks: #", "removeTasks: task=")
    }
}
