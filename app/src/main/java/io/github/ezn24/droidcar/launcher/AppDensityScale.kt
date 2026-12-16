package io.github.ezn24.droidcar.launcher

/** Pure policy for per-car app UI sizing; null means restore the display's native density. */
internal object AppDensityScale {
    const val MIN_DENSITY_DPI = 120
    const val MAX_DENSITY_DPI = 640
    const val MIN_SCALE = 0.8f
    const val MAX_SCALE = 1.5f

    fun desiredDensity(
        autoDensityDpi: Int,
        scale: Float?,
    ): Int? {
        if (autoDensityDpi <= 0 || scale == null || !scale.isFinite()) return null
        if (scale == 1f) return null
        val bounded = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        return (autoDensityDpi * bounded).toInt().coerceIn(MIN_DENSITY_DPI, MAX_DENSITY_DPI)
    }
}
