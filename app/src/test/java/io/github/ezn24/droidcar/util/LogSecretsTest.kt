package io.github.ezn24.droidcar.util

import io.github.ezn24.droidcar.iap2.Iap2Csm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSecretsTest {
    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02x".format(it) }

    private fun bytes(hex: String) =
        hex
            .trim()
            .split(' ')
            .map { it.toInt(16).toByte() }
            .toByteArray()

    private fun param(
        id: Int,
        value: ByteArray,
    ): ByteArray {
        val n = value.size + 4
        return byteArrayOf((n shr 8).toByte(), n.toByte(), (id shr 8).toByte(), id.toByte()) + value
    }

    private fun text(
        id: Int,
        value: String,
    ) = param(id, value.toByteArray() + 0)

    /** A link frame around a control message, with the payload checksum as its last byte. */
    private fun frame(csm: ByteArray): ByteArray {
        val n = csm.size + 10
        val head = byteArrayOf(0xFF.toByte(), 0x5A, (n shr 8).toByte(), n.toByte(), 0x40, 1, 1, 1, 0)
        return head + csm + (-csm.sum()).toByte()
    }

    private val wifi =
        Iap2Csm.encode(
            0x5703,
            text(1, "Test Car 1234") + text(2, "s3cretPass99") + param(3, byteArrayOf(2)) + param(4, byteArrayOf(36)),
        )

    private fun shows(
        line: String,
        secret: String,
    ) = line.replace(" ", "").contains(hex(secret.toByteArray()).replace(" ", ""))

    @Test
    fun hotspotNameAndPasswordLeaveTheByteDump() {
        val out = LogSecrets().clean("RAW rx: " + hex(frame(wifi)))
        assertFalse(shows(out, "Test Car"))
        assertFalse(shows(out, "s3cret"))
        // Security and channel stay readable, and so does the frame
        val payload = bytes(out.removePrefix("RAW rx: ")).drop(9)
        assertEquals(0, payload.sum() and 0xFF)
        val params = Iap2Csm.parseParams(payload.drop(6).dropLast(1).toByteArray()).associateBy { it.id }
        assertEquals(listOf<Byte>(2, 36), listOf(params[3]!!.value[0], params[4]!!.value[0]))
    }

    @Test
    fun aMessageSplitAnywhereStaysHidden() {
        val all = frame(wifi)
        for (cut in 1 until all.size) {
            val secrets = LogSecrets()
            val a = secrets.clean("RAW rx: " + hex(all.copyOfRange(0, cut)))
            // Another direction in between does not disturb it
            secrets.clean("RAW tx: ff 5a 00 09 40 c6 d9 00 bf")
            val b = secrets.clean("RAW rx: " + hex(all.copyOfRange(cut, all.size)))
            for (part in listOf(a, b)) {
                assertFalse("cut $cut", shows(part, "s3cret") || shows(part, "Pass99") || shows(part, "Test C"))
            }
        }
    }

    @Test
    fun theWirelessGroupOfACarPlayStartKeepsOnlyAddresses() {
        val group = param(1, text(0, "Test Car 1234") + text(1, "s3cretPass99") + text(3, "10.0.0.1"))
        val body = group + param(2, byteArrayOf(0x1B, 0x58))
        val out = LogSecrets().clean("IAPLINK: rx 0x4301 (start) ${body.size}B hex=" + hex(body))
        assertFalse(shows(out, "s3cret") || shows(out, "Test Car"))
        assertTrue(shows(out, "10.0.0.1"))
        assertTrue(
            LogSecrets().clean("RAW rx: " + hex(frame(Iap2Csm.encode(0x4301, body)))).let {
                !shows(it, "s3cret") &&
                    shows(it, "10.0.0.1")
            },
        )
    }

    @Test
    fun vehicleAndSerialNumbersLeaveTheIdentification() {
        val body = text(0, "Head Unit") + text(1, "MODEL1") + text(3, "SER-0042-77") + param(20, text(6, "WBATEST1234567890"))
        val out = LogSecrets().clean("iap2 0x1d01 raw body=" + hex(body).replace(" ", ""))
        assertTrue(shows(out, "Head Unit") && shows(out, "MODEL1"))
        assertFalse(shows(out, "SER-0042") || shows(out, "WBATEST"))
    }

    @Test
    fun positionsTitlesAndPlacesAreHidden() {
        val position = "\$GPGGA,101112.00,1234.567,N,12345.678,E,6*65"
        assertFalse(shows(LogSecrets().clean("IAPLINK: unhandled CSM 0xfffb (0xFFFB) 60B hex=" + hex(text(0, position))), "1234.567"))
        for (id in listOf(0x5001, 0x5201, 0x5202, 0x4155)) {
            val out = LogSecrets().clean("RAW tx: " + hex(frame(Iap2Csm.encode(id, text(1, "Some private text")))))
            assertFalse("%04x".format(id), shows(out, "private"))
        }
    }

    @Test
    fun otherLinesAndASecondPassChangeNothing() {
        for (line in listOf(
            "RAW rx: ff 5a 00 24 40 d8 c5 01 a5 40 40 00 1a ae 00 00 04 00 00 00 04 00 01 00 04 00 04 00 04 00 05 00 04 00 06 94",
            "TOUCH: descriptor hex=05 0d 09 04 a1 01 05 0d 09 22 a1 02 05 0d 09 33 15 00 25 01",
            "VIDEO: frame=150 1141B sent",
        )) {
            assertEquals(line, LogSecrets().clean(line))
        }
        val once = LogSecrets.cleanLog("[t] RAW rx: " + hex(frame(wifi)) + "\nnext line")
        assertEquals(once, LogSecrets.cleanLog(once))
        assertTrue(once.endsWith("\nnext line"))
    }
}
