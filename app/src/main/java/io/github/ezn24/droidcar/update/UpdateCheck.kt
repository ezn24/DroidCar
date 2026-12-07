package io.github.ezn24.droidcar.update

import android.content.Context
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar

/**
 * In-app update check against the GitHub releases of ezn24/DroidCar.
 *
 * The request carries nothing about the user or the phone: a fixed User-Agent and the public releases URL. Notes
 * come from the release bodies (generated from commit messages, English); every release newer than the installed
 * one is listed, newest first.
 */
object UpdateCheck {
    private const val RELEASES_URL = "https://api.github.com/repos/ezn24/DroidCar/releases?per_page=20"
    private const val PREFS = "update_check"
    private const val KEY_AUTO = "auto_check"
    private const val KEY_IGNORED = "ignored_version"
    private const val KEY_SNOOZE_UNTIL = "snooze_until"
    private const val KEY_LAST_AUTO = "last_auto_check"

    /** Automatic checks at most this often (each one is a GitHub API call; unauthenticated limit is 60/h per IP). */
    private const val AUTO_INTERVAL_MS = 60 * 60 * 1000L

    private const val NOTES_MAX_CHARS = 4000

    data class Update(
        /** e.g. "1.45.290". */
        val version: String,
        val notes: String,
        val apkUrl: String,
        val apkSize: Long,
        /** Lower-case hex from the release notes, null when the release does not state one. */
        val sha256: String?,
    )

    data class Release(
        val version: String,
        val body: String,
        val apkUrl: String?,
        val apkSize: Long,
    )

    /** Blocking network call: background threads only. Null when nothing newer has an APK. */
    fun fetchNewer(installed: String): Update? {
        val conn = URL(RELEASES_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "DroidCar-update-check")
            val code = conn.responseCode
            if (code != 200) throw java.io.IOException("HTTP $code")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return newestOf(parseReleases(text), installed)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseReleases(json: String): List<Release> {
        val arr = JSONArray(json)
        val out = mutableListOf<Release>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val version = r.optString("tag_name").removePrefix("v").trim()
            if (versionParts(version) == null) continue
            val assets = r.optJSONArray("assets")
            var url: String? = null
            var size = 0L
            if (assets != null) {
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                        url = a.optString("browser_download_url").takeIf { it.startsWith("https://") }
                        size = a.optLong("size")
                        break
                    }
                }
            }
            out += Release(version, r.optString("body"), url, size)
        }
        return out
    }

    /** The newest release with an APK above [installed], with the notes of every release in between. */
    internal fun newestOf(
        releases: List<Release>,
        installed: String,
    ): Update? {
        val newer =
            releases
                .filter { compareVersions(it.version, installed) > 0 }
                .sortedWith { a, b -> compareVersions(b.version, a.version) }
        val top = newer.firstOrNull { it.apkUrl != null } ?: return null
        val notes =
            newer
                .filter { compareVersions(it.version, top.version) <= 0 }
                .joinToString("\n\n") { r ->
                    val n = notesOf(r.body)
                    if (n.isBlank()) r.version else "${r.version}\n$n"
                }.let { if (it.length > NOTES_MAX_CHARS) it.take(NOTES_MAX_CHARS).trimEnd() + "\n…" else it }
        return Update(top.version, notes, top.apkUrl!!, top.apkSize, sha256Of(top.body))
    }

    internal fun versionParts(v: String): List<Int>? {
        val parts = v.trim().split('.')
        if (parts.isEmpty()) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /** Numeric, segment by segment; a missing segment counts as 0 ("1.44" < "1.44.252"). Unparsable = equal. */
    internal fun compareVersions(
        a: String,
        b: String,
    ): Int {
        val pa = versionParts(a) ?: return 0
        val pb = versionParts(b) ?: return 0
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /**
     * The "What's changed" part of a release body as plain text: headings lose their #, list items get a bullet,
     * bold / code marks go; the changelog link and the download / verify section are cut.
     */
    internal fun notesOf(body: String): String {
        val lines = body.replace("\r", "").lines()
        val start = lines.indexOfFirst { it.trim().startsWith("## What") }.let { if (it < 0) 0 else it + 1 }
        val out = StringBuilder()
        for (raw in lines.drop(start)) {
            val line = raw.trim()
            if (line.startsWith("**Full changelog", ignoreCase = true) || line.startsWith("## ")) break
            val text =
                when {
                    line.startsWith("#") -> line.trimStart('#').trim()
                    line.startsWith("- ") || line.startsWith("* ") -> "• " + line.substring(2).trim()
                    else -> line
                }.replace("**", "").replace("`", "")
            if (text.isEmpty() && (out.isEmpty() || out.endsWith("\n\n"))) continue
            out.append(text).append('\n')
        }
        return out.toString().trim()
    }

    internal fun sha256Of(body: String): String? =
        Regex("""APK SHA-256:\s*`?([0-9a-fA-F]{64})`?""")
            .find(body)
            ?.groupValues
            ?.get(1)
            ?.lowercase()

    // ---- User choices ----

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The "check automatically" switch, on by default. The manual check ignores it. */
    fun autoEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAutoEnabled(
        context: Context,
        on: Boolean,
    ) {
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
    }

    /** Whether an automatic check should run now (switched on, not snoozed, not checked within the last hour). */
    fun autoCheckDue(
        context: Context,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!autoEnabled(context)) return false
        val p = prefs(context)
        if (now < p.getLong(KEY_SNOOZE_UNTIL, 0L)) return false
        return now - p.getLong(KEY_LAST_AUTO, 0L) >= AUTO_INTERVAL_MS
    }

    fun markAutoChecked(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_AUTO, System.currentTimeMillis()).apply()
    }

    fun isIgnored(
        context: Context,
        version: String,
    ): Boolean = prefs(context).getString(KEY_IGNORED, null) == version

    /** "Ignore": no automatic prompt for this version; a newer one prompts again. */
    fun ignore(
        context: Context,
        version: String,
    ) {
        prefs(context).edit().putString(KEY_IGNORED, version).apply()
    }

    /** "Not today": no automatic prompt until local midnight. */
    fun snoozeToday(context: Context) {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, 1)
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        prefs(context).edit().putLong(KEY_SNOOZE_UNTIL, c.timeInMillis).apply()
    }
}
