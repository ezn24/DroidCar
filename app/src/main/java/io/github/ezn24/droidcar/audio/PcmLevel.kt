package io.github.ezn24.droidcar.audio

import kotlin.math.abs

/** Amount and loudness of 16-bit little-endian PCM, for the log. One writer, any reader. */
internal class PcmLevel {
    @Volatile private var bytes = 0L

    @Volatile private var peak = 0

    fun add(
        data: ByteArray,
        offset: Int,
        length: Int,
    ) {
        var top = peak
        var i = offset
        while (i + 1 < offset + length) {
            val sample = (data[i].toInt() and 0xff) or (data[i + 1].toInt() shl 8)
            top = maxOf(top, abs(sample))
            i += 2
        }
        peak = top
        bytes += length
    }

    fun describe(): String = if (bytes == 0L) "the car sent nothing" else "${bytes / 1024} KB from the car, peak $peak of 32767"
}
