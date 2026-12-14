package io.github.ezn24.droidcar.render

/** Only bypass interpolation on a native pixel grid. SurfaceTexture may flip the Y axis. */
internal fun nativePixelGrid(
    width: Int,
    height: Int,
    x0: Float,
    x1: Float,
    y0: Float,
    y1: Float,
    u0: Float,
    u1: Float,
    m: FloatArray,
): Boolean =
    width > 0 && height > 0 && x1 - x0 == width.toFloat() && y1 - y0 == height.toFloat() &&
        x0 % 1f == 0f && y0 % 1f == 0f && u0 == 0f && u1 == 1f &&
        m[0] == 1f && m[1] == 0f && m[4] == 0f && m[12] == 0f &&
        ((m[5] == 1f && m[13] == 0f) || (m[5] == -1f && m[13] == 1f))
