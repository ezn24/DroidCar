package io.github.ezn24.droidcar.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import io.github.ezn24.droidcar.bt.TargetDevicePrefs
import io.github.ezn24.droidcar.cars.KnownCars
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log export: writes the runtime log to `Download/DroidCar/DroidCar-log-<time>.txt`, visible in ordinary file managers.
 *
 * Why MediaStore.Downloads rather than the app-private directory:
 *  - `filesDir` / `getExternalFilesDir` cannot be found by ordinary users in a file manager (Android 11+
 *    system file managers hide `Android/data` outright), so the export would be useless;
 *  - MediaStore.Downloads needs no storage permission, shows up in the system "Download" folder as soon as it is written,
 *    and WeChat/QQ/email attachments can pick it directly.
 *
 * Content prefers `files/main_debug.log`: it records every appendLog (independent of the UI log switch,
 * keeping the latest 2MB at most); only when the file is unreadable does it fall back to the UI in-memory buffer (latest 20~40KB).
 */
object LogExporter {
    /** Export scope: by default only logs since this process started (earlier rounds are noise for troubleshooting). */
    enum class Scope(
        val label: String,
        val fileNameTag: String,
    ) {
        CURRENT_SESSION("current process only", ""),
        ALL("all history", "-all"),
    }

    data class Result(
        val uri: Uri,
        val fileName: String,
        /** Absolute path shown to the user (what to look for in the file manager). */
        val displayPath: String,
        val bytes: Long,
        val scope: Scope,
    )

    /** Export directory (relative to the external storage root): Download/DroidCar. */
    private val RELATIVE_DIR = "${Environment.DIRECTORY_DOWNLOADS}/DroidCar"

    /** Absolute path prefix shown in the file manager (primary user external storage; /sdcard under scoped storage). */
    private const val DISPLAY_ROOT = "/storage/emulated/0"

    /**
     * Export and return the result; returns null on failure (the caller informs the user). Callable from any thread (does IO).
     * [hidePrivate] off keeps Bluetooth addresses and names, Wi-Fi names and titles: asked for each time, never remembered.
     */
    fun export(
        context: Context,
        fallbackText: String,
        scope: Scope = Scope.CURRENT_SESSION,
        hidePrivate: Boolean = true,
    ): Result? =
        write(context, buildContent(context, fallbackText, scope, hidePrivate), scope, scope.fileNameTag + if (hidePrivate) "" else "-full")

    /** Writes [body] (already built, e.g. redacted for a report) as an export file. */
    fun exportText(
        context: Context,
        body: String,
        fileNameTag: String,
    ): Result? = write(context, body, Scope.CURRENT_SESSION, fileNameTag)

    private fun write(
        context: Context,
        body: String,
        scope: Scope,
        fileNameTag: String,
    ): Result? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "DroidCar-log-$stamp$fileNameTag.txt"
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
                // Mark pending before writing: keeps file managers/galleries from scanning a half-written file
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("openOutputStream returned null")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            Result(uri, fileName, "$DISPLAY_ROOT/$RELATIVE_DIR/$fileName", bytes.size.toLong(), scope)
        } catch (_: Exception) {
            // A half-written file (IS_PENDING=1) is invisible to the user but takes space; remove it
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** The same text an export writes (header + this process's file log), for "Copy logs". Does file IO. */
    fun text(
        context: Context,
        fallbackText: String,
        hidePrivate: Boolean = true,
    ): String = buildContent(context, fallbackText, Scope.CURRENT_SESSION, hidePrivate)

    /** [text] with the names and addresses of this phone's cars and paired devices hidden ([LogRedactor]). */
    fun hidden(
        context: Context,
        text: String,
    ): String = LogRedactor.redact(text, wifiNames(context), deviceNames(context))

    private fun wifiNames(context: Context): List<String> =
        listOfNotNull(io.github.ezn24.droidcar.SessionController.lastCarWifiSsid) +
            KnownCars.list(context).mapNotNull { car -> car.key.removePrefix("wifi:").takeIf { car.key.startsWith("wifi:") } }

    @android.annotation.SuppressLint("MissingPermission") // bonded names need BLUETOOTH_CONNECT; without it they are skipped
    private fun deviceNames(context: Context): List<String> {
        val names = ArrayList<String>()
        KnownCars.list(context).forEach { names += it.name }
        TargetDevicePrefs.get(context)?.name?.let { names += it }
        runCatching {
            context
                .getSystemService(android.bluetooth.BluetoothManager::class.java)
                ?.adapter
                ?.bondedDevices
                ?.forEach { device -> device.name?.let { names += it } }
        }
        return names
    }

    private fun buildContent(
        context: Context,
        fallbackText: String,
        scope: Scope,
        hidePrivate: Boolean,
    ): String {
        runCatching {
            io.github.ezn24.droidcar.bt.capture.BluetoothCapture
                .beforeCopy(context)
        }
        // Lines written by a version before LogSecrets still hold passwords in their byte dumps
        val text = LogSecrets.cleanLog(LogCounters.format(content(context, fallbackText, scope, hidePrivate)))
        return if (hidePrivate) hidden(context, text) else text
    }

    private fun content(
        context: Context,
        fallbackText: String,
        scope: Scope,
        hidePrivate: Boolean,
    ): String =
        buildString {
            appendLine("DroidCar runtime log")
            appendLine("Exported at: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("App version: " + versionName(context))
            appendLine("Export scope: " + scope.label)
            appendLine("Private details: " + if (hidePrivate) "hidden" else "included")
            appendLine(
                "Device: ${Build.MANUFACTURER} ${Build.MODEL} | " +
                    "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            )
            appendLine("==================================================")
            val fileLog = DebugFileLog.read(context, currentSessionOnly = scope == Scope.CURRENT_SESSION)
            if (!fileLog.isNullOrBlank()) {
                if (scope == Scope.CURRENT_SESSION) {
                    appendLine("(Only logs since this process started; tap \"Export all\" for history)")
                } else {
                    appendLine("(Full file log; the file keeps at most 2MB, the system retains only the latest part when exceeded)")
                }
                append(fileLog)
                if (!fileLog.endsWith('\n')) appendLine()
            } else {
                // Right after the start marker is written, before other logs hit disk (or when the file is unreadable), the UI buffer is
                // still a valid source
                appendLine("(File log unavailable -- exporting the UI buffer, may be incomplete)")
                append(fallbackText)
            }
        }

    @Suppress("DEPRECATION")
    private fun versionName(context: Context): String =
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                .orEmpty()
        }.getOrDefault("?")
}
