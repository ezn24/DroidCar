package io.github.ezn24.droidcar.nav

import android.content.Context
import io.github.ezn24.droidcar.shizuku.Shell

/**
 * Turns [NavAccessibilityService] on through Shizuku, the same way notification access is granted
 * (shell holds WRITE_SECURE_SETTINGS). Opt-in: only when the user switched "cluster navigation info" on
 * ([enabledByUser]), and only while a car session runs ([sessionActive], user request 2026-12-04): the service is put
 * in the system list when a session connects and taken out when it ends, so it is not left on between drives. App
 * start removes a leftover from a crashed session ([sync] outside a session).
 *
 * The system setting is one `:`-joined list shared by every accessibility service: entries are compared exactly and
 * only our own entry is ever added or removed, never the user's other services.
 */
object NavAccessibilityAccess {
    private const val PREFS = "settings"
    private const val KEY = "nav_cluster"

    /** A car session is connected (set by SessionHooks for every protocol). */
    @Volatile
    var sessionActive = false

    fun enabledByUser(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabledByUser(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, enabled)
            .apply()
        CarRouteGuidance.setEnabled(enabled)
    }

    /** Apply the preference and session state on a worker, including after rapid switch changes. */
    @Synchronized
    fun sync(
        context: Context,
        log: (String) -> Unit,
    ): Boolean {
        if (enabledByUser(context) && sessionActive) return ensureEnabled(context, log)
        disable(context, log)
        return false
    }

    /** List with our entry added (no duplicates, others kept in order). */
    internal fun withEntry(
        current: String?,
        entry: String,
    ): String {
        val entries = entriesOf(current)
        if (entries.any { it.equals(entry, ignoreCase = true) }) return entries.joinToString(":")
        return (entries + entry).joinToString(":")
    }

    /** List with our entry removed. */
    internal fun withoutEntry(
        current: String?,
        entry: String,
    ): String = entriesOf(current).filterNot { it.equals(entry, ignoreCase = true) }.joinToString(":")

    internal fun entriesOf(current: String?): List<String> =
        current
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "null" }
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    /**
     * When the user opted in, makes sure the service is in the system list (idempotent; background thread only,
     * it runs shell round trips). Returns whether it is enabled afterwards.
     */
    @Synchronized
    fun ensureEnabled(
        context: Context,
        log: (String) -> Unit,
    ): Boolean {
        if (!enabledByUser(context) || !sessionActive) return false
        val entry = NavAccessibilityService.component(context).flattenToString()
        val current = read()
        if (entriesOf(current).any { it.equals(entry, ignoreCase = true) }) return true
        Shell.exec("settings put secure enabled_accessibility_services ${quote(withEntry(current, entry))}", timeoutMs = 4_000)
        Shell.exec("settings put secure accessibility_enabled 1", timeoutMs = 4_000)
        // Read back (settings writes can lag)
        for (attempt in 0 until 4) {
            if (attempt > 0) Thread.sleep(250)
            if (entriesOf(read()).any { it.equals(entry, ignoreCase = true) }) {
                log("NAV-A11Y: navigation info service enabled through Shizuku")
                return true
            }
        }
        log("NAV-A11Y: could not enable the navigation info service (Shizuku not ready?) - enable it in system Accessibility")
        return false
    }

    /** Switched off or the session ended: remove only our entry. */
    @Synchronized
    fun disable(
        context: Context,
        log: (String) -> Unit,
    ) {
        val entry = NavAccessibilityService.component(context).flattenToString()
        val current = read()
        if (entriesOf(current).none { it.equals(entry, ignoreCase = true) }) return
        Shell.exec("settings put secure enabled_accessibility_services ${quote(withoutEntry(current, entry))}", timeoutMs = 4_000)
        log("NAV-A11Y: navigation info service disabled")
    }

    private fun read(): String? =
        Shell
            .exec("settings get secure enabled_accessibility_services", timeoutMs = 4_000)
            .output
            .trim()

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
