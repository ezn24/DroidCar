package io.github.ezn24.droidcar.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.ui.UiStrings
import io.github.ezn24.droidcar.util.DebugFileLog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads the release APK, checks its SHA-256 against the one in the release notes and hands it to the system
 * installer (PackageInstaller session; the system shows its own confirmation and refuses a different signature).
 */
object UpdateInstaller {
    const val ACTION_RESULT = "io.github.ezn24.droidcar.UPDATE_INSTALL_RESULT"

    class Cancelled : IOException("cancelled")

    /** Blocking: background threads only. [progress] gets 0..100, or -1 when the size is unknown. */
    fun download(
        context: Context,
        update: UpdateCheck.Update,
        cancelled: () -> Boolean,
        progress: (Int) -> Unit,
    ): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "DroidCar-v${update.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = URL(update.apkUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "DroidCar-update-check")
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.apkSize
            var done = 0L
            var lastPct = -2
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
                        if (pct != lastPct) {
                            lastPct = pct
                            progress(pct)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            file.delete()
            throw t
        } finally {
            conn.disconnect()
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (update.sha256 != null && hex != update.sha256) {
            file.delete()
            throw IOException("SHA-256 mismatch")
        }
        return file
    }

    /** Opens a session, writes the APK and commits; the result arrives at [UpdateInstallReceiver]. */
    fun install(
        context: Context,
        apk: File,
    ) {
        val installer = context.packageManager.packageInstaller
        val params =
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out, 64 * 1024)
                    session.fsync(out)
                }
            }
            val intent = Intent(ACTION_RESULT).setPackage(context.packageName)
            val pending =
                PendingIntent.getBroadcast(
                    context,
                    id,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
            session.commit(pending.intentSender)
        }
        DebugFileLog.append(context, "UPDATE: install session $id committed")
    }
}

/** Install result: brings up the system confirmation, reports failures. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        DebugFileLog.append(context, "UPDATE: install status=$status msg=$message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
                    .onFailure { DebugFileLog.append(context, "UPDATE: could not show the install confirmation - ${it.message}") }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Toast.makeText(context, UiStrings.text(R.string.update_failed_signature), Toast.LENGTH_LONG).show()
            else ->
                Toast.makeText(context, UiStrings.text(R.string.update_failed_install), Toast.LENGTH_LONG).show()
        }
    }
}
