package io.github.ezn24.droidcar.bt

import android.content.Context
import io.github.ezn24.droidcar.shizuku.Shell
import io.github.ezn24.droidcar.util.Bg

/**
 * "Pair again as a CarPlay phone" (user request 2026-12-11): a car that decides between CarPlay and Android Auto when it
 * pairs (Toyota RAV4: no menu for it, preferred the phone's own Android Auto) may store a phone that publishes Android
 * Auto's service as an Android Auto phone and never call DroidCar's CarPlay service (inferred). This turns the phone's
 * Android Auto off (disabled, not uninstalled) and deletes the phone's own pairing with the car, so the next pairing sees
 * only the CarPlay services. Deleting the pairing on the car is left to the driver; no app can do it.
 *
 * Android Auto comes back on as soon as any projection connects ([restore] from the session hooks), when the user ends
 * the connection, and at the next start if DroidCar died in between: a disabled Android Auto must never be left behind.
 * Whether a car checks again at every connection (then Android Auto would have to stay off) is not known.
 * (unverified on a real car)
 */
object CarPlayRepair {
    const val ANDROID_AUTO = "com.google.android.projection.gearhead"
    private const val PREFS = "carplay_repair"
    private const val KEY_DISABLED_BY_US = "aa_disabled_by_us"

    /** The user id `pm` acts for: the profile DroidCar runs in. */
    private fun userId() = android.os.Process.myUid() / 100_000

    private fun aaEnabled(context: Context): Boolean =
        runCatching {
            context.packageManager
                .getApplicationInfo(ANDROID_AUTO, 0)
                .enabled
        }.getOrDefault(false)

    /** True while DroidCar holds Android Auto disabled (and has to switch it back on). */
    fun holdsAndroidAutoOff(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISABLED_BY_US, false)

    /**
     * Turns Android Auto off and deletes the phone's pairing with [carAddress] (null = none known; the driver deletes it).
     * Background thread; needs Shizuku. Returns whether Android Auto is off now.
     */
    fun start(
        context: Context,
        carAddress: String?,
        log: (String) -> Unit,
    ): Boolean {
        val app = context.applicationContext
        if (aaEnabled(app)) {
            val r = Shell.exec("pm disable-user --user ${userId()} $ANDROID_AUTO", timeoutMs = 8000)
            // Read back: `pm` prints its result on stdout, but only the package state counts
            val off = !aaEnabled(app)
            if (off) {
                app
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_DISABLED_BY_US, true)
                    .apply()
            }
            log("REPAIR: Android Auto disabled=${if (off) "yes" else "no"} (${r.output.trim().take(120)})")
            if (!off) return false
        } else {
            log("REPAIR: Android Auto is not installed or already off")
        }
        if (carAddress != null) {
            val result =
                runCatching {
                    io.github.ezn24.droidcar.shizuku.CarInputClient.service
                        ?.forgetBond(carAddress)
                }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
            log("REPAIR: the phone's pairing with $carAddress deleted: ${result ?: "Shizuku not ready"}")
        }
        return true
    }

    /** Switches Android Auto back on if DroidCar switched it off. Any thread. */
    fun restore(
        context: Context,
        reason: String,
        log: (String) -> Unit,
    ) {
        val app = context.applicationContext
        if (!holdsAndroidAutoOff(app)) return
        Bg.run("aa-restore") {
            val r = Shell.exec("pm enable --user ${userId()} $ANDROID_AUTO", timeoutMs = 8000)
            val on = aaEnabled(app)
            if (on) {
                app
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_DISABLED_BY_US, false)
                    .apply()
            }
            log("REPAIR: Android Auto enabled again ($reason): ${if (on) "yes" else "no, ${r.output.trim().take(120)}"}")
        }
    }
}
