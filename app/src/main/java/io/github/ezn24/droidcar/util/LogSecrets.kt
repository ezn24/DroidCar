package io.github.ezn24.droidcar.util

/**
 * Takes out of a log line what no connection problem needs and what must not reach a public issue: the hotspot's name and
 * password, the vehicle number, the serial number, positions, song titles, places and callers. The text lines never had
 * the password (`psk=***`), but the byte dump right below them did (`RAW rx`, 0x5703), and logs are attached to public
 * issues (owner's decision, 2026-12-28).
 *
 * Runs on every line before it is written ([io.github.ezn24.droidcar.SessionController.appendLog]) and again over the
 * whole text on export, for lines written by older versions. Masked bytes become `x` (78), the length stays, and the last
 * masked byte keeps the sum of what was there, so that a link frame's checksum still holds and the log can be replayed
 * (`tools/extract_car_fixtures.py`). Running it twice changes nothing. Bluetooth addresses and names are left to
 * [LogRedactor], since a full log may need them.
 */
internal class LogSecrets {
    /** What is left of a message whose beginning was in an earlier dump of the same direction. */
    private class Direction {
        var hiddenBytesLeft = 0
        var tail = ByteArray(0)
    }

    private val rx = Direction()
    private val tx = Direction()

    @Synchronized
    fun clean(line: String): String {
        if (HINTS.none { it in line }) return line
        val direction =
            when {
                "RAW rx: " in line -> rx
                "RAW tx: " in line -> tx
                else -> null
            }
        val id =
            if (direction == null) {
                MESSAGE_ID
                    .find(line)
                    ?.groupValues
                    ?.get(1)
                    ?.toInt(16)
            } else {
                null
            }
        return HEX.replace(line) { match ->
            val spaced = ' ' in match.value
            val bytes = parse(match.value)
            if (direction != null) {
                stream(direction, bytes)
            } else {
                if (id != null) hideBody(bytes, 0, bytes.size, id)
                hidePatterns(bytes)
            }
            bytes.joinToString(if (spaced) " " else "") { "%02x".format(it) }
        }
    }

    private fun stream(
        direction: Direction,
        bytes: ByteArray,
    ) {
        val seen = direction.tail.size
        val all = direction.tail + bytes
        direction.tail = bytes.copyOfRange(maxOf(0, bytes.size - HEADER + 1), bytes.size)
        var at = seen
        if (direction.hiddenBytesLeft > 0) {
            val hidden = minOf(direction.hiddenBytesLeft, bytes.size)
            hide(all, seen, seen + hidden)
            direction.hiddenBytesLeft -= hidden
            at += hidden
        }
        var i = if (at == seen) 0 else at
        while (i + HEADER <= all.size) {
            val length = u16(all, i + 2)
            val id = u16(all, i + 4)
            if (all[i] != MARK || all[i + 1] != MARK || length < HEADER || id !in STRINGS && id !in WHOLE && id != IDENTIFICATION) {
                i++
                continue
            }
            val end = i + length
            hideBody(all, maxOf(i + HEADER, seen), minOf(end, all.size), id)
            // The rest comes in the next dump, with a link header and checksum of its own in between
            if (end > all.size && id != IDENTIFICATION) direction.hiddenBytesLeft = end - all.size + LINK_OVERHEAD
            i = minOf(end, all.size)
        }
        hidePatterns(all, seen)
        all.copyInto(bytes, 0, seen)
    }

    private fun hideBody(
        b: ByteArray,
        from: Int,
        to: Int,
        id: Int,
    ) {
        when (id) {
            in WHOLE -> hide(b, from, to)
            in STRINGS -> hideStrings(b, from, to)
            IDENTIFICATION -> params(b, from, to) { param, start, end -> if (param == SERIAL_NUMBER) hide(b, start, end) }
        }
    }

