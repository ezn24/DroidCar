package io.github.ezn24.droidcar

/** Model-specific exceptions only. ReceiverProfile still owns protocol generation and capability negotiation. */
internal enum class HeadUnitProfile {
    GENERIC,
    BMW_NBT_EVO,
    BMW_MGU_35_P,
    VW3260,
    VW4211,
    CADILLAC_A2LL,
    CFMOTO_FA85,
    HEYINCAR,
    SMARTBOX,
    CARLINKIT,
    ;

    /** FA85 accepted 100 ms on the same bike and display UUID in issue #1. */
    fun screenLatencyMs(alternate: Boolean): Long = if (!alternate && this == CFMOTO_FA85) 100L else 25L

    fun recheckHotspot(): Boolean = this == VW3260 || this == VW4211 || this == CFMOTO_FA85

    fun retryService(
        lastMiss: Long?,
        now: Long,
    ): Boolean = this == HEYINCAR && lastMiss != null && now - lastMiss >= 15_000L

    companion object {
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
            val brand = (maker as? String)?.trim().orEmpty()
            val unit = (model as? String)?.trim()?.uppercase() ?: return GENERIC
            return when {
                brand.equals("BMW Group", true) && unit == "MGU-35-P" -> BMW_MGU_35_P
                brand.startsWith("BMW", true) && unit.contains("NBTEVO") -> BMW_NBT_EVO
                unit.removeSuffix("_") == "VW4211" -> VW4211
                unit.removeSuffix("_") == "VW3260" -> VW3260
                brand.equals("General Motors", true) && unit == "A2LL" -> CADILLAC_A2LL
                brand.contains("CHUANGRUI", true) && unit == "FA85" -> CFMOTO_FA85
                else -> GENERIC
            }
        }
    }
}
