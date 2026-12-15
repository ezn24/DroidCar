package io.github.ezn24.droidcar.launcher

internal fun dashboardReturn(
    width: Int,
    height: Int,
    dx: Float,
    dy: Float,
    elapsedMs: Long,
): Boolean {
    val edge = minOf(width, height)
    if (edge <= 0 || dx <= kotlin.math.abs(dy) * 1.5f || dx < edge * 0.09f) return false
    return dx >= edge * 0.28f || (elapsedMs > 0 && dx * 1000 >= edge * 0.8f * elapsedMs)
}
