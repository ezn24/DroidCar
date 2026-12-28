package io.github.ezn24.droidcar.util

/**
 * Hides what identifies a particular car or phone before a log leaves the app: report, export and copy alike (hiding is
 * the default, 2026-12-28; before, only the report did it and exported logs went into public issues as they were).
 * Passwords, vehicle numbers and positions never get into the log at all ([LogSecrets]). Pure, unit tested.
 *
 * - Bluetooth addresses keep their first three bytes (the maker's prefix tells which head-unit maker it is): `A4:04:50:xx:xx:xx#1`, and
 *   a number, so that two units of one maker stay apart.
 * - Wi-Fi network names become `<car-wifi-1>`, `<car-wifi-2>` (the same name always the same number, so a hotspot
 *   change stays visible). Names come from the caller (the session's known SSIDs) and from the log itself: quoted text
 *   on lines about Wi-Fi / hotspots, and `ssid=` values.
 * - Bluetooth device names (the car's, the target's, paired devices) become `<bt-name-1>`... ; they often carry a
 *   plate or a vehicle number ("VW BT 8047").
 *
 * - The same names and addresses inside byte dumps, vehicle numbers, song titles, and texts read from map screens.
 *
 * IP addresses, protocol bytes and timings stay: they are what a connection problem is solved from.
 */
object LogRedactor {
    private val MAC = Regex("""\b([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){2})(?::[0-9A-Fa-f]{2}){3}\b""")
    private val WIFI_LINE = Regex("""(?i)wi-?fi|wlan|hotspot|ssid""")
    private val QUOTED = Regex(""""([^"\n]{1,32})"""")
    private val SSID_FIELD = Regex("""(?i)\bssid=([^;,)"\n]{1,32}?)(?=\s+\w+=|\s+-\s|[;,)"]|\s*$)""")
    private val TITLE = Regex("""((?:MEDIA|MEDIA-CAR): )(?:(.*? <- )".*" / ".*?"(?= status=)|.+ - .+(?= playing=))""")
    private val SCREEN_TEXT = Regex("""(NAV-DUMP: .*?text=).*? desc=.*? (?=\[|-?\d+,)""")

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

        val macs = LinkedHashMap<String, Int>()
        MAC.findAll(text).forEach { macs.getOrPut(it.value.uppercase()) { macs.size + 1 } }
        // In byte dumps: as text, and addresses also as six bytes
        val dumped = LinkedHashSet<String>()
        replacements.forEach { (name, _) -> dumped += hex(name.toByteArray(Charsets.UTF_8)) }
        for (mac in macs.keys) {
            dumped += hex(mac.toByteArray())
            dumped += hex(mac.lowercase().toByteArray())
            dumped += mac.lowercase().replace(':', ' ')
        }
        var out =
            text.lineSequence().joinToString("\n") { line ->
                var l = line
                if (HEX_LINE.containsMatchIn(l)) {
                    for (bytes in dumped) {
                        l = l.replace(bytes, bytes.replace(BYTE, "78"))
                        val tight = bytes.replace(" ", "")
                        l = l.replace(tight, "78".repeat(tight.length / 2))
                    }
                }
                l = TITLE.replace(l) { "${it.groupValues[1]}${it.groupValues[2]}<title>" }
                SCREEN_TEXT.replace(l) { "${it.groupValues[1]}<text> desc=<text> " }
            }
        out = MAC.replace(out) { "${it.groupValues[1]}:xx:xx:xx#${macs[it.value.uppercase()] ?: 0}" }
        out = LogSecrets.VIN.replace(out, "<vin>")
        for ((name, placeholder) in replacements) out = out.replace(name, placeholder)
        return out
    }

    private val HEX_LINE = Regex("""(?:[0-9a-f]{2} ){5}|[0-9a-f]{12}""")
    private val BYTE = Regex("[0-9a-f]{2}")

    private fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02x".format(it) }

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
