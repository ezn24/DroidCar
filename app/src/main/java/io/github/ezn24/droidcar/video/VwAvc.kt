package io.github.ezn24.droidcar.video

/** Inspect the actual length-prefixed payload before a VW decoder restart. */
internal object VwAvc {
    fun containsIdr(frame: ByteArray): Boolean {
        var pos = 0
        var idr = false
        while (pos < frame.size) {
            if (frame.size - pos < 5) return false
            var size = 0
            repeat(4) { size = (size shl 8) or (frame[pos++].toInt() and 255) }
            if (size <= 0 || size > frame.size - pos) return false
            if (frame[pos].toInt() and 0x9f == 5) idr = true
            pos += size
        }
        return idr
    }
}
