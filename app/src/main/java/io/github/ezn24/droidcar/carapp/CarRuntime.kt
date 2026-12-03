package io.github.ezn24.droidcar.carapp

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.navigation.model.Trip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * DroidCar's car app runtime: what AARE's CarRuntime is for its own car shell, reduced to one hosted app per car
 * display (the map display). It answers the app's host-level requests ([HostEnvironment]) and gives the template
 * renderer the car state it reads (driving, night, density, content limits, icons).
 *
 * Not taken over from AARE: its home screen, rail, split panes, media and notification hub, assistant and phone calls
 * (DroidCar has its own launcher, dock, media card and call card).
 */
class CarRuntime(
    context: Context,
) : HostEnvironment {
    val context: Context = context.applicationContext

    /** The car state the templates read. */
    class Ui {
        /** Driving restrictions (shorter lists, no typing). A CarPlay head unit does not report it: off. */
        var drivingRestricted by mutableStateOf(false)

        /** Night colours. DroidCar's car side is dark. */
        var night by mutableStateOf(true)
    }

    /** Values AARE kept in its settings. */
    class Settings {
        /** Space kept free under a navigation card on the map (dp). */
        val mapCardBottomInset: Int = 0
    }

    val ui = Ui()
    val settings = Settings()
    val icons = IconLoader(this.context, this)

    /** The car display takes touch (head-unit touch is injected into it). */
    val touchscreen: Boolean = true

    override val driving: Boolean get() = ui.drivingRestricted
    override val night: Boolean get() = ui.night

    override var densityDpi by mutableIntStateOf(160)
    override var screenWidthDp by mutableIntStateOf(0)
    override var screenHeightDp by mutableIntStateOf(0)

    @Volatile override var carLocation: Location? = null

    @Volatile override var carHeading: Float? = null

    /** The latest trip of the navigating app (DroidCar's route guidance reads it). */
    var onTrip: ((CarAppConnection, Trip?) -> Unit)? = null

    /** The app asked to be closed. */
    var onFinish: ((CarAppConnection) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())

    override fun contentLimit(type: Int): Int =
        when (type) {
            // Android Auto's usual limits: generous when parked, shorter lists while driving
            ConstraintManager.CONTENT_LIMIT_TYPE_LIST -> if (ui.drivingRestricted) 6 else 100
            ConstraintManager.CONTENT_LIMIT_TYPE_GRID -> if (ui.drivingRestricted) 6 else 100
            ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST -> 6
            ConstraintManager.CONTENT_LIMIT_TYPE_ROUTE_LIST -> 3
            ConstraintManager.CONTENT_LIMIT_TYPE_PANE -> 4
            else -> 6
        }

    override fun toast(
        app: CarAppConnection,
        text: CharSequence,
        long: Boolean,
    ) {
        notice(app.info.label, text.toString())
    }

    /** A short message on the car screen; DroidCar shows it as a toast on the car display's context. */
    fun notice(
        title: String,
        text: String,
    ) {
        main.post { runCatching { Toast.makeText(context, if (title.isBlank()) text else "$title: $text", Toast.LENGTH_SHORT).show() } }
    }

    override fun startCarApp(
        from: CarAppConnection,
        intent: Intent,
    ) {
        // A navigation request from the app itself (e.g. "navigate to" from a list): hand it back to the same app
        from.newIntent(intent)
    }

    override fun finish(app: CarAppConnection) {
        main.post { onFinish?.invoke(app) }
    }

    override fun navigationStarted(app: CarAppConnection) = Unit

    override fun navigationEnded(app: CarAppConnection) {
        onTrip?.invoke(app, null)
    }

    override fun tripUpdated(
        app: CarAppConnection,
        trip: Trip,
    ) {
        onTrip?.invoke(app, trip)
    }

    /** No car microphone path for car apps yet (CarPlay's mic uplink belongs to the session). */
    override fun openMicrophone(
        app: CarAppConnection,
        sink: (ByteArray, Int, Int) -> Unit,
        onStopped: () -> Unit,
    ): MicHandle? = null

    // ---- visibility (AARE's acquire / release: the app runs while some screen shows it) ----

    private val visibleCount = HashMap<CarAppConnection, Int>()

    fun acquireVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 0) + 1
        visibleCount[conn] = n
        if (n == 1) conn.setVisible(true)
    }

    fun releaseVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 1) - 1
        if (n <= 0) {
            visibleCount.remove(conn)
            main.postDelayed({ if ((visibleCount[conn] ?: 0) == 0) conn.setVisible(false) }, 500)
        } else {
            visibleCount[conn] = n
        }
    }

    // ---- the phone's location stands in for the car's GPS ----

    private var locationListener: LocationListener? = null

    /** Starts feeding [carLocation] from the phone (apps that ask the host for the car's GPS get it). */
    @SuppressLint("MissingPermission")
    fun startLocation() {
        if (locationListener != null) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val listener = LocationListener { location -> carLocation = location }
        runCatching {
            lm.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 1_000L, 0f, listener, Looper.getMainLooper())
            locationListener = listener
        }.onFailure { Log.i(TAG, "no location for car apps: ${it.message}") }
    }

    fun stopLocation() {
        val listener = locationListener ?: return
        locationListener = null
        runCatching { context.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
    }

    private companion object {
        const val TAG = "CarRuntime"
    }
}
