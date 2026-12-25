package io.github.ezn24.droidcar.media

import android.content.Context
import android.content.Intent
import android.media.session.MediaSessionManager
import android.view.KeyEvent

/**
 * Media keys of the car (music card, dock card, steering wheel / knob keys) go to the app the music card shows, not to
 * whichever app played last. AudioManager.dispatchMediaKeyEvent picks the most recently active session: with Spotify on
 * the card, a YouTube video playing on the phone took every play / pause / skip (owner, 2026-12-22).
 * Order: the card's session (MediaController.dispatchMediaButtonEvent), else, while the phone keeps its own sound, the
 * default music app's media button receiver (so play starts Spotify, not the video), else the system's global routing.
 */
object CarMediaKeys {
    fun send(
        context: Context,
        keyCode: Int,
    ) {
        val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        val pkg = MediaSessionsState.nowPlaying?.pkg
        if (pkg != null) {
            val controller =
                runCatching {
                    context
                        .getSystemService(MediaSessionManager::class.java)
                        .getActiveSessions(MediaListenerService.componentName(context))
                        .firstOrNull { it.packageName == pkg }
                }.getOrNull()
            if (controller != null && controller.dispatchMediaButtonEvent(down)) {
                controller.dispatchMediaButtonEvent(up)
                return
            }
        }
        val music =
            io.github.ezn24.droidcar.launcher.DefaultMusicPrefs
                .chosen(context)
        if (music != null &&
            io.github.ezn24.droidcar.audio.CarAudioApps
                .carPackages(context) != null
        ) {
            for (event in listOf(down, up)) {
                runCatching {
                    context.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(music).putExtra(Intent.EXTRA_KEY_EVENT, event))
                }
            }
            return
        }
        val audio = context.getSystemService(android.media.AudioManager::class.java) ?: return
        audio.dispatchMediaKeyEvent(down)
        audio.dispatchMediaKeyEvent(up)
    }
}
