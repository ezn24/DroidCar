package io.github.ezn24.droidcar.bt.capture

/**
 * The connection lines of `dumpsys bluetooth_manager` about one device. Two histories are in there: Android's own (who opened
 * each link, why it ended, RFCOMM channels) and, on Samsung, one of its Java side (`12-09 09:29:45.948--...`, seen on an S24).
 * Lines are taken as they are, when they carry the device's address, a time and a word about a connection. Addresses become
 * `car` or `device 1`; names, quoted texts and long numbers are left out. No Android types, unit tested.
 */
internal object BluetoothHistory {
    private val ADDRESS = Regex("""(?i)(?<![0-9a-fx])(?:(?:xx|[0-9a-f]{2}):){4}([0-9a-f]{2}:[0-9a-f]{2})(?![0-9a-f:])""")
    private val TIME = Regex("""(\d{2}-\d{2}) (\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?)""")
    private val WORDS = Regex("""(?i)connect|initiat|bond|pair|sdp|rfcomm|refus|reject|encrypt|authent""")

    /**
     * Steps of the calls and music profiles, and channels that are not RFCOMM (type 3: contacts and messages). On the S24 they
     * were most of the log, and the numbered ones (`rec[3]`) came again with a new number at every reading (2026-12-09).
     */
    private val NOISE =
        Regex(
            """\brec\[\d+]|A2DPSM|HFSM|HFIF|PP-connect|AdapterProp|\[From Service]|type::3|Pairing state changed|Encryption success""",
        )
    private val NAMES = Regex("""(?i)\b(?:name|alias|number|title|artist)\s*[:=]""")
    private val QUOTED = Regex("\"[^\"]*\"")
    private val UUID = Regex("""(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b""")
    private val LONG_NUMBER = Regex("""\+?\d{7,}""")
    private val SPACES = Regex("""\s+""")

    /** What a car sent over the hands-free channel: the command alone, its arguments can be anything. */
    private val AT_TEXT = Regex("valString=([+A-Z]*)[^,]*")
    private val REASON = Regex("""reason is (\d+)""")

    /** Lines that say who opened a link or why it ended: the ones worth most, and the first to keep. */
    private val KEY = Regex("""(?i)initiat|reason|connection (?:request|successful|failed|opened|closed)""")
    private const val MAX_KEY = 80
    private const val MAX_OTHER = 60

    /**
     * [peer] = the car's address; null = every device, numbered in order of appearance. [since] = `MM-dd HH:mm:ss`, older lines
     * are left out. Sorted by time.
     */
    fun lines(
        dump: String,
        peer: String?,
        since: String? = null,
    ): List<String> {
        val wanted = peer?.takeLast(TAIL)?.uppercase()
        val devices = LinkedHashMap<String, String>()
        val found = LinkedHashMap<String, String>()
        for (raw in dump.lineSequence()) {
            val address =
                ADDRESS
                    .find(raw)
                    ?.groupValues
                    ?.get(1)
                    ?.uppercase() ?: continue
            if (wanted != null && address != wanted) continue
            if (!WORDS.containsMatchIn(raw) || NAMES.containsMatchIn(raw) || NOISE.containsMatchIn(raw)) continue
            val time = TIME.find(raw)?.let { "${it.groupValues[1]} ${it.groupValues[2]}" } ?: continue
            if (since != null && time < since) continue
            val label = if (wanted != null) "car" else devices.getOrPut(address) { "device ${devices.size + 1}" }
            found.putIfAbsent(clean(raw, label), time)
        }
        val sorted = found.entries.sortedBy { it.value }.map { it.key }
        val (key, other) = sorted.partition { KEY.containsMatchIn(it) }
        val keep = (key.takeLast(MAX_KEY) + other.takeLast(MAX_OTHER)).toSet()
        return sorted.filter { it in keep }
    }

    /** How many of [lines] come from Android's own history and say which side opened the link. */
    fun initiatorLines(lines: List<String>): Int = lines.count { "initiated" in it }

    private fun clean(
        raw: String,
        label: String,
    ): String =
        raw
            .replace(ADDRESS, label)
            .replace(AT_TEXT) { "valString=${it.groupValues[1]}" }
            .replace(QUOTED, "\"\"")
            .replace(UUID) { "<${service(it.value)}>" }
            .replace(LONG_NUMBER, "#")
            .replace(REASON) { m -> "${m.value} (${HciCapture.reason(m.groupValues[1].toInt())})" }
            // Android writes this line before it asks the car, so it also stands in front of a refusal
            .replace("RFCOMM Connection opened", "RFCOMM asked for by the phone")
            .replace(SPACES, " ")
            .trim()
            .take(MAX_LENGTH)

    private fun service(uuid: String): String =
        HciCapture.serviceName(
            uuid
                .replace("-", "")
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray(),
        )

    /** The last two bytes: Android hides the others in most places. */
    private const val TAIL = 5
    private const val MAX_LENGTH = 300
}
