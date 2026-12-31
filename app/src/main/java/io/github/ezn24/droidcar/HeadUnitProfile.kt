package io.github.ezn24.droidcar

/**
 * Model-specific exceptions only. ReceiverProfile still owns protocol generation and capability negotiation.
 *
 * This is the one place a head unit is recognised by what it reports (AGENTS.md section 0): code elsewhere asks
 * [identify], [isModel] or [ofIdentity] instead of comparing model strings itself, so a unit's name is written once.
 */
internal enum class HeadUnitProfile(
    /** The model string the unit reports, for profiles that stand for one exact unit. */
    val model: String? = null,
) {
    GENERIC,
    BMW_NBT_EVO,
    BMW_MGU_35_P("MGU-35-P"),

    /** BMW G01 (issue #7): 48 kHz AAC-LC and a smoothed RTP sync clock; confirmed by its owner on this firmware only. */
    BMW_ENTRY_EVO_G01("G01-EntryEVO-0317"),
    VW3260("VW3260"),
    VW4211("VW4211"),
    CADILLAC_A2LL("A2LL"),
    CFMOTO_FA85("FA85"),

    /** Chery Jetour T-1 (issue #9): the car's own button, see [pausesVideoWithCarScreen]. */
    JETOUR_T1("JETOUR T-1"),
    HEYINCAR,
    SMARTBOX,
    CARLINKIT,
    ;

    /** FA85 accepted 100 ms on the same bike and display UUID in issue #1. */
    fun screenLatencyMs(alternate: Boolean): Long = if (!alternate && this == CFMOTO_FA85) 100L else 25L

    /** Name shown in the per-car compatibility choice (Connected cars): the unit, with the car where it is one car. */
    val label: String
        get() =
            when (this) {
                BMW_MGU_35_P -> "BMW MGU-35-P"
                CADILLAC_A2LL -> "Cadillac CT5 · A2LL"
                else -> model ?: name
            }

    /**
     * Whether `hidSetInputMode` goes out before the screen SETUP. Not to the FA85 (issue #1): in DroidCar 1.48.272 four of
     * them went out right before the screen SETUP, which then got no answer for 2 s before the bike dropped its hotspot;
     * slipstream, which runs on the same bike and phone, never sends the command and still got 118 touch reports
     * (its log of 2026-12-12). 1.48.281 sent them after the screen instead; leaving them out matches the working sender.
     */
    fun armsInput(): Boolean = this != CFMOTO_FA85

    /**
     * Whether an AirPlay audio stream is set up (audio SETUP and the RECORD that activates it). Not on the FA85 (issue
     * #1): its /info lists nine audio formats, yet slipstream's working session on the same bike and phone (log of
     * 2026-12-12) set up the screen only, with one RECORD, and stayed up; a later SETUP and second RECORD are steps no
     * working sender has taken there, and receivers of its AirPlay version (475.x) are known to restart on extra
     * requests (section 9 of AGENTS.md). Revisit once a picture has been confirmed on the bike.
     */
    fun sendsAudio(): Boolean = this != CFMOTO_FA85

    /**
     * RECORD goes out once the first key frame is ready, right before it. slipstream does so on the FA85 (issue #1): RECORD
     * starts the unit's watchdog. Elsewhere RECORD comes first (Audi gives 2 s after the screen SETUP, section 9).
     */
    fun recordsWithFirstFrame(): Boolean = this == CFMOTO_FA85

    /**
     * The iAP2 link over Wi-Fi is only kept alive: no identification, MFi or burst of ours, and never our own detect
     * marker, also not after the car worked once. That is all slipstream does on the FA85 (issue #1).
     */
    fun tunnelLinkOnly(): Boolean = this == CFMOTO_FA85

    /**
     * Whether video stops while the car holds the screen (it took it after our requestUI). The Jetour T-1 (issue #9,
     * test build of 2026-12-17) answered every press of the car's button with changeModes TAKE within ~0.1 s, got the
     * full reply catplay's receiver expects, and still showed CarPlay and sent its touches: many Chinese projection layers
     * bring CarPlay to the front when new video arrives, and we kept sending it. Apple's reference receiver
     * (WirelessCarPlay) and LIVI only show their own UI on requestUI and leave the rest to the head unit, so nothing on
     * the wire is wrong. Experiment for this car only: Audi went to MMI and back with the video running (upstream).
     * The modesChanged after requestUI also leaves main audio with the phone here (it lent it to the car before, which
     * the car never asked for).
     */
    fun pausesVideoWithCarScreen(): Boolean = this == JETOUR_T1

    /**
     * Whether the launcher's car button sends requestUI alone and leaves the handover to the car's changeModes. Xiaomi's
     * CarWith does only that ("back to car", 0x10021, fw867/hypercar docs/CARWITH-SOURCE.md). On the Jetour T-1 (issue #9,
     * log of 2026-12-18) our own modesChanged "screen: car" went out within 12 ms of the car's TAKE, before or after it:
     * a car that has already been told the screen is its own may see nothing left to switch. Still inferred, so only
     * there; without a TAKE within [CAR_TAKE_WAIT_MS] the old way follows.
     */
    fun waitsForCarTake(): Boolean = this == JETOUR_T1

    /**
     * Whether a voice key release (siriAction 3, ButtonUp) right after a prewarm (1) counts as a press. Apple's values
     * (CarPlayStation `SiriAction`): 1 = Prewarm, 2 = ButtonDown, 3 = ButtonUp. The FA85 sends 1 on press and 3 on
     * release, never 2 (issue #1, confirmed 2026-12-18). The Jetour T-1 sends the same 1 + 3 when the driver opens the
     * car's own assistant from the wheel (issue #9, 2026-12-22): taken as a press there, it opened our assistant and
     * ended the car's. So only the FA85 reads a release as a press; every other car needs a ButtonDown.
     */
    fun voiceKeyOnRelease(): Boolean = this == CFMOTO_FA85

    /**
     * Whether the media stream ends before the microphone's stream is set up and starts again after it. iDrive 6 answers a
     * speech SETUP with 400 while the car still has the media stream, and then drops the session; the order that works
     * there is media TEARDOWN, speech declared in modesChanged, speech SETUP (BMW i8, hatak30/cp-bridge, 2026-10-16).
     */
    fun endsMediaForVoice(): Boolean = this == BMW_NBT_EVO

    /** Whether one press of the wheel's PLAY arrives as two, see [io.github.ezn24.droidcar.audio.KeyRepeatGuard]. */
    fun repeatsPlayKey(): Boolean = this == BMW_NBT_EVO

    fun recheckHotspot(): Boolean = this == VW3260 || this == VW4211 || this == CFMOTO_FA85

    fun retryService(
        lastMiss: Long?,
        now: Long,
    ): Boolean = this == HEYINCAR && lastMiss != null && now - lastMiss >= 15_000L

    /**
     * Whether [reported] names this profile's unit: trimmed, case ignored, and a trailing `_` ignored (VW sends
     * `VW4211_`). The maker is not checked here; [identify] adds it where a model name alone could be someone else's.
     */
    fun isModel(reported: Any?): Boolean {
        val own = model ?: return false
        val text = (reported as? CharSequence)?.toString()?.trim()?.removeSuffix("_") ?: return false
        return text.equals(own, ignoreCase = true)
    }

    companion object {
        /** The Jetour answered requestUI with its TAKE within 0.1 s every time. */
        const val CAR_TAKE_WAIT_MS = 1_000L

        /** Any BMW Group unit, by the maker it reports. */
        fun isBmw(maker: Any?): Boolean = (maker as? CharSequence)?.trim()?.startsWith("BMW", ignoreCase = true) == true

        private val hey = Regex("auto[\\s_-]*link|heyincar", RegexOption.IGNORE_CASE)
        private val smart = Regex("smart\\s*box", RegexOption.IGNORE_CASE)
        private val carlink = Regex("car\\s*link|auto\\s*kit|cpc200", RegexOption.IGNORE_CASE)

        fun adapter(name: String?): HeadUnitProfile =
            when {
                name == null -> GENERIC
                hey.containsMatchIn(name) -> HEYINCAR
                smart.containsMatchIn(name) -> SMARTBOX
                carlink.containsMatchIn(name) -> CARLINKIT
                else -> GENERIC
            }

        fun identify(
            maker: Any?,
            model: Any?,
        ): HeadUnitProfile {
            val brand = (maker as? CharSequence)?.toString()?.trim().orEmpty()
            val unit = (model as? CharSequence)?.toString()?.trim()?.uppercase() ?: return GENERIC
            return when {
                brand.equals("BMW Group", true) && BMW_MGU_35_P.isModel(unit) -> BMW_MGU_35_P
                brand.startsWith("BMW", true) && unit.contains("NBTEVO") -> BMW_NBT_EVO
                // EntryEvoAudio matched the model alone before it moved here; kept that way (no maker check).
                BMW_ENTRY_EVO_G01.isModel(unit) -> BMW_ENTRY_EVO_G01
                VW4211.isModel(unit) -> VW4211
                VW3260.isModel(unit) -> VW3260
                brand.equals("General Motors", true) && CADILLAC_A2LL.isModel(unit) -> CADILLAC_A2LL
                brand.contains("CHUANGRUI", true) && CFMOTO_FA85.isModel(unit) -> CFMOTO_FA85
                brand.contains("Chery", true) && JETOUR_T1.isModel(unit) -> JETOUR_T1
                else -> GENERIC
            }
        }

        /**
         * The same from `HeadUnitIdentity.last`, the iAP2 identity joined as "maker model" (0x1D01 params 2 and 1,
         * e.g. "General Motors A2LL"): the last word is the model, the rest the maker.
         */
        fun ofIdentity(text: String?): HeadUnitProfile {
            val joined = text?.trim()?.takeIf { it.isNotEmpty() } ?: return GENERIC
            return identify(joined.substringBeforeLast(' ', ""), joined.substringAfterLast(' '))
        }
    }
}
