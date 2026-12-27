package io.github.ezn24.droidcar.airplay

import io.github.ezn24.droidcar.HeadUnitProfile

/**
 * Whether the phone opens the iAP2 link over Wi-Fi itself, and whether it asks for stream type 130. A receiver with AirPlay
 * 475.8.2 rebooted 0.5-0.9 s after RECORD because of them; waiting for its own marker and leaving out type 130 fixed it on
 * the device (wangxso/mcarplay#223). The CFMOTO 1000MT-X (issue #1) has the same version and opens that link itself.
 */
object TunnelPolicy {
    // Limit the workaround to the /info pair from the two MGU resets. NBT Evo uses the normal path.
    internal fun isBmwMgu35(
        manufacturer: Any?,
        model: Any?,
    ): Boolean = HeadUnitProfile.identify(manufacturer, model) == HeadUnitProfile.BMW_MGU_35_P

    enum class Detect {
        /** The phone sends the detect marker right after the screen SETUP, as captured on an Audi. */
        AT_ONCE,

        /** Only if the car has not sent a marker for [FALLBACK_MILLIS]: it needs the link within about 10 s. */
        IF_SILENT,

        /** Never; the car's marker is answered. */
        ANSWER_ONLY,
    }

    const val FALLBACK_MILLIS = 2_000L

    private val AUDI = listOf("audi", "delphi", "porsche", "skoda", "seat")

    /** [workedBefore] = this car projected with DroidCar already: nothing changes for it. */
    fun detect(
        identity: String,
        sourceVersion: String?,
        workedBefore: Boolean,
        bmwMgu35: Boolean = false,
    ): Detect =
        when {
            // Old builds recorded a surface attachment as a success even if the MGU never left its connecting screen.
            bmwMgu35 -> Detect.ANSWER_ONLY
            workedBefore || AUDI.any { identity.contains(it, ignoreCase = true) } -> Detect.AT_ONCE
            fragile(sourceVersion) -> Detect.ANSWER_ONLY
            isVw(identity) -> Detect.IF_SILENT
            else -> Detect.ANSWER_ONLY
        }

    /** A receiver that enables iAPChannel in the session SETUP wants the stream; the others only get it as before. */
    fun askForTunnelStream(
        identity: String,
        sourceVersion: String?,
        workedBefore: Boolean,
        channelEnabled: Boolean,
    ): Boolean = channelEnabled || workedBefore || !(fragile(sourceVersion) || isVw(identity))

    private fun fragile(sourceVersion: String?) = sourceVersion?.startsWith("475.") == true

    /**
     * Whether the screen and the sound are given back to the car before the last TEARDOWN ([AirPlayClient.teardownSession]).
     * Audi and Volkswagen group units (MIB3): without it an Audi A4L stayed on a black CarPlay page with its Bluetooth
     * taken and could not be connected again until the head unit was restarted.
     */
    fun returnsScreenFirst(identity: String) = isVw(identity) || AUDI.any { identity.contains(it, ignoreCase = true) }

    /**
     * Whether prompts may get a sound stream of their own next to the music (type 101). Not on Volkswagen group units: a
     * VW3263 (issue #14, 2026-12-25) rebooted when the ringtone asked for one, with the same SETUP form; why is not known.
     */
    fun ownSoundStreams(identity: String) = !returnsScreenFirst(identity)

    fun isVw(identity: String) = identity.contains("volkswagen", ignoreCase = true) || VW_MODEL.containsMatchIn(identity)

    /** The models report VW3260_, VW4131, VW4211 ...; the manufacturer may be somebody else (Toppower). */
    private val VW_MODEL = Regex("\\bvw\\d{4}", RegexOption.IGNORE_CASE)
}
