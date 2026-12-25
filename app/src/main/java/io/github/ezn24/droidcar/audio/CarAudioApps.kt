package io.github.ezn24.droidcar.audio

import android.content.Context
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.launcher.DefaultMusicPrefs
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.shizuku.CarInputClient
import io.github.ezn24.droidcar.util.Bg

/**
 * Which apps' sound goes to the car when the phone keeps its own sound (`DisplayPrefs.splitPhoneAudio`, owner's request
 * 2026-12-22: music on the car while a game or a YouTube video plays on the phone). The car gets the apps opened on
 * the car this connection (map, media pane, app area), the session's map and media pane apps, and the default music app;
 * every other app plays on the phone speaker. Off = the car gets the phone's whole output as before.
 * The service applies a change at once (ICarInput.setCarAudioApps).
 */
internal object CarAudioApps {
    /** No real list: the next push goes out whatever it is. */
    private val NEVER = listOf(-1)

    @Volatile private var sent: List<Int>? = NEVER

    @Volatile private var listening = false

    private val listener: () -> Unit = { SessionController.appContext?.let { update(it) } }

    /** At connection: start following the launcher's app list. */
    fun start(context: Context) {
        if (!listening) {
            listening = true
            VirtualLauncher.addRunningAppsListener(listener)
        }
        // Always told once per connection: the service outlives the app and may still hold the pins of a run that died
        sent = NEVER
        update(context)
    }

    /** At disconnect: back to the whole output, so a connection with the option off starts clean. */
    fun stop() {
        if (listening) {
            listening = false
            VirtualLauncher.removeRunningAppsListener(listener)
        }
        push(null)
    }

    /** The car's apps while the phone keeps its own sound, null when it does not (the car then gets everything). */
    fun carPackages(context: Context): Set<String>? {
        if (!DisplayPrefs.splitPhoneAudio(context)) return null
        return buildSet {
            VirtualLauncher.sessionApps().forEach { add(it.packageName) }
            VirtualLauncher.dockApps().forEach { add(it.packageName) }
            DefaultMusicPrefs.chosen(context)?.let(::add)
        }
    }

    fun update(context: Context) {
        val packages = carPackages(context) ?: return push(null)
        val pm = context.packageManager
        val uids =
            packages
                .mapNotNull { pkg -> runCatching { pm.getPackageUid(pkg, 0) }.getOrNull() }
                .distinct()
                .sorted()
        push(uids)
    }

    /**
     * Installed apps that declare themselves audio, video or game, so the service can keep them on the phone before they
     * play (an app pinned only once it plays has stopped the car's music by then).
     */
    private fun likelyPhoneUids(context: Context): IntArray {
        val car = carPackages(context).orEmpty()
        return runCatching {
            context.packageManager
                .getInstalledApplications(0)
                .filter { it.category in PLAYER_CATEGORIES && it.packageName !in car && it.uid >= android.os.Process.FIRST_APPLICATION_UID }
                .map { it.uid }
                .distinct()
                .toIntArray()
        }.getOrDefault(IntArray(0))
    }

    private val PLAYER_CATEGORIES =
        setOf(
            android.content.pm.ApplicationInfo.CATEGORY_AUDIO,
            android.content.pm.ApplicationInfo.CATEGORY_VIDEO,
            android.content.pm.ApplicationInfo.CATEGORY_GAME,
        )

    private fun push(uids: List<Int>?) {
        if (uids == sent) return
        sent = uids
        Bg.run("car-audio-apps") {
            val service = CarInputClient.service
            val ok =
                service != null &&
                    runCatching {
                        if (uids != null) SessionController.appContext?.let { service.setPhoneAudioApps(likelyPhoneUids(it)) }
                        service.setCarAudioApps(uids?.toIntArray())
                    }.isSuccess
            if (!ok) sent = NEVER
            SessionController.appendLog(
                "AUDIO: " + (if (uids == null) "car gets all of the phone's sound" else "car gets the sound of ${uids.size} app(s) only") +
                    " ok=$ok",
            )
        }
    }
}
