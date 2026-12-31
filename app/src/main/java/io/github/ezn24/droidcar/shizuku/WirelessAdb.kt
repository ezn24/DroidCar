package io.github.ezn24.droidcar.shizuku

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import java.io.File
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** This app's ADB identity: the phone remembers its public key when the user pairs. */
internal class AdbIdentity(
    val key: PrivateKey,
    val certificate: Certificate,
) {
    companion object {
        /** Kept out of backups: the key opens a shell on this phone. */
        fun load(dir: File): AdbIdentity {
            val keyFile = File(dir, "adb.key")
            val certFile = File(dir, "adb.crt")
            runCatching {
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                return AdbIdentity(key, parse(certFile.readBytes()))
            }
            val made = create()
            dir.mkdirs()
            keyFile.writeBytes(made.key.encoded)
            certFile.writeBytes(made.certificate.encoded)
            return made
        }

        fun create(): AdbIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val algorithm = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE)
            val name = X500Name("CN=DroidCar")
            val body =
                V3TBSCertificateGenerator()
                    .apply {
                        setSerialNumber(ASN1Integer(1))
                        setSignature(algorithm)
                        setIssuer(name)
                        setSubject(name)
                        // Fixed dates: a phone whose clock is wrong at pairing must not end up with an expired identity
                        setStartDate(Time(Date(1_577_836_800_000L)))
                        setEndDate(Time(Date(2_493_072_000_000L)))
                        setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.public.encoded))
                    }.generateTBSCertificate()
            val signature =
                Signature.getInstance("SHA256withRSA").run {
                    initSign(pair.private)
                    update(body.getEncoded("DER"))
                    sign()
                }
            return AdbIdentity(pair.private, parse(DERSequence(arrayOf(body, algorithm, DERBitString(signature))).getEncoded("DER")))
        }

        private fun parse(bytes: ByteArray): Certificate = CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream())
    }
}

/** Watches for the settings' "Pair device with pairing code" window; [onChange] gets its address, or null once it closed. */
internal class PairingWindow(
    context: Context,
    onChange: (Pair<String, Int>?) -> Unit,
) {
    private val search =
        AdbMdns(context.applicationContext, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { address, port ->
            onChange(address?.hostAddress?.takeIf { port > 0 }?.let { it to port })
        }

    fun start() = search.start()

    fun stop() {
        runCatching { search.stop() }
    }
}

/** Talks to this phone's own wireless debugging: pairing with the six digits, then one command. Background threads only. */
internal class WirelessAdb(
    context: Context,
) {
    class NotPaired : Exception("this phone does not know DroidCar's key")

    class NotFound(
        what: String,
    ) : Exception(what)

    private val app = context.applicationContext
    private val identity = AdbIdentity.load(File(app.noBackupFilesDir, "adb"))

    private inner class Manager : AbsAdbConnectionManager() {
        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(CONNECT_MS, TimeUnit.MILLISECONDS)
        }

        override fun getPrivateKey(): PrivateKey = identity.key

        override fun getCertificate(): Certificate = identity.certificate

        override fun getDeviceName(): String = "DroidCar"
    }

    /** The address only counts when it is this phone's: other phones on the Wi-Fi advertise the same service. */
    private fun find(type: String): Pair<String, Int> {
        val found = CountDownLatch(1)
        var host: InetAddress? = null
        var port = 0
        val search =
            AdbMdns(app, type) { address, at ->
                if (address != null && at > 0) {
                    host = address
                    port = at
                    found.countDown()
                }
            }
        search.start()
        try {
            found.await(FIND_MS, TimeUnit.MILLISECONDS)
        } finally {
            runCatching { search.stop() }
        }
        return (host?.hostAddress ?: throw NotFound(type)) to port
    }

    /** [host] and [port] of the open pairing window, see [PairingWindow]. */
    fun pair(
        host: String,
        port: Int,
        code: String,
    ) {
        Manager().use { check(it.pair(host, port, code)) { "pairing refused" } }
    }

    /** Runs [command] and returns what it printed. */
    fun run(command: String): String {
        val (host, port) = find(AdbMdns.SERVICE_TYPE_TLS_CONNECT)
        return Manager().use { manager ->
            try {
                check(manager.connect(host, port)) { "connection refused" }
            } catch (_: AdbPairingRequiredException) {
                throw NotPaired()
            }
            manager.openStream("shell:$command").use { stream ->
                val output = java.io.ByteArrayOutputStream()
                // The library ends a finished stream with an exception, not with -1
                runCatching { stream.openInputStream().copyTo(output) }
                output.toString().trim()
            }
        }
    }

    private companion object {
        const val FIND_MS = 10_000L
        const val CONNECT_MS = 10_000L
    }
}
