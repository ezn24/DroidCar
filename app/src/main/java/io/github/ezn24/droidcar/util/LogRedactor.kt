package io.github.ezn24.droidcar.util

/**
 * Hides what identifies a particular car or phone before a log goes into a public GitHub issue (one-tap report, user
 * decision 2026-12-07: the reporter chooses, hiding is preselected). Pure, unit tested.
 *
 * - Bluetooth addresses keep their first three bytes (the maker's prefix tells which head-unit maker it is): `A4:04:50:xx:xx:xx`.
 * - Wi-Fi network names become `<car-wifi-1>`, `<car-wifi-2>` (the same name always the same number, so a hotspot
 *   change stays visible). Names come from the caller (the session's known SSIDs) and from the log itself: quoted text
 *   on lines about Wi-Fi / hotspots, and `ssid=` values.
 * - Bluetooth device names (the car's, the target's, paired devices) become `<bt-name-1>`... ; they often carry a
 *   plate or a vehicle number ("VW BT 8047").
 *
 * IP addresses, protocol bytes and timings stay: they are what a connection problem is solved from.
 */
object LogRedactor {
    private val MAC = Regex("""\b([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){2})(?::[0-9A-Fa-f]{2}){3}\b""")
    private val WIFI_LINE = Regex("""(?i)wi-?fi|wlan|hotspot|ssid""")
    private val QUOTED = Regex(""""([^"\n]{1,32})"""")
    private val SSID_FIELD = Regex("""(?i)\bssid=([^\s;,)"]{1,32})""")

    /** Quoted strings that are not network names (status words of our own lines). */
    private val NOT_A_NAME = setOf("<unknown ssid>", "none", "null", "not connected")

    fun redact(
        text: String,
        ssids: Collection<String> = emptyList(),
        deviceNames: Collection<String> = emptyList(),
    ): String {
        val wifi = LinkedHashSet<String>()
        ssids.forEach { addName(wifi, it) }
        for (line in text.lineSequence()) {
            if (!WIFI_LINE.containsMatchIn(line)) continue
            QUOTED.findAll(line).forEach { addName(wifi, it.groupValues[1]) }
            SSID_FIELD.findAll(line).forEach { addName(wifi, it.groupValues[1]) }
        }
        val devices = LinkedHashSet<String>()
        deviceNames.forEach { addName(devices, it) }
        devices.removeAll(wifi)

        val replacements = ArrayList<Pair<String, String>>()
        wifi.forEachIndexed { i, name -> replacements += name to "<car-wifi-${i + 1}>" }
        devices.forEachIndexed { i, name -> replacements += name to "<bt-name-${i + 1}>" }
        // Longest first: "My VW 8047 5 GHz" before a shorter name it contains
        replacements.sortByDescending { it.first.length }

        var out = MAC.replace(text) { "${it.groupValues[1]}:xx:xx:xx" }
        for ((name, placeholder) in replacements) out = out.replace(name, placeholder)
        return out
    }

    private fun addName(
        into: MutableSet<String>,
        raw: String?,
    ) {
        val name = raw?.trim() ?: return
        // Too short to replace safely ("Car" would hit every "CarPlay"), or not a name at all
        if (name.length < 4 || name.lowercase() in NOT_A_NAME) return
        if (name.none { it.isLetterOrDigit() }) return
        if (MAC.matches(name)) return
        into += name
    }
}
