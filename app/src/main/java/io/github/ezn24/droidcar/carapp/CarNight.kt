package io.github.ezn24.droidcar.carapp

import android.os.Handler
import android.os.Looper
import java.util.Calendar
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Day or night for the car UIs of navigation apps (user decision 2026-12-06). The head unit's own reading wins when it
 * sends one (Android Auto's night-mode sensor, a CarPlay `nightMode` command); otherwise it follows sunrise and sunset at
 * the phone's location, and without a location the clock (night 18:30-06:30). Before this the host always said night,
 * so Waze and Google Maps stayed dark at midday.
 */
object CarNight {
    /** The head unit's own night state, null when it sent none this session. */
    @Volatile
    private var fromCar: Boolean? = null

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    /** The head unit reported its night state (headlights / light sensor). Any thread. */
    fun setFromCar(
        night: Boolean,
        source: String,
    ) {
        if (fromCar == night) return
        fromCar = night
        io.github.ezn24.droidcar.SessionController
            .appendLog("CARAPP: $source says ${if (night) "night" else "day"}")
        main.post { listeners.forEach { runCatching { it() } } }
    }

    /** Whether the head unit decides at the moment (for the log). */
    val carDecides: Boolean get() = fromCar != null

    /** Session ended: the next car may not report it. */
    fun clearCar() {
        fromCar = null
    }

    /**
     * Night now? [previous] gives hysteresis around sunset so the colours do not flip back and forth: night begins
     * when the sun is 1 degree below the horizon and ends when it is back above it.
     */
    fun isNight(
        latitude: Double?,
        longitude: Double?,
        nowMillis: Long,
        previous: Boolean?,
    ): Boolean {
        fromCar?.let { return it }
        if (latitude == null || longitude == null) {
            val c = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val minutes = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
            return minutes < 6 * 60 + 30 || minutes >= 18 * 60 + 30
        }
        val elevation = sunElevation(latitude, longitude, nowMillis)
        return if (previous == true) elevation < 0.0 else elevation < -1.0
    }

    /** Sun elevation in degrees (low-precision solar position, about 0.1 degree; enough for day / night). */
    internal fun sunElevation(
        latitude: Double,
        longitude: Double,
        nowMillis: Long,
    ): Double {
        val d = nowMillis / 86_400_000.0 + 2440587.5 - 2451545.0
        val g = Math.toRadians(357.529 + 0.98560028 * d)
        val q = 280.459 + 0.98564736 * d
        val l = Math.toRadians(q + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val e = Math.toRadians(23.439 - 0.00000036 * d)
        val ra = atan2(cos(e) * sin(l), cos(l))
        val dec = asin(sin(e) * sin(l))
        val gmstDeg = (18.697374558 + 24.06570982441908 * d) * 15.0
        val hourAngle = Math.toRadians(gmstDeg + longitude) - ra
        val lat = Math.toRadians(latitude)
        return Math.toDegrees(asin(sin(lat) * sin(dec) + cos(lat) * cos(dec) * cos(hourAngle)))
    }
}
