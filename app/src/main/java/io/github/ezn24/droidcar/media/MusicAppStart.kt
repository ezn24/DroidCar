package io.github.ezn24.droidcar.media

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Build
import android.view.KeyEvent
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.util.Bg

/**
 * Sends a media key to a music app that has no session yet, so that the app may be heard.
 *
 * Android 17 mutes playback of an app in the background unless its foreground service was started with the
 * while-in-use permission. Measured on the S24, 2026-12-31: Spotify woken by our own ACTION_MEDIA_BUTTON broadcast
 * played for the car without a sound ("AudioHardening background playback muted", player muted by opControlAudio).
 * The system grants the permission itself when it routes the key, so that way is taken when the system would pick this
 * app anyway. Else the app gets the broadcast, after the shell allowed it to play in the background for this
 * connection ([BackgroundAudio]).
 */
internal object MusicAppStart {
    /** Whether the system's own routing would wake [music]. */
    fun bySystem(
        music: String,
        systemTarget: String?,
    ): Boolean = systemTarget == music

    fun send(
        context: Context,
        music: String,
        keyCode: Int,
    ) {
        val app = context.applicationContext
        val target =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { app.getSystemService(MediaSessionManager::class.java).mediaKeyEventSessionPackageName }.getOrNull()
            } else {
                null
            }
        val system = bySystem(music, target)
        SessionController.appendLog("MEDIA: key $keyCode starts $music by ${if (system) "the system" else "broadcast"}")
        val keys = listOf(KeyEvent(KeyEvent.ACTION_DOWN, keyCode), KeyEvent(KeyEvent.ACTION_UP, keyCode))
        if (system) {
            val audio = app.getSystemService(AudioManager::class.java) ?: return
            return keys.forEach(audio::dispatchMediaKeyEvent)
        }
        Bg.run("music-start") {
            BackgroundAudio.allow(app, music)
            for (event in keys) {
                runCatching {
                    app.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(music).putExtra(Intent.EXTRA_KEY_EVENT, event))
                }
            }
        }
    }
}

/**
 * Lets the car's music app play from the background while connected (app ops CONTROL_AUDIO and its partial form, Android
 * 17) and puts back what was set before. The old values are stored first, so a run that died is cleaned up at the next
 * process start or connection. Background threads only.
 */
internal object BackgroundAudio {
    private const val PREFS = "background_audio"
    private val OPS = listOf("CONTROL_AUDIO", "CONTROL_AUDIO_PARTIAL")

    /** The mode `cmd appops get` prints for [op], null when the phone does not know it (before Android 17). */
    fun modeOf(
        output: String,
        op: String,
    ): String? =
        Regex("(?:^|\\s)$op: (allow|ignore|deny|default|foreground)\\b")
            .find(output)
            ?.groupValues
            ?.get(1)
            // "Default mode" lines carry no colon after the op, and mean nothing was set
            ?: "default".takeIf { output.contains("No operations") }

    @Synchronized
    fun allow(
        context: Context,
        packageName: String,
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        for (op in OPS) {
            val key = "$packageName/$op"
            if (prefs.contains(key)) continue
            val before = modeOf(Shell.exec("cmd appops get $packageName $op", 3_000L).output, op) ?: continue
            if (before == "allow") continue
            prefs.edit().putString(key, before).commit()
            val done = Shell.exec("cmd appops set $packageName $op allow", 3_000L)
            SessionController.appendLog(
                "AUDIO: $packageName may play in the background while connected: $op $before -> allow ok=${done.ok}",
            )
        }
    }

    @Synchronized
    fun restore(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        for ((key, before) in prefs.all) {
            val (packageName, op) = key.split('/').takeIf { it.size == 2 } ?: continue
            val done = Shell.exec("cmd appops set $packageName $op $before", 3_000L)
            // Kept when there is no shell right now: the next start tries again
            if (done.ok) prefs.edit().remove(key).commit()
            SessionController.appendLog("AUDIO: $packageName $op back to $before ok=${done.ok}")
        }
    }
}
