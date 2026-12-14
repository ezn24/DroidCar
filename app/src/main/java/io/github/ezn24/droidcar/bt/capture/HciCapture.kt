package io.github.ezn24.droidcar.bt.capture

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/**
 * Reads Android's Bluetooth HCI log (btsnoop) and says in a few lines what happened between the phone and a car before the
 * iAP2 session: who opened the Bluetooth link, what the phone announced, which services the car asked for and got, which
 * channels were opened and who closed them. An app sees none of that, only "the car hung up" (issues #1 and #3).
 *
 * Only these facts come out: no names, no phone numbers, no keys, no payload beyond the first bytes of an iAP2 channel.
 * Addresses keep their maker prefix. Written from the Bluetooth core specification; no Android types, unit tested.
 */
class HciCapture(
    /** Only this peer (any case); null = every one. */
    private val only: String? = null,
) {
    data class Line(
        val epochMillis: Long,
        val text: String,
    )

    private class Link(
        val address: String,
    ) {
        /** (sent by the phone, channel id in the packet) -> PSM. */
        val channels = HashMap<Pair<Boolean, Int>, Int>()

        /** L2CAP requests without an answer yet: (sent by the phone, identifier) -> PSM, source channel. */
        val requests = HashMap<Pair<Boolean, Int>, Pair<Int, Int>>()
        val partial = HashMap<Boolean, Partial>()
        val queries = HashMap<Pair<Boolean, Int>, String>()
        val openedAt = HashMap<Int, Long>()
        val firstData = HashSet<Pair<Boolean, Int>>()
        val atCommands = HashSet<String>()
        val answered = HashSet<String>()
    }

    private class Partial(
        val wanted: Int,
    ) {
        val bytes = java.io.ByteArrayOutputStream()
    }

    private val out = ArrayDeque<Line>()
    private val links = HashMap<Int, Link>()

    /** Addresses the phone has asked the controller to connect. */
    private val paging = HashSet<String>()
    private var lastEir: String? = null
    private var lastScanMode: String? = null

    /** Data packets among [packets]: without them the record cannot show channels or what the car asked for. */
    var dataPackets = 0
        private set
    private var time = 0L
    private var dropped = 0

    val lines: List<Line> get() = out.toList()

    /** What was in the file, also when nothing concerned the car. */
    var packets = 0
        private set
    var firstMillis = 0L
        private set
    val lastMillis: Long get() = time

    /** Older lines that did not fit. */
    val omitted: Int get() = dropped

    /** False = not a btsnoop file. A file that ends in the middle of a record is normal. */
    fun read(input: InputStream): Boolean {
        val data = DataInputStream(input.buffered(1 shl 16))
        val header = ByteArray(HEADER_BYTES)
        try {
            data.readFully(header)
        } catch (_: EOFException) {
            return false
        }
        if (String(header, 0, 7, Charsets.US_ASCII) != "btsnoop") return false
        try {
            while (true) {
                data.readInt() // original length
                val length = data.readInt()
                val flags = data.readInt()
                data.readInt() // drops
                time = (data.readLong() - EPOCH_MICROS) / 1000
                if (length !in 0..MAX_RECORD) return true
                val packet = ByteArray(length)
                data.readFully(packet)
                if (packets++ == 0) firstMillis = time
                // A packet cut short by the snoop filter must not end the whole reading
                runCatching { packet(packet, sent = flags and 1 == 0) }
            }
        } catch (_: EOFException) {
            return true
        }
    }

    private fun packet(
        p: ByteArray,
        sent: Boolean,
    ) {
        when (p[0].toInt()) {
            1 -> command(p)
            2 -> {
                dataPackets++
                acl(p, sent)
            }
            4 -> event(p)
        }
    }

    private fun command(p: ByteArray) {
        when (le16(p, 1)) {
            0x0405 -> paging += address(p, 4)
            0x0C24 -> say(null, "phone: class of device 0x%02x%02x%02x".format(p[6], p[5], p[4]))
            0x0C1A -> {
                // Sent again and again with the same value
                val mode = scanMode(p[4].toInt())
                if (mode != lastScanMode) say(null, "phone: $mode")
                lastScanMode = mode
            }
            0x0C52 -> {
                val eir = eirServices(p, 5)
                if (eir != lastEir) say(null, "phone: search reply lists $eir")
                lastEir = eir
            }
        }
    }

    private fun scanMode(mode: Int) =
        when (mode) {
            0 -> "not reachable and not visible"
            1 -> "visible, not reachable"
            2 -> "reachable for paired cars, not visible to a search"
            else -> "visible to a search"
        }

    private fun eirServices(
        p: ByteArray,
        start: Int,
    ): String {
        val found = ArrayList<String>()
        var cut = p.size - start < 240
        var i = start
        while (i < p.size) {
            val length = p[i].toInt() and 0xff
            if (length == 0) break
            if (i + length >= p.size) cut = true
            if (i + 1 >= p.size) break
            val type = p[i + 1].toInt()
            if (type == 6 || type == 7) {
                if (type == 6 || (length - 1) % 16 != 0) cut = true
                var at = i + 2
                while (at + 16 <= i + 1 + length && at + 16 <= p.size) {
                    found += serviceName(ByteArray(16) { k -> p[at + 15 - k] })
                    at += 16
                }
            }
            i += length + 1
        }

        // This is the host's EIR write, not evidence that the receiver read it or queried SDP.
        fun status(name: String) =
            if (name in found) {
                "present"
            } else if (cut) {
                "unknown"
            } else {
                "unlisted"
            }
        val services = found.joinToString().ifEmpty { "no 128-bit service" } + if (cut) " (not the whole list)" else ""
        return "$services [local EIR: iAP2=${status("iAP2 on the phone")}, CarPlay=${status("CarPlay phone")}, " +
            "v2=${status("iAP v2 on the phone")}]"
    }

    private fun event(p: ByteArray) {
        when (p[1].toInt() and 0xff) {
            0x03 -> {
                val status = p[3].toInt() and 0xff
                val address = address(p, 6)
                val byPhone = paging.remove(address)
                if (p[12].toInt() != 1) return
                val who = if (byPhone) "phone" else "car"
                if (status == 0) {
                    links[le16(p, 4)] = Link(address)
                    say(address, "Bluetooth link up, opened by the $who")
                } else {
                    say(address, "Bluetooth link asked for by the $who failed: ${reason(status)}")
                }
            }
            0x05 -> links.remove(le16(p, 4))?.let { say(it.address, "Bluetooth link down: ${reason(p[6].toInt() and 0xff)}") }
            0x06 -> result(le16(p, 4), p[3].toInt() and 0xff, "authentication")
            0x08, 0x59 -> result(le16(p, 4), p[3].toInt() and 0xff, "encryption")
            0x36 -> {
                val status = p[3].toInt() and 0xff
                say(address(p, 4), if (status == 0) "paired" else "pairing failed: ${reason(status)}")
            }
        }
    }

    private fun result(
        handle: Int,
        status: Int,
        what: String,
    ) {
        if (status != 0) links[handle and 0xfff]?.let { say(it.address, "$what failed: ${reason(status)}") }
    }

    private fun acl(
        p: ByteArray,
        sent: Boolean,
    ) {
        val head = le16(p, 1)
        val link = links[head and 0xfff] ?: return
        val continued = (head shr 12) and 3 == 1
        val body = p.copyOfRange(5, p.size)
        val partial =
            if (continued) {
                link.partial[sent] ?: return
            } else {
                if (body.size < 4) return
                Partial(le16(body, 0) + 4).also { link.partial[sent] = it }
            }
        partial.bytes.write(body)
        // A frame cut by the snoop filter never completes: what is there is enough for the small ones read here
        val cut = p.size - 5 < le16(p, 3)
        if (partial.bytes.size() < partial.wanted && !cut) return
        link.partial.remove(sent)
        val frame = partial.bytes.toByteArray()
        val channel = le16(frame, 2)
        val payload = frame.copyOfRange(4, minOf(frame.size, partial.wanted))
        if (channel == 1) {
            signalling(link, payload, sent)
        } else {
            when (link.channels[sent to channel]) {
                PSM_SDP -> runCatching { sdp(link, payload, sent) }
                PSM_RFCOMM -> rfcomm(link, payload, sent)
            }
        }
    }

    private fun signalling(
        link: Link,
        p: ByteArray,
        sent: Boolean,
    ) {
        var i = 0
        while (i + 4 <= p.size) {
            val code = p[i].toInt()
            val id = p[i + 1].toInt() and 0xff
            val length = le16(p, i + 2)
            if (code == 2) {
                link.requests[sent to id] = le16(p, i + 4) to le16(p, i + 6)
            } else if (code == 3) {
                val (psm, requester) = link.requests[!sent to id] ?: (0 to 0)
                val result = le16(p, i + 8)
                if (psm != 0 && result == 0) {
                    // A packet carries the channel id of the side that receives it
                    link.channels[sent to requester] = psm
                    link.channels[!sent to le16(p, i + 4)] = psm
                }
                if (result != 1) link.requests.remove(!sent to id)
                if (result > 1) say(link.address, "${side(!sent)}: protocol $psm refused by the other side ($result)")
            }
            i += 4 + length
        }
    }

    private fun sdp(
        link: Link,
        p: ByteArray,
        sent: Boolean,
    ) {
        val transaction = be16(p, 1)
        when (p[0].toInt()) {
            // Android's short record keeps only the first bytes: that something was asked, not what
            2, 6 -> link.queries[sent to transaction] = if (p.size < 8) "a service" else searchPattern(p, 5)
            4 -> link.queries[sent to transaction] = if (p.size < 9) "a record" else "record 0x%04x%04x".format(be16(p, 5), be16(p, 7))
            1, 3, 5, 7 -> {
                val asked = link.queries.remove(!sent to transaction) ?: return
                val answer =
                    when (p[0].toInt()) {
                        1 -> "error"
                        // By the length of the answer: count and continuation byte, around an empty list or a real one
                        3 -> if (be16(p, 3) <= 5) "nothing" else "found"
                        else -> if (be16(p, 3) <= 6) "nothing" else "found"
                    }
                val text = "${side(!sent)} asked the ${side(sent)} for $asked: $answer"
                if (link.answered.add(text)) say(link.address, text)
            }
        }
    }

    private fun searchPattern(
        p: ByteArray,
        start: Int,
    ): String {
        val found = ArrayList<String>()
        val end = start + 2 + (p[start + 1].toInt() and 0xff)
        var i = start + 2
        while (i < minOf(end, p.size)) {
            when (p[i].toInt()) {
                0x19 -> {
                    found += shortName(be16(p, i + 1))
                    i += 3
                }
                0x1a -> i += 5
                0x1c -> {
                    found += serviceName(p.copyOfRange(i + 1, i + 17))
                    i += 17
                }
                else -> break
            }
        }
        return found.joinToString("+").ifEmpty { "?" }
    }

    private fun rfcomm(
        link: Link,
        p: ByteArray,
        sent: Boolean,
    ) {
        val dlci = (p[0].toInt() and 0xff) shr 2
        val control = p[1].toInt() and 0xff
        if (dlci == 0) return
        val channel = dlci shr 1
        val who = side(sent)
        when (control and 0x10.inv()) {
            0x2f -> {
                link.openedAt[dlci] = time
                link.firstData.removeAll { it.second == dlci }
                say(link.address, "$who opens RFCOMM channel $channel")
            }
            0x63 -> Unit
            0x0f -> say(link.address, "$who refuses RFCOMM channel $channel")
            0x43 -> say(link.address, "$who closes RFCOMM channel $channel after ${time - (link.openedAt[dlci] ?: time)} ms")
            0xef -> {
                val longLength = p[2].toInt() and 1 == 0
                val length = if (longLength) le16(p, 2) shr 1 else (p[2].toInt() and 0xff) shr 1
                // With the poll bit a credit byte sits in front of the data
                val start = (if (longLength) 4 else 3) + if (control and 0x10 != 0) 1 else 0
                if (length > 0 && start < p.size) data(link, dlci, p.copyOfRange(start, minOf(start + length, p.size)), sent)
            }
        }
    }

    private fun data(
        link: Link,
        dlci: Int,
        bytes: ByteArray,
        sent: Boolean,
    ) {
        val text = String(bytes, Charsets.ISO_8859_1)
        val at = AT_COMMAND.find(text)?.groupValues?.get(1)
        if (at != null) {
            // The command alone: its arguments can hold phone numbers
            if (!sent && at in IDENTITY_COMMANDS && link.atCommands.add(at)) say(link.address, "car asks the phone for its identity: $at")
            return
        }
        val iap = bytes.size >= 2 && bytes[0] == 0xff.toByte() && (bytes[1] == 0x55.toByte() || bytes[1] == 0x5a.toByte())
        if (iap && link.firstData.add(sent to dlci)) {
            say(
                link.address,
                "${side(sent)} speaks iAP2 on channel ${dlci shr 1}, ${time - (link.openedAt[dlci] ?: time)} ms after it was opened",
            )
        }
    }

    private fun side(sent: Boolean) = if (sent) "phone" else "car"

    private fun say(
        address: String?,
        text: String,
    ) {
        if (address != null && only != null && !address.equals(only, ignoreCase = true)) return
        if (out.size >= MAX_LINES) {
            out.removeFirst()
            dropped++
        }
        out += Line(time, if (address == null || only != null) text else "${address.take(8)}: $text")
    }

    companion object {
        private const val HEADER_BYTES = 16
        private const val MAX_RECORD = 1 shl 20
        private const val MAX_LINES = 400
        private const val PSM_SDP = 1
        private const val PSM_RFCOMM = 3

        /** btsnoop counts microseconds from the year 0. */
        const val EPOCH_MICROS = 0x00dcddb30f2f8000L

        private val AT_COMMAND = Regex("""^\s*(AT\+[A-Z]+)""")
        private val IDENTITY_COMMANDS = setOf("AT+CGMI", "AT+CGMM", "AT+CGMR", "AT+XAPL")

        private fun le16(
            p: ByteArray,
            i: Int,
        ) = (p[i].toInt() and 0xff) or ((p[i + 1].toInt() and 0xff) shl 8)

        private fun be16(
            p: ByteArray,
            i: Int,
        ) = ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff)

        private fun address(
            p: ByteArray,
            i: Int,
        ) = (5 downTo 0).joinToString(":") { "%02X".format(p[i + it]) }

        /** [uuid] = 16 bytes in reading order. */
        internal fun serviceName(uuid: ByteArray): String {
            val hex = uuid.joinToString("") { "%02x".format(it) }
            return when {
                hex == "00000000decafadedecadeafdecacafe" -> "iAP2 on the phone"
                hex == "00000000decafadedecadeafdecacaff" -> "iAP2 in the car"
                hex == "2d8d2466e14d451c88bc7301abea291a" -> "CarPlay phone"
                hex == "1a29eaab0173bc881c454de166248d2d" -> "CarPlay phone (byte-reversed)"
                hex == "020303021d19415f86f222a2106a0a77" -> "iAP v2 on the phone"
                hex == "ec884348cd4140a29727575d50bf1fd3" -> "CarPlay in the car"
                hex == "4de17a0052cb11e6bdf40800200c9a66" -> "Android Auto"
                hex.endsWith("00001000800000805f9b34fb") -> shortName(hex.substring(4, 8).toInt(16))
                // A Xiaomi on Android 13 (issue #5, 2026-12-11) showed one UUID and seven entries read as "00000000":
                // zero bytes (a record cut short and padded?) or UUIDs of other apps cannot be told apart from 8 digits
                hex.all { it == '0' } -> "empty entry"
                else -> hex
            }
        }

        private fun shortName(id: Int): String =
            when (id) {
                0x0100 -> "everything"
                0x1101 -> "serial port"
                0x110a, 0x110b -> "music"
                0x111f -> "calls"
                0x112f -> "contacts"
                0x1132 -> "messages"
                0x1200 -> "device id"
                else -> "0x%04x".format(id)
            }

        /** Error codes of the Bluetooth core specification that matter here. */
        internal fun reason(code: Int): String =
            when (code) {
                0x04 -> "the other side did not answer"
                0x05 -> "authentication failed"
                0x06 -> "the pairing key is missing"
                0x08 -> "connection lost"
                0x0b -> "already connected"
                0x0e, 0x0f, 0x0d -> "refused by the other side"
                0x13 -> "closed by the car"
                0x14, 0x15 -> "the car ran low or switched off"
                0x16 -> "closed by the phone"
                0x18 -> "pairing not allowed"
                0x22 -> "the other side stopped answering"
                else -> "code 0x%02x".format(code)
            }
    }
}
