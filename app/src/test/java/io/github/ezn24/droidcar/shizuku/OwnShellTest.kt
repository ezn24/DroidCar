package io.github.ezn24.droidcar.shizuku

import io.github.ezn24.droidcar.phone.PairingService
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.security.cert.X509Certificate

class OwnShellTest {
    @get:Rule val folder = TemporaryFolder()

    private fun frame(
        text: String,
        code: Int,
    ) = ByteArrayOutputStream().also { ShellFrame.write(text.byteInputStream(), it) { code } }.toByteArray()

    @Test
    fun commandOutputAndExitCodeComeBack() {
        assertEquals(0 to "uid=2000(shell)", ShellFrame.read(frame("uid=2000(shell)\n", 0)))
        assertEquals(127 to "", ShellFrame.read(frame("", 127)))
        assertEquals(-1, ShellFrame.read(frame("鍵盤", -1))?.first)
    }

    @Test
    fun aCutOffAnswerIsNotASuccess() = assertNull(ShellFrame.read(byteArrayOf(0, 0)))

    @Test
    fun theServerStartsDetachedFromAdbd() {
        val line = ShellCommands.server("/data/app/~~a==/x-1/base.apk", "io.github.ezn24.droidcar", 10123, 1798183225)
        assertTrue(line.contains("CLASSPATH='/data/app/~~a==/x-1/base.apk' setsid nohup app_process"))
        assertTrue(line.contains("echo \$\$ > \$f"))
        assertTrue(line.contains("ShellServerMain 'io.github.ezn24.droidcar' '10123' '1798183225'"))
        assertTrue(line.endsWith("&"))
    }

    @Test
    fun theTouchServiceKeepsTheNameTheCleanupLooksFor() =
        assertTrue(ShellCommands.carInput("/a.apk", "p.q").contains("--nice-name='p.q:car_input'"))

    @Test
    fun onlyOurOwnServerIsKilled() {
        val pattern = Regex(ShellCommands.killServers("io.github.ezn24.droidcar").substringAfter('\'').substringBeforeLast('\''))
        assertTrue(pattern.containsMatchIn("io.github.ezn24.droidcar:shell_server"))
        // The rd build is another app, and the shell line that carries the name must not end itself
        assertFalse(pattern.containsMatchIn("io.github.ezn24.droidcar.rd:shell_server"))
        assertFalse(pattern.containsMatchIn("sh -c pkill -f '^io.github.ezn24.droidcar:shell_server$'; x"))
    }

    @Test
    fun theIdentityIsMadeOnceAndSignsItself() {
        val dir = folder.newFolder("adb")
        val first = AdbIdentity.load(dir)
        val again = AdbIdentity.load(dir)
        assertArrayEquals(first.key.encoded, again.key.encoded)
        assertArrayEquals(first.certificate.encoded, again.certificate.encoded)
        val certificate = again.certificate as X509Certificate
        certificate.verify(certificate.publicKey)
        certificate.checkValidity()
    }

    @Test
    fun theCodeIsSixDigits() {
        assertEquals("123456", PairingService.clean(" 123 456 "))
        assertNull(PairingService.clean("12345"))
        assertNull(PairingService.clean(null))
    }
}
