package io.github.ezn24.droidcar.launcher

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Disk copy of the app scan (label, sort key and the 144 px rounded icon per launcher entry), so a cold process does not load
 * 460 labels and icons again at every connection: on the S24 that took 3.2 s on four threads right while the car connected
 * (2026-12-06). An entry is reused only while its APK file, activity, the language, dark mode and density are unchanged; anything else is loaded
 * fresh. Failures only mean a full load, never a wrong list.
 */
internal class AppScanCache(
    context: Context,
) {
    private val dir = File(context.cacheDir, "app_scan")
    private val indexFile = File(dir, "index.json")

    // Language, dark / light (themed and adaptive icons can differ) and density: a change of any loads everything again
    private val locale =
        context.resources.configuration.let {
            "${Locale.getDefault().toLanguageTag()}|${it.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK}|${it.densityDpi}"
        }

    class Hit(
        val label: String,
        val key: String,
        val icon: Bitmap,
    )

    private val old: Map<String, JSONObject> = runCatching { read() }.getOrDefault(emptyMap())
    private val fresh = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val newIcons = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    private fun read(): Map<String, JSONObject> {
        if (!indexFile.isFile) return emptyMap()
        val root = JSONObject(indexFile.readText())
        if (root.optString("locale") != locale) return emptyMap()
        val entries = root.getJSONObject("entries")
        return entries.keys().asSequence().associateWith { entries.getJSONObject(it) }
    }

    private fun stampOf(info: ActivityInfo): String {
        val apk = info.applicationInfo?.sourceDir?.let { File(it) }
        return "${apk?.lastModified() ?: 0}:${apk?.length() ?: 0}:${info.name}:${info.labelRes}:${info.icon}"
    }

    private fun iconFile(pkg: String) = File(dir, "$pkg.png")

    /** The stored entry for [info] if nothing about it changed. Any worker thread. */
    fun lookup(info: ActivityInfo): Hit? {
        val e = old[info.packageName] ?: return null
        val stamp = stampOf(info)
        if (e.optString("stamp") != stamp) return null
        val icon = runCatching { BitmapFactory.decodeFile(iconFile(info.packageName).path) }.getOrNull() ?: return null
        fresh[info.packageName] = e
        return Hit(e.getString("label"), e.getString("key"), icon)
    }

    /** A freshly loaded entry, written out by [save]. */
    fun put(
        info: ActivityInfo,
        label: String,
        key: String,
        icon: Bitmap,
    ) {
        fresh[info.packageName] =
            JSONObject()
                .put("stamp", stampOf(info))
                .put("label", label)
                .put("key", key)
        newIcons[info.packageName] = icon
    }

    /** Writes the new index and icons and drops icons of apps that are gone. Background thread. */
    fun save() {
        runCatching {
            dir.mkdirs()
            newIcons.forEach { (pkg, bmp) ->
                iconFile(pkg).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val entries = JSONObject()
            fresh.forEach { (pkg, e) -> entries.put(pkg, e) }
            val tmp = File(dir, "index.json.tmp")
            tmp.writeText(JSONObject().put("locale", locale).put("entries", entries).toString())
            tmp.renameTo(indexFile)
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".png") && !fresh.containsKey(f.name.removeSuffix(".png"))) f.delete()
            }
        }
    }

    val reused: Int get() = fresh.size - newIcons.size
}
