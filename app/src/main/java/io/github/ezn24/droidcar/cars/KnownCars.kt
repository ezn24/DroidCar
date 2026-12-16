package io.github.ezn24.droidcar.cars

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol
import org.json.JSONArray
import org.json.JSONObject

/**
 * Head units that connected at least once, per protocol (user request 2026-12-05), and the display and
 * connection settings each one keeps for itself.
 *
 * Settings follow the car: the settings screens keep reading and writing the normal `settings` prefs,
 * which always hold the values of the car selected last. When another car is selected ([selectCar], as
 * soon as the car is known and before the launcher reads layout, scale or codec), the current values are
 * stored under the previous car and the new car's stored values replace them; a car seen for the first
 * time starts from the current values. The key is the car's Bluetooth address where there is one, so
 * CarPlay and Android Auto to the same head unit share its settings.
 */
object KnownCars {
    data class Car(
        val protocol: ConnectProtocol,
        /** Bluetooth address, or another stable id for protocols without one. */
        val key: String,
        val name: String,
        /** Make / model text the head unit reported, may be empty. */
        val detail: String,
        val firstMillis: Long,
        val lastMillis: Long,
        val count: Int,
    )

    private const val PREFS = "known_cars"
    private const val KEY_LIST = "cars"
    private const val KEY_SELECTED = "selected_profile"
    private const val PROFILE_PREFIX = "profile:"
    private const val UI_SCALE_PREFIX = "ui_scale:"
    private const val SETTINGS = "settings"

    /** The display and connection settings stored per car (`settings` prefs keys, all boolean / int / string). */
    internal val PER_CAR_KEYS =
        listOf(
            "dashboardLayout",
            "dashboardMapShare",
            "display_scale_percent",
            "display_fps",
            "hevc",
            "clarityFirst",
            "carAudio",
            "waitForReconnect",
            "move_throttle_ms",
            "covered_top",
            "covered_bottom",
            "covered_left",
            "covered_right",
            "corner_tl",
            "corner_tr",
            "corner_bl",
            "corner_br",
            "covered_left_bottom",
            "covered_right_bottom",
            "safety_mode",
        )

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Changes to the list, for the phone page. */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun list(context: Context): List<Car> =
        synchronized(this) { decode(prefs(context).getString(KEY_LIST, null)) }
            .sortedByDescending { it.lastMillis }

