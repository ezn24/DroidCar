package io.github.ezn24.droidcar.airplay

/**
 * Receivers that take RECORD only once. Elsewhere sound joins after RECORD and a second RECORD brings it in: the Audi resets
 * the session when nothing comes within 2 s of the screen SETUP, and its audio SETUP takes that long. BMW's iDrive 6
 * (NBT Evo) closed its AirPlay service 3-17 ms after the second RECORD, ran for minutes with one RECORD after the audio
 * SETUP, and waited 6.4 s for it without complaint (jjuugk/CarPToCarL; fw867/hypercar also negotiates sound first there).
 * The JYBOX / Magic-Car-Link box answers the second one with an error. Facts from those projects, unverified by us.
 */
object StreamOrder {
    private val BOXES = listOf("magic-car-link", "jybox")
    private val ONE_RECORD = listOf("nbtevo", "nbt-evo", "nbt evo") + BOXES

    /**
     * Cars whose decoder starts from nothing when CarPlay comes back after their own screen: VideoConfig goes out again
     * with the key frame. Magic-Car-Link box on a Honda (issue #16, 2026-12-26): black for good after the factory
     * navigation, sound and touch fine, with a key frame every 30 s but the config only once. BMW MGU-35-P: the same
     * after the reversing camera (owner, same day).
     */
    fun configOnReturn(identity: String): Boolean = oneRecord(identity) || identity.contains("MGU", ignoreCase = true)

    /** A wireless box between the phone and the car, which acts as the head unit. */
    fun isBox(identity: String): Boolean = BOXES.any { identity.contains(it, ignoreCase = true) }

    /** [identity] = maker and model from iAP2 and from /info, in any order. */
    fun oneRecord(identity: String): Boolean = ONE_RECORD.any { identity.contains(it, ignoreCase = true) }
}
