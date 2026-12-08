package io.github.ezn24.droidcar.bt

/** Which paired devices are tried when no car was chosen. Without Android calls (unit tested). */
internal object AutoCandidates {
    // BluetoothClass.Device values
    private const val HEADSET = 0x0404
    private const val LOUDSPEAKER = 0x0414
    private const val HEADPHONES = 0x0418
    private const val PORTABLE_AUDIO = 0x041C
    private const val MAJOR_WEARABLE = 0x0700

    fun isPersonal(
        major: Int?,
        device: Int?,
    ): Boolean = major == MAJOR_WEARABLE || device in setOf(HEADSET, LOUDSPEAKER, HEADPHONES, PORTABLE_AUDIO)

    /** Connected ones only, if there are any; else those that worked before; else a single unknown one. */
    fun <T> pick(
        cars: List<T>,
        linked: (T) -> Boolean,
        knownToWork: (T) -> Boolean,
    ): List<T> {
        cars.filter(linked).let { if (it.isNotEmpty()) return it }
        cars.filter(knownToWork).let { if (it.isNotEmpty()) return it }
        return if (cars.size == 1) cars else emptyList()
    }
}
