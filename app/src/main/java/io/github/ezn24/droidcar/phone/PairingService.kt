package io.github.ezn24.droidcar.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.shizuku.OwnShell
import io.github.ezn24.droidcar.shizuku.PairingWindow
import io.github.ezn24.droidcar.ui.UiStrings
import io.github.ezn24.droidcar.util.Bg

/**
 * Pairing with the phone's wireless debugging, in the order Shizuku made familiar (Apache-2.0, flow only; owner,
 * 2026-12-31): it waits in the background, and the notification that takes the six digits comes up by itself when the
 * settings open their pairing window. The code has to be typed there: that window closes when another app comes to the
 * front, so a field in DroidCar could never be reached while the code is valid.
 */
class PairingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var window: PairingWindow? = null
    private var working = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!working) foreground(searching(null))
                watch()
            }
            ACTION_CODE -> {
                watch()
                onCode(intent)
            }
            else -> finish(null)
        }
        return START_NOT_STICKY
    }

    private fun watch() {
        if (window != null) return
        window =
            PairingWindow(this) { address ->
                main.post {
                    if (window == null || working) return@post
                    notify(if (address == null) searching(null) else found(address.first, address.second))
                }
            }.also { it.start() }
        // Nobody came back from the settings
        main.postDelayed({ if (!working) finish(null) }, GIVE_UP_MS)
    }

    private fun onCode(intent: Intent) {
        val host = intent.getStringExtra(EXTRA_HOST)
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val code = clean(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE))
        if (host == null || port == 0) return foreground(searching(null))
        if (code == null) return foreground(found(host, port, UiStrings.text(R.string.own_shell_six_digits)))
        working = true
        foreground(plain(R.string.own_shell_pairing, null).setProgress(0, 0, true).build())
        Bg.run("shell-pair") {
            val running = OwnShell.pair(this, host, port, code)
            main.post {
                working = false
                when {
                    running -> finish(plain(R.string.own_shell_paired, UiStrings.text(R.string.own_shell_running_body)))
                    // Paired, only the start failed: a new code would not help
                    OwnShell.paired(this) -> finish(plain(R.string.own_shell_not_running, problemText(OwnShell.problem)))
                    // The settings close the window after a wrong code; the next one shows up by itself
                    else -> notify(searching(problemText(OwnShell.problem)))
                }
            }
        }
    }

    private fun finish(last: NotificationCompat.Builder?) {
        window?.stop()
        window = null
        main.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        last?.let { notify(it.setAutoCancel(true).build()) }
        stopSelf()
    }

    override fun onDestroy() {
        window?.stop()
        window = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- Notifications ----

    private fun foreground(notification: Notification) {
        runCatching { startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            .onFailure {
                SessionController.appendLog("SHELL: pairing notification without foreground service: $it")
                notify(notification)
            }
    }

    private fun notify(notification: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification) }
    }

    private fun plain(
        title: Int,
        text: String?,
    ): NotificationCompat.Builder {
        channel(this)
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, PairingGuideActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle(UiStrings.text(title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.orEmpty()))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
    }

    private fun searching(failure: String?): Notification {
        val stop =
            PendingIntent.getService(this, 1, Intent(this, PairingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return plain(R.string.own_shell_searching, failure ?: UiStrings.text(R.string.own_shell_searching_body))
            .addAction(R.drawable.ic_close, UiStrings.text(R.string.own_shell_stop), stop)
            .build()
    }

    private fun found(
        host: String,
        port: Int,
        failure: String? = null,
    ): Notification {
        // The address travels with the reply: the process may be gone by the time the code is typed
        val intent =
            Intent(this, PairingService::class.java)
                .setAction(ACTION_CODE)
                .putExtra(EXTRA_HOST, host)
                .putExtra(EXTRA_PORT, port)
        // Mutable: the system writes the typed code into it
        val reply =
            PendingIntent.getForegroundService(this, 2, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val action =
            NotificationCompat.Action
                .Builder(R.drawable.ic_check_solid, UiStrings.text(R.string.own_shell_enter_code), reply)
                .addRemoteInput(RemoteInput.Builder(KEY_CODE).setLabel(UiStrings.text(R.string.own_shell_code)).build())
                .setAllowGeneratedReplies(false)
                .build()
        return plain(R.string.own_shell_found, failure ?: UiStrings.text(R.string.own_shell_found_body)).addAction(action).build()
    }

    companion object {
        private const val ACTION_START = "start"
        private const val ACTION_CODE = "code"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val KEY_CODE = "code"
        private const val CHANNEL = "shell_pairing"
        private const val ID = 7302
        private const val GIVE_UP_MS = 10 * 60_000L

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, PairingService::class.java).setAction(ACTION_START))
            }.onFailure { SessionController.appendLog("SHELL: pairing service not started: $it") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PairingService::class.java))
        }

        private fun channel(context: Context) {
            val channel =
                NotificationChannel(CHANNEL, UiStrings.text(R.string.own_shell_wireless), NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    setShowBadge(false)
                }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Without its notification there is nowhere to type the code. */
        fun canNotify(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        /** Digits only: the keyboard of a notification reply offers everything. */
        internal fun clean(typed: CharSequence?): String? = typed?.filter { it.isDigit() }?.toString()?.takeIf { it.length == 6 }

        internal fun problemText(problem: OwnShell.Problem): String? =
            when (problem) {
                OwnShell.Problem.NONE -> null
                OwnShell.Problem.NO_WIFI -> R.string.own_shell_no_wifi
                OwnShell.Problem.NOT_FOUND -> R.string.own_shell_not_found
                OwnShell.Problem.NOT_PAIRED -> R.string.own_shell_not_paired
                OwnShell.Problem.WRONG_CODE -> R.string.own_shell_wrong_code
                OwnShell.Problem.NO_ANSWER -> R.string.own_shell_no_answer
            }?.let { UiStrings.text(it) }
    }
}
