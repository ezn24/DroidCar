package io.github.ezn24.droidcar.bt.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Captures are put together by hand from the Bluetooth core specification; none of this is a real car's. */
class HciCaptureTest {
    private val car = "61:4C:B5:00:11:22"
    private val carLe = byteArrayOf(0x22, 0x11, 0, 0xB5.toByte(), 0x4C, 0x61)
    private val file = ByteArrayOutputStream()
    private val out = DataOutputStream(file).apply { write("btsnoop\u0000".toByteArray()).also { writeInt(1) }.also { writeInt(1002) } }
    private var now = 1_000_000L

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun le(v: Int) = b(v and 0xff, v shr 8)

    private fun be(v: Int) = b(v shr 8, v and 0xff)

    private fun packet(
        sent: Boolean,
        bytes: ByteArray,
        cutTo: Int = bytes.size,
    ) {
        out.writeInt(bytes.size)
        out.writeInt(cutTo)
        out.writeInt(if (sent) 0 else 1)
        out.writeInt(0)
        out.writeLong(now * 1000 + HciCapture.EPOCH_MICROS)
        out.write(bytes, 0, cutTo)
        now += 10
    }

    private fun command(
        opcode: Int,
        params: ByteArray,
    ) = packet(true, b(1) + le(opcode) + b(params.size) + params)

    private fun event(
        code: Int,
        params: ByteArray,
    ) = packet(false, b(4, code, params.size) + params)

    private fun linkUp(status: Int = 0) = event(0x03, b(status) + le(0x0B) + carLe + b(1, 0))

    private fun l2cap(
        sent: Boolean,
        cid: Int,
        payload: ByteArray,
    ) {
        val frame = le(payload.size) + le(cid) + payload
        packet(sent, b(2) + le(0x0B or 0x2000) + le(frame.size) + frame)
    }

    /** The car opens a protocol: its channel is 0x50 + psm, the phone's 0x60 + psm. */
    private fun carOpens(psm: Int) {
        l2cap(false, 1, b(2, psm) + le(4) + le(psm) + le(0x50 + psm))
        l2cap(true, 1, b(3, psm) + le(8) + le(0x60 + psm) + le(0x50 + psm) + le(0) + le(0))
    }

    private fun rfcomm(
        sent: Boolean,
        channel: Int,
        control: Int,
        data: ByteArray = ByteArray(0),
        credit: Boolean = false,
    ) {
        val body = b((channel shl 3) or 3, control, (data.size shl 1) or 1) + (if (credit) b(7) else b()) + data + b(0)
        l2cap(sent, (if (sent) 0x50 else 0x60) + 3, body)
    }

    private fun read(only: String? = car): List<String> {
        val capture = HciCapture(only)
        assertTrue(capture.read(ByteArrayInputStream(file.toByteArray())))
        return capture.lines.map { it.text }
    }

    @Test
    fun aCallTheCarHangsUpOn() {
        linkUp()
        carOpens(3)
        rfcomm(false, 5, 0x3f)
        rfcomm(true, 5, 0x73)
        rfcomm(false, 5, 0x53)
        event(0x05, b(0) + le(0x0B) + b(0x13))
        assertEquals(
            listOf(
                "Bluetooth link up, opened by the car",
                "car opens RFCOMM channel 5",
                "car closes RFCOMM channel 5 after 20 ms",
                "Bluetooth link down: closed by the car",
            ),
            read(),
        )
    }

    @Test
    fun whoOpenedTheLink() {
        command(0x0405, carLe + ByteArray(7))
        linkUp(status = 4)
        command(0x0405, carLe + ByteArray(7))
        linkUp()
        linkUp()
        assertEquals(
            listOf(
                "Bluetooth link asked for by the phone failed: the other side did not answer",
                "Bluetooth link up, opened by the phone",
                "Bluetooth link up, opened by the car",
            ),
            read(),
        )
    }

    @Test
    fun whatTheCarAskedThePhoneFor() {
        linkUp()
        carOpens(1)
        val iap = b(0x35, 0x11, 0x1c) + hex("00000000decafadedecadeafdecacafe")
        val serial = b(0x35, 3, 0x19) + be(0x1101)

        fun ask(
            id: Int,
            pattern: ByteArray,
        ) = l2cap(false, 0x61, b(6) + be(id) + be(pattern.size + 8) + pattern + be(1000) + b(0x35, 3, 0x09, 0, 4, 0))

        fun answer(
            id: Int,
            list: ByteArray,
        ) = l2cap(true, 0x51, b(7) + be(id) + be(list.size + 3) + be(list.size) + list + b(0))
        ask(1, iap)
        answer(1, ByteArray(40))
        ask(2, serial)
        answer(2, b(0x35, 0))
        ask(3, serial)
        answer(3, b(0x35, 0))
        assertEquals(
            listOf(
                "Bluetooth link up, opened by the car",
                "car asked the phone for iAP2 on the phone: found",
                "car asked the phone for serial port: nothing",
            ),
            read(),
        )
    }

    @Test
    fun theFirstWordsOfALinkThatWorks() {
        linkUp()
        carOpens(3)
        rfcomm(false, 1, 0x3f)
        rfcomm(true, 1, 0x73)
        rfcomm(false, 1, 0xff, hex("ff550200ee10"), credit = true)
        rfcomm(true, 1, 0xef, hex("ff550200ee10"))
        rfcomm(false, 1, 0xef, hex("ff5a001d"))
        val lines = read()
        assertEquals("car speaks iAP2 on channel 1, 20 ms after it was opened", lines[2])
        assertEquals("phone speaks iAP2 on channel 1, 30 ms after it was opened", lines[3])
        assertEquals(4, lines.size)
    }