    /** Bluetooth address normalised to upper case; other ids as they are. */
    private fun normalise(key: String) = if (key.matches(Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"))) key.uppercase() else key

    /**
     * The car about to be projected to: swaps the per-car settings when it is another car than last time.
     * Cheap and idempotent; call from any thread as soon as the car is known.
     */
    fun selectCar(
        context: Context,
        key: String,
        name: String?,
    ) {
        val id = normalise(key)
        synchronized(this) {
            val p = prefs(context)
            val previous = p.getString(KEY_SELECTED, null)
            if (previous == id) return
            val settings = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
            val edit = p.edit()
            if (previous != null) edit.putString(PROFILE_PREFIX + previous, snapshot(settings).toString())
            val stored = p.getString(PROFILE_PREFIX + id, null)
            if (stored != null) {
                apply(settings, JSONObject(stored))
                SessionController.appendLog("CAR-PROFILE: settings of ${name ?: "the car"} restored")
            } else {
                edit.putString(PROFILE_PREFIX + id, snapshot(settings).toString())
                SessionController.appendLog("CAR-PROFILE: first connection to ${name ?: "this car"}, it starts from the current settings")
            }
            edit.putString(KEY_SELECTED, id).commit()
        }
    }

    /** The car whose settings are in effect (selected last), or null before any car connected. */
    fun selectedCar(context: Context): Car? {
        val key = synchronized(this) { prefs(context).getString(KEY_SELECTED, null) } ?: return null
        return list(context).firstOrNull { it.key == key }
    }

    /**
     * The protocol this car projected with most recently, null for a car that never did. Auto-connect on the car's
     * Bluetooth uses it, so a car that runs Android Auto is not answered with CarPlay just because the home page
     * selector says CarPlay (user report 2026-12-07).
     */
    fun lastProtocolFor(
        context: Context,
        key: String,
    ): ConnectProtocol? {
        val id = normalise(key)
        return list(context).filter { it.key == id }.maxByOrNull { it.lastMillis }?.protocol
    }

    /** A successful projection: adds the car to the list or updates it. */
    fun recordConnected(
        context: Context,
        protocol: ConnectProtocol,
        key: String,
        name: String,
        detail: String = "",
    ) {
        val id = normalise(key)
        synchronized(this) {
            val p = prefs(context)
            val cars = decode(p.getString(KEY_LIST, null)).toMutableList()
            val now = System.currentTimeMillis()
            val i = cars.indexOfFirst { it.protocol == protocol && it.key == id }
            if (i >= 0) {
                val old = cars[i]
                cars[i] =
                    old.copy(
                        name = name.ifBlank { old.name },
                        detail = detail.ifBlank { old.detail },
                        lastMillis = now,
                        count = old.count + 1,
                    )
            } else {
                cars += Car(protocol, id, name.ifBlank { id }, detail, now, now, 1)
            }
            p.edit().putString(KEY_LIST, encode(cars)).apply()
        }
        listeners.forEach { runCatching { it() } }
    }

    /** Removes the car from the list; its settings go too once no protocol lists it any more. */
    fun forget(
        context: Context,
        protocol: ConnectProtocol,
        key: String,
    ) {
        synchronized(this) {
            val p = prefs(context)
            if (protocol == ConnectProtocol.CARPLAY) {
                io.github.ezn24.droidcar.CarCompatibility
                    .forget(context, key)
            }
            val cars = decode(p.getString(KEY_LIST, null)).filterNot { it.protocol == protocol && it.key == key }
            val edit = p.edit().putString(KEY_LIST, encode(cars))
            if (cars.none { it.key == key }) {
                edit.remove(PROFILE_PREFIX + key)
                p.all.keys
                    .filter { it.startsWith("$UI_SCALE_PREFIX$key:") }
                    .forEach { edit.remove(it) }
                if (p.getString(KEY_SELECTED, null) == key) edit.remove(KEY_SELECTED)
            }
            edit.apply()
        }
        listeners.forEach { runCatching { it() } }
    }

    // ---- car UI size per car and app (user request 2026-12-06) ----

    private fun scaleKey(
        carKey: String,
        pkg: String,
    ) = "$UI_SCALE_PREFIX$carKey:$pkg"

    /** The car UI size the user chose for [pkg] on the car selected last, or null (automatic). */
    fun carUiScale(
        context: Context,
        pkg: String,
    ): Float? {
        val p = prefs(context)
        val car = p.getString(KEY_SELECTED, null) ?: return null
        return carUiScale(context, car, pkg)
    }

    fun carUiScale(
        context: Context,
        carKey: String,
        pkg: String,
    ): Float? = prefs(context).getFloat(scaleKey(carKey, pkg), 0f).takeIf { it > 0f }

    /** Null resets [pkg] on that car to the automatic size. Applied at once to the map showing on that car. */
    fun setCarUiScale(
        context: Context,
        carKey: String,
        pkg: String,
        scale: Float?,
    ) {
        val e = prefs(context).edit()
        if (scale == null) e.remove(scaleKey(carKey, pkg)) else e.putFloat(scaleKey(carKey, pkg), scale)
        e.commit()
        // Live when the change is for the car being projected to now
        if (prefs(context).getString(KEY_SELECTED, null) == carKey) {
            io.github.ezn24.droidcar.launcher.VirtualLauncher
                .onMapSizeChanged(pkg)
        }
    }

    // ---- size of the ordinary apps per car (user request 2026-12-10) ----

    private fun appScaleKey(carKey: String) = "app_scale:$carKey"

    /** The app size chosen for the car selected last, or null (automatic). */
    fun appScale(context: Context): Float? {
        val car = prefs(context).getString(KEY_SELECTED, null) ?: return null
        return appScale(context, car)
    }

    fun appScale(
        context: Context,
        carKey: String,
    ): Float? = prefs(context).getFloat(appScaleKey(carKey), 0f).takeIf { it > 0f }

    /** Null = automatic. Applied at once when that car is the one being projected to. */
    fun setAppScale(
        context: Context,
        carKey: String,
        scale: Float?,
    ) {
        val e = prefs(context).edit()
        if (scale == null) e.remove(appScaleKey(carKey)) else e.putFloat(appScaleKey(carKey), scale)
        e.commit()
        if (prefs(context).getString(KEY_SELECTED, null) == carKey) {
            io.github.ezn24.droidcar.launcher.VirtualLauncher
                .onAppSizeChanged()
        }
    }

    // ---- the car's own icon (CarPlay /info oemIcons), reused by Android Auto's exit-to-car cell ----

    @Volatile private var filesDir: java.io.File? = null

    private fun iconFile(key: String): java.io.File? =
        (filesDir ?: SessionController.appContext?.filesDir?.also { filesDir = it })
            ?.let { java.io.File(it, "car_icons/${normalise(key).replace(':', '_')}.png") }

    fun saveCarIcon(
        key: String,
        icon: android.graphics.Bitmap,
    ) {
        val f = iconFile(key) ?: return
        io.github.ezn24.droidcar.util.Bg.run("car-icon-save") {
            runCatching {
                f.parentFile?.mkdirs()
                f.outputStream().use { icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    /** The icon the car gave CarPlay, or null if it never connected over CarPlay. Background thread. */
    fun carIcon(key: String): android.graphics.Bitmap? =
        iconFile(key)?.takeIf { it.isFile }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }

    /** The bonded device's name for [address], or null (no permission, not bonded). */
    @SuppressLint("MissingPermission")
    fun bluetoothName(
        context: Context,
        address: String?,
    ): String? {
        if (address.isNullOrBlank()) return null
        return runCatching {
            context
                .getSystemService(BluetoothManager::class.java)
                ?.adapter
                ?.getRemoteDevice(address)
                ?.name
        }.getOrNull()
    }

    // ---- storage ----

    private fun snapshot(settings: SharedPreferences): JSONObject {
        val all = settings.all
        val o = JSONObject()
        for (k in PER_CAR_KEYS) all[k]?.let { o.put(k, it) }
        return o
    }

    private fun apply(
        settings: SharedPreferences,
        profile: JSONObject,
    ) {
        val edit = settings.edit()
        for (k in PER_CAR_KEYS) {
            if (!profile.has(k)) {
                edit.remove(k)
                continue
            }
            when (val v = profile.get(k)) {
                is Boolean -> edit.putBoolean(k, v)
                is Int -> edit.putInt(k, v)
                is Long -> edit.putLong(k, v)
                is String -> edit.putString(k, v)
                is Number -> edit.putInt(k, v.toInt())
            }
        }
        edit.commit()
    }

    private fun encode(cars: List<Car>): String =
        JSONArray()
            .apply {
                cars.forEach {
                    put(
                        JSONObject()
                            .put("protocol", it.protocol.name)
                            .put("key", it.key)
                            .put("name", it.name)
                            .put("detail", it.detail)
                            .put("first", it.firstMillis)
                            .put("last", it.lastMillis)
                            .put("count", it.count),
                    )
                }
            }.toString()

    private fun decode(json: String?): List<Car> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i ->
                val o = a.getJSONObject(i)
                val protocol = runCatching { ConnectProtocol.valueOf(o.getString("protocol")) }.getOrNull() ?: return@mapNotNull null
                Car(
                    protocol,
                    o.getString("key"),
                    o.optString("name"),
                    o.optString("detail"),
                    o.optLong("first"),
                    o.optLong("last"),
                    o.optInt("count", 1),
                )
            }
        }.getOrDefault(emptyList())
    }
}
