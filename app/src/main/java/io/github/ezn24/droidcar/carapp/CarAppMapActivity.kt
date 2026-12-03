package io.github.ezn24.droidcar.carapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.ezn24.droidcar.SessionController

/**
 * A navigation app's Android Auto car UI on the car's map display: DroidCar acts as its Car App Library host
 * (bound through [CarAppConnection], drawn by the ported AARE template renderers in [CarAppScreen]). Launched by
 * the launcher in place of the app's own activity when that map has a car UI that accepts DroidCar (see [CarUiMaps]); one app at a
 * time, switched through [onNewIntent].
 */
class CarAppMapActivity : ComponentActivity() {
    private lateinit var runtime: CarRuntime
    private var connection by mutableStateOf<CarAppConnection?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runtime = CarRuntime(this)
        applyDisplayMetrics()
        runtime.onFinish = { finish() }
        runtime.onTrip = { conn, trip -> CarAppGuidance.onTrip(conn, trip) }
        runtime.startLocation()
        open(intent)
        setContent {
            CarHostTheme(night = runtime.ui.night) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    connection?.let { CarAppScreen(it, runtime, Modifier.fillMaxSize()) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // The map display is resized between the dashboard tile and fullscreen
        applyDisplayMetrics()
        connection?.configurationChanged()
    }

    @Deprecated("Back goes to the car app's previous screen, as Android Auto does")
    override fun onBackPressed() {
        val conn = connection
        if (conn != null && conn.screens > 1) conn.back() else super.onBackPressed()
    }

    override fun onDestroy() {
        connection?.release()
        connection = null
        runtime.stopLocation()
        CarAppGuidance.onTrip(null, null)
        super.onDestroy()
    }

    private fun applyDisplayMetrics() {
        val dm = resources.displayMetrics
        runtime.densityDpi = dm.densityDpi
        runtime.screenWidthDp = (dm.widthPixels / dm.density).toInt()
        runtime.screenHeightDp = (dm.heightPixels / dm.density).toInt()
    }

    /** Binds the app named by the intent; only a navigation car app the phone really has (the activity is exported for the shell launch). */
    private fun open(intent: Intent?) {
        val service = intent?.getStringExtra(EXTRA_SERVICE)?.let(ComponentName::unflattenFromString) ?: return finish()
        if (connection?.info?.service == service) return
        val info = CarAppCatalog.query(this).firstOrNull { it.service == service && it.isNavigation }
        if (info == null) {
            SessionController.appendLog("CARAPP: ${service.flattenToShortString()} is not a navigation car app on this phone")
            finish()
            return
        }
        connection?.release()
        SessionController.appendLog("CARAPP: hosting ${info.packageName} (${info.label}) on the car's map display")
        connection =
            CarAppConnection(this, info, runtime).also { conn ->
                conn.onStartFailed = { permanent, reason -> onStartFailed(info, permanent, reason) }
                conn.connect()
            }
    }

    private var retried: ComponentName? = null

    /**
     * A start that crashed or timed out gets one more try before falling back: the app restarts after a crash, and
     * Waze's car session crashed once in onAppCreate (NPE in the library) and then started normally.
     */
    private fun onStartFailed(
        info: CarAppInfo,
        permanent: Boolean,
        reason: String,
    ) {
        SessionController.appendLog("CARAPP: ${info.packageName} car UI failed to start ($reason)")
        if (!permanent && retried != info.service) {
            retried = info.service
            SessionController.appendLog("CARAPP: retrying ${info.packageName} once")
            window.decorView.postDelayed({
                val conn = connection
                if (!isDestroyed && conn?.info?.service == info.service) conn.connect()
            }, RETRY_DELAY_MS)
            return
        }
        fallBackToPhoneApp(info.packageName, permanent)
    }

    /**
     * The app's car UI did not start (most store builds accept only Google's host): open its phone activity on this
     * display instead, so the driver gets a map either way, and remember the refusal ([CarUiMaps.markFailed]).
     */
    private fun fallBackToPhoneApp(
        pkg: String,
        permanent: Boolean,
    ) {
        SessionController.appendLog("CARAPP: $pkg did not start its car UI (refused=$permanent), opening its phone app")
        CarUiMaps.markFailed(this, pkg, permanent)
        val component = packageManager.getLaunchIntentForPackage(pkg)?.component
        io.github.ezn24.droidcar.util.Bg.run("carapp-fallback") {
            val ok =
                component != null &&
                    io.github.ezn24.droidcar.launcher.VirtualLauncher
                        .switchMap(component)
            if (!ok) SessionController.appendLog("CARAPP: could not open $pkg's phone app")
            runOnUiThread { finish() }
        }
    }

    companion object {
        const val EXTRA_SERVICE = "io.github.ezn24.droidcar.carapp.SERVICE"
        private const val RETRY_DELAY_MS = 1500L

        fun component(context: Context): ComponentName = ComponentName(context.packageName, CarAppMapActivity::class.java.name)
    }
}
