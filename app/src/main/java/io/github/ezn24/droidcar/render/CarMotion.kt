package io.github.ezn24.droidcar.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Spring curves for the car screen, measured against a real iPhone's CarPlay on ChairPlay (60 fps capture, 2026-12-10):
 * an app opens from its icon to full size in about 85 ms and settles by 180 ms, shrinks back into the icon on Home in
 * about 330 ms with a small overshoot of the icon, dock opens and app switches cross-fade in 200-250 ms.
 * Pure functions: the GL compositor, the dock's View animations and the overlay cards share them.
 */
object CarMotion {
    /** Fast and nearly critically damped: app opening, cards appearing. */
    val OPEN = Spring(response = 0.2f, damping = 0.9f)

    /** Slower with a visible overshoot: an app shrinking back into its icon, the volume panel stretching out. */
    val SETTLE = Spring(response = 0.34f, damping = 0.72f)

    /** Panels sliding out of the dock. */
    val PANEL = Spring(response = 0.32f, damping = 0.8f)

    data class Spring(
        val response: Float,
        val damping: Float,
    ) {
        /** 0 -> 1 (may pass 1 when underdamped) after [seconds]. */
        fun value(seconds: Float): Float {
            if (seconds <= 0f) return 0f
            val omega = 2f * PI.toFloat() / response
            val zeta = damping.coerceIn(0.05f, 0.999f)
            val decay = exp(-zeta * omega * seconds)
            val wd = omega * sqrt(1f - zeta * zeta)
            return 1f - decay * (cos(wd * seconds) + zeta / sqrt(1f - zeta * zeta) * sin(wd * seconds))
        }

        /** Time until the spring stays within 0.5% of its target, in milliseconds. */
        val settleMs: Long by lazy {
            var last = 0L
            var t = 0
            while (t < 3000) {
                if (kotlin.math.abs(1f - value(t / 1000f)) > 0.005f) last = t.toLong()
                t += 4
            }
            last + 4
        }

        fun at(elapsedMs: Long): Float = if (elapsedMs >= settleMs) 1f else value(elapsedMs / 1000f)

        /** For View animations: interpolator over [settleMs]. */
        fun interpolator(): android.animation.TimeInterpolator =
            android.animation.TimeInterpolator { f -> if (f >= 1f) 1f else value(f * settleMs / 1000f) }
    }
}
