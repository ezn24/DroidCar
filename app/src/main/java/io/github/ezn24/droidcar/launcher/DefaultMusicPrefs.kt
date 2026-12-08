package io.github.ezn24.droidcar.launcher

import android.content.Context

/**
 * Which app a tap on the dashboard's music card opens. The user's choice (its own settings page on phone and car,
 * or the car's "choose music app" dialog) wins unless another music app is playing right now; without a choice it is the app that played last.
 */
object DefaultMusicPrefs {
    private const val KEY_CHOSEN = "defaultMediaPackage"
    private const val KEY_LAST = "lastMusicPackage"

    /** Only for a phone where nothing was chosen and nothing has played yet. */
    private val FALLBACK =
        listOf(
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.apple.android.music",
            "app.symfonik.music.player",
            "com.extreamsd.usbaudioplayerpro",
        )

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Installed apps Android knows as music players, by name. Background thread. */
    fun players(
        context: Context,
        apps: List<VirtualLauncher.AppEntry>,
    ): List<VirtualLauncher.AppEntry> =
        apps
            .distinctBy { it.component.packageName }
            .filter { VirtualLauncher.isMusicApp(context, it.component.packageName) }
            .sortedBy { it.label.lowercase() }

    /** null = the app used last. */
    fun chosen(context: Context): String? = prefs(context).getString(KEY_CHOSEN, null)

    fun choose(
        context: Context,
        packageName: String?,
    ) = prefs(context).edit().putString(KEY_CHOSEN, packageName).apply()

    fun rememberPlayed(
        context: Context,
        packageName: String,
    ) = prefs(context).edit().putString(KEY_LAST, packageName).apply()

    /** [active] = the music app with a media session, [playing] = it is playing (not paused). */
    fun candidates(
        context: Context,
        active: String?,
        playing: Boolean,
    ): List<String> = order(active, playing, chosen(context), prefs(context).getString(KEY_LAST, null))

    internal fun order(
        active: String?,
        playing: Boolean,
        chosen: String?,
        last: String?,
    ): List<String> = (listOfNotNull(active.takeIf { playing }, chosen, active, last) + FALLBACK).distinct()
}
