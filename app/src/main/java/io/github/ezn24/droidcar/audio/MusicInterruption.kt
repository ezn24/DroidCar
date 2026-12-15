package io.github.ezn24.droidcar.audio

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import io.github.ezn24.droidcar.call.CallState
import io.github.ezn24.droidcar.media.MediaListenerService
import io.github.ezn24.droidcar.media.MediaSessionsState

internal fun interruptionMode(
    call: Int,
    voice: Int,
): Int = maxOf(call, voice)

internal object MusicInterruption {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var app: android.app.Application? = null
    private var listening = false
    private var paused: MediaController? = null
    private val changed: () -> Unit = { main.post { update() } }

    @Volatile
    var duck = false
        private set

    private fun key(call: Boolean) = if (call) "callMusic" else "voiceMusic"

    fun preference(
        context: Context,
        call: Boolean,
    ) = context.getSharedPreferences("settings", 0).getInt(key(call), 0).coerceIn(0, 2)

    fun setPreference(
        context: Context,
        call: Boolean,
        value: Int,
    ) {
        context
            .getSharedPreferences("settings", 0)
            .edit()
            .putInt(key(call), value)
            .apply()
        if (!call && app != null) {
            io.github.ezn24.droidcar.assist.AssistOverlayController
                .onPrefChanged(context)
        }
        changed()
    }

    fun start(context: Context) {
        main.post {
            if (app == null) {
                app = context.applicationContext as? android.app.Application ?: return@post
                CallState.addListener(changed)
                MediaSessionsState.addListener(changed)
            }
            update()
        }
    }

    fun stop() {
        main.post {
            CallState.removeListener(changed)
            MediaSessionsState.removeListener(changed)
            app = null
            listening = false
            duck = false
            paused = null
        }
    }

    fun voice(active: Boolean) {
        main.post {
            if (app != null && listening != active) {
                listening = active
                update()
            }
        }
    }

    private fun update() {
        val context = app ?: return
        val mode =
            interruptionMode(
                if (CallState.current != null) preference(context, true) else 0,
                if (listening) preference(context, false) else 0,
            )
        duck = mode == 1
        if (mode != 2 && paused == null) return
        runCatching {
            val sessions =
                context
                    .getSystemService(MediaSessionManager::class.java)
                    .getActiveSessions(MediaListenerService.componentName(context))
            val playing =
                sessions.firstOrNull {
                    it.playbackState?.state == PlaybackState.STATE_PLAYING && it.packageName == MediaSessionsState.nowPlaying?.pkg
                }
            if (mode == 2) {
                if (playing != null && playing.packageName != CallState.current?.pkg) {
                    playing.transportControls.pause()
                    paused = playing
                }
            } else {
                val previous = paused
                if (previous != null &&
                    sessions.any { it.sessionToken == previous.sessionToken } &&
                    sessions.none { it.playbackState?.state == PlaybackState.STATE_PLAYING } &&
                    previous.playbackState?.state == PlaybackState.STATE_PAUSED &&
                    MediaSessionsState.nowPlaying?.pkg == previous.packageName
                ) {
                    previous.transportControls.play()
                }
            }
        }
        if (mode != 2) paused = null
    }
}
