package io.github.ezn24.droidcar.aa.cert

import android.content.Context
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocolPrefs
import io.github.ezn24.droidcar.util.Bg
import java.util.Date

/**
 * Keeps the Google-issued Android Auto certificate current without a button (user request 2026-12-07: "it can be
 * fully automatic now"). Strict head units (the RAV4) accept only that certificate; before this the user had to open
 * Car > Android Auto certificate and tap Download.
 *
 * Runs only for people who use Android Auto (it is the selected protocol, or a car has projected with it), at most
 * once a day unless there is no usable Google certificate at all, and never during a session: then the process is
 * bound to the car's Wi-Fi, which has no internet. It asks the repository which version it serves and downloads only
 * when that differs from the stored one or the stored one has expired; [CertificateDownload] still verifies the chain
 * against Google's pinned CA. Failures are logged and retried at the next trigger.
 */
object CertificateAutoUpdate {
    private const val PREFS = "aa_cert"
    private const val KEY_LAST_CHECK = "last_auto_check"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    @Volatile private var running = false

    /** Cheap to call from any thread and as often as needed (app resume, protocol change, connection start). */
    fun maybeRefresh(
        context: Context,
        force: Boolean = false,
    ) {
        val app = context.applicationContext
        if (running || inSession()) return
        if (!usesAndroidAuto(app)) return
        running = true
        Bg.run("aa-cert-auto") {
            try {
                refresh(app, force)
            } finally {
                running = false
            }
        }
    }

    private fun refresh(
        app: Context,
        force: Boolean,
    ) {
        val store = CertificateStore(app)
        val now = Date()
        val usable = runCatching { store.entries().any { it.isGoogleIssued && it.notAfter.after(now) } }.getOrDefault(false)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_CHECK, 0L)
        // With a usable certificate a daily look for a newer one is plenty; without one, every trigger tries
        if (usable && !force && System.currentTimeMillis() - last < DAY_MS) return
        val result =
            runCatching {
                val latest = CertificateDownload.latestVersion()
                if (usable && latest == store.downloadedVersion()) return@runCatching null
                store.importDownloaded(CertificateDownload.fetch())
            }
        if (inSession()) return // a session came up meanwhile: its network decides, keep quiet
        result
            .onSuccess { entry ->
                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                if (entry != null) {
                    val until =
                        java.text.DateFormat
                            .getDateInstance()
                            .format(entry.notAfter)
                    SessionController.appendLog(
                        "AA: Google certificate downloaded automatically (${store.downloadedVersion()}, valid until $until)",
                    )
                }
            }.onFailure {
                SessionController.appendLog(
                    "AA: automatic certificate download failed - ${it.message ?: it.javaClass.simpleName}",
                )
            }
    }

    private fun inSession(): Boolean =
        SessionController.videoSender?.isRunning == true ||
            io.github.ezn24.droidcar.launcher.VirtualLauncher.streamWidthPx > 0

    private fun usesAndroidAuto(app: Context): Boolean =
        ConnectProtocolPrefs.get(app) == ConnectProtocol.ANDROID_AUTO ||
            runCatching {
                io.github.ezn24.droidcar.cars.KnownCars
                    .list(app)
                    .any { it.protocol == ConnectProtocol.ANDROID_AUTO }
            }.getOrDefault(false)
}