    @Test
    fun noPhoneNumbersAndNoOtherDevices() {
        linkUp()
        carOpens(3)
        rfcomm(false, 2, 0xef, "AT+CGMI\r".toByteArray())
        rfcomm(false, 2, 0xef, "ATD+15551234;\r".toByteArray())
        rfcomm(false, 2, 0xef, "AT+CLIP=\"+15551234\"\r".toByteArray())
        val lines = read()
        assertEquals("car asks the phone for its identity: AT+CGMI", lines[1])
        assertEquals(2, lines.size)
        assertEquals(emptyList<String>(), read(only = "AA:AA:AA:AA:AA:AA"))
        assertTrue(read(only = null).all { it.startsWith("61:4C:B5") && "00:11:22" !in it })
    }

    @Test
    fun distinguishesMissingServiceFromIncompleteEvidence() {
        val uuid = hex("00000000decafadedecadeafdecacafe").reversedArray()
        val eir = b(0, 17, 7) + uuid
        command(0x0C52, eir + ByteArray(241 - eir.size))
        command(0x0C52, eir)
        command(0x0C52, b(0, 18, 7) + uuid + ByteArray(222))
        val lines = read()
        assertTrue(lines.first().contains("iAP2=present, CarPlay=unlisted"))
        assertTrue(lines[1].contains("CarPlay=unknown"))
        assertEquals(2, lines.size)
    }

    @Test
    fun whatThePhoneAnnounces() {
        val uuids = hex("00000000decafadedecadeafdecacafe").reversedArray() + hex("2d8d2466e14d451c88bc7301abea291a").reversedArray()
        val eir = b(0) + b(3, 9, 'S'.code, '2'.code) + b(1 + uuids.size, 6) + uuids
        command(0x0C52, eir + ByteArray(241 - eir.size))
        command(0x0C52, eir + ByteArray(241 - eir.size))
        command(0x0C24, b(0x0c, 0x02, 0x5a))
        command(0x0C1A, b(3))
        assertEquals(
            listOf(
                "phone: search reply lists iAP2 on the phone, CarPlay phone (not the whole list) " +
                    "[local EIR: iAP2=present, CarPlay=present, v2=unknown]",
                "phone: class of device 0x5a020c",
                "phone: visible to a search",
            ),
            read(),
        )
    }

    /** Android's record without the developer option: 14 bytes of a data packet, the signalling whole. */
    private fun short(
        sent: Boolean,
        cid: Int,
        payload: ByteArray,
    ) {
        val frame = le(payload.size) + le(cid) + payload
        val bytes = b(2) + le(0x0B or 0x2000) + le(frame.size) + frame
        packet(sent, bytes, cutTo = minOf(bytes.size, 15))
    }

    @Test
    fun theShortRecordStillTellsWhoHungUp() {
        linkUp()
        carOpens(1)
        carOpens(3)
        val iap = b(0x35, 0x11, 0x1c) + hex("00000000decafadedecadeafdecacafe")
        short(false, 0x61, b(6) + be(1) + be(iap.size + 8) + iap + be(1000) + b(0x35, 3, 0x09, 0, 4, 0))
        short(true, 0x51, b(7) + be(1) + be(43) + be(40) + ByteArray(40) + b(0))
        short(false, 0x63, b((5 shl 3) or 3, 0x3f, 1, 0))
        short(true, 0x53, b((5 shl 3) or 3, 0x73, 1, 0))
        short(false, 0x63, b((5 shl 3) or 3, 0xff, 13, 7) + hex("ff550200ee10") + b(0))
        short(false, 0x63, b((5 shl 3) or 3, 0x53, 1, 0))
        assertEquals(
            listOf(
                "Bluetooth link up, opened by the car",
                "car asked the phone for a service: found",
                "car opens RFCOMM channel 5",
                "car speaks iAP2 on channel 5, 20 ms after it was opened",
                "car closes RFCOMM channel 5 after 30 ms",
            ),
            read(),
        )
    }

    @Test
    fun cutAndBrokenFiles() {
        linkUp()
        packet(false, ByteArray(80) { 2 }, cutTo = 3)
        out.write(byteArrayOf(0, 0, 0))
        assertEquals(1, read().size)
        assertFalse(HciCapture().read(ByteArrayInputStream("no capture at all".toByteArray())))
        assertFalse(HciCapture().read(ByteArrayInputStream(ByteArray(3))))
    }

    @Test
    fun theLogIsFoundInAReportAlsoWhenItIsPackedTwice() {
        linkUp()

        fun zipOf(vararg entries: Pair<String, ByteArray>) =
            ByteArrayOutputStream()
                .also { target ->
                    ZipOutputStream(target).use { zip ->
                        for ((name, bytes) in entries) {
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(bytes)
                        }
                    }
                }.toByteArray()
        val inner = zipOf("main_entry.txt" to ByteArray(9), "FS/data/log/bt/btsnoop_hci.log" to file.toByteArray(), "z.txt" to ByteArray(5))
        val report =
            zipOf(
                "a.txt" to ByteArray(5),
                "report.zip" to inner,
                "FS/data/misc/bluetooth/logs/btsnooz_hci.log.last" to file.toByteArray(),
            )
        var found = 0
        BluetoothCapture.readZip(ByteArrayInputStream(report), nested = false) { if (HciCapture(car).read(it)) found++ }
        assertEquals(2, found)
    }
}