    /** Every readable value except addresses: the name and password, also inside a group (0x4301). */
    private fun hideStrings(
        b: ByteArray,
        from: Int,
        to: Int,
    ) {
        params(b, from, to) { _, start, end ->
            val text = String(b, start, end - start, Charsets.ISO_8859_1).trimEnd('\u0000')
            when {
                text.length < 2 || text.matches(ADDRESS) -> Unit
                nested(b, start, end) -> hideStrings(b, start, end)
                else -> hide(b, start, end)
            }
        }
    }

    private fun nested(
        b: ByteArray,
        from: Int,
        to: Int,
    ): Boolean {
        var i = from
        while (i + PARAM <= to) {
            val length = u16(b, i)
            if (length < PARAM || i + length > to) return false
            i += length
        }
        return i == to
    }

    private inline fun params(
        b: ByteArray,
        from: Int,
        to: Int,
        each: (id: Int, start: Int, end: Int) -> Unit,
    ) {
        var i = from
        while (i + PARAM <= to) {
            val length = u16(b, i)
            if (length < PARAM) return
            each(u16(b, i + 2), i + PARAM, minOf(i + length, to))
            i += length
        }
    }

    /** Vehicle numbers and NMEA sentences, wherever they are. */
    private fun hidePatterns(
        b: ByteArray,
        from: Int = 0,
    ) {
        val text = String(b, Charsets.ISO_8859_1)
        VIN.findAll(text).forEach { hide(b, maxOf(it.range.first, from), it.range.last + 1) }
        NMEA.findAll(text).forEach { hide(b, maxOf(it.range.first, from), it.range.last + 1) }
    }

    private fun hide(
        b: ByteArray,
        from: Int,
        to: Int,
    ) {
        if (from >= to) return
        var sum = 0
        for (i in from until to) {
            sum += b[i]
            b[i] = HIDDEN
        }
        b[to - 1] = (sum - HIDDEN * (to - from - 1)).toByte()
    }

    companion object {
        private const val MARK = 0x40.toByte()
        private const val HIDDEN = 0x78.toByte()
        private const val HEADER = 6
        private const val PARAM = 4
        private const val LINK_OVERHEAD = 16
        private const val IDENTIFICATION = 0x1D01
        private const val SERIAL_NUMBER = 3

        /** Accessory Wi-Fi configuration and the CarPlay start with its wireless group. */
        private val STRINGS = setOf(0x5703, 0x4301)

        /** Now playing, route guidance (road names, destination), calls, the phone's name, positions. */
        private val WHOLE = setOf(0x5001, 0x5201, 0x5202, 0x4155, 0x4158, 0x4171, 0x4E09, 0xFFFB)

        private val HINTS = listOf("RAW rx: ", "RAW tx: ", "hex=", "raw body", "params: #")
        private val MESSAGE_ID = Regex("""0x([0-9a-fA-F]{4})\b""")
        private val HEX = Regex("""\b[0-9a-f]{2}(?: [0-9a-f]{2}){5,}\b|\b(?:[0-9a-f]{2}){12,}""")
        private val ADDRESS = Regex("""\d{1,3}(?:\.\d{1,3}){3}|[0-9A-Fa-f:]*:[0-9A-Fa-f:]*(?:%\w+)?""")
        private val NMEA = Regex("""\$(?:G[A-Z]|PASCD)[A-Z]{0,3},[^*\r\n]*""")

        /** 17 characters without I, O and Q, with several letters and digits, on their own. */
        val VIN =
            Regex(
                """(?<![A-Za-z0-9])(?=[A-Z0-9]*\d[A-Z0-9]*\d[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z][A-Z0-9]*[A-Z])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])""",
            )

        /** A whole log, from its first line on. */
        fun cleanLog(text: String): String {
            val secrets = LogSecrets()
            return text.lineSequence().joinToString("\n") { secrets.clean(it) }
        }

        private fun u16(
            b: ByteArray,
            at: Int,
        ) = (b[at].toInt() and 0xFF shl 8) or (b[at + 1].toInt() and 0xFF)

        private fun parse(hex: String): ByteArray {
            val digits = if (' ' in hex) hex.replace(" ", "") else hex
            return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
    }
}
