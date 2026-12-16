package io.github.ezn24.droidcar.airplay

/**
 * The main-screen transfer a head unit's `changeModes` asks for. AirPlay resource arbitration names the resource
 * (`resourceID` 1 = main screen, 2 = main audio) and the transfer from the head unit's side: 1 take, 2 untake,
 * 3 borrow, 4 unborrow (field names as CarPlayStation sends them, read for facts only).
 */
internal enum class ModeTransfer {
    TAKE,
    UNTAKE,
    BORROW,
    UNBORROW,
    ;

    companion object {
        private const val MAIN_SCREEN = 1

        /** The screen transfer in [params] (the command's `params` dict); null when it names no screen resource. */
        fun screenTransfer(params: Any?): ModeTransfer? {
            val resources = (params as? Map<*, *>)?.get("resources") as? List<*> ?: return null
            val screen =
                resources
                    .mapNotNull { it as? Map<*, *> }
                    .firstOrNull { (it["resourceID"] as? Number)?.toInt() == MAIN_SCREEN } ?: return null
            return when ((screen["transferType"] as? Number)?.toInt()) {
                1 -> TAKE
                2 -> UNTAKE
                3 -> BORROW
                4 -> UNBORROW
                else -> null
            }
        }
    }
}
