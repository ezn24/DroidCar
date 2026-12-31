package io.github.ezn24.droidcar.airplay

/**
 * The app a car's own key asks for (`requestUI` with a url: BMW's wheel phone key, ChairPlay's Maps / Media / Phone). An
 * iPhone opens that app; DroidCar only took the screen back until 2026-12-31, so the keys did nothing (owner, ChairPlay).
 */
internal enum class CarScreenRequest {
    MAP,
    MUSIC,
    PHONE,
    ;

    companion object {
        /**
         * null = CarPlay as it is. The Magic-Car-Link box ([box]) sends `nowplaying:` at every return to CarPlay (issue #16,
         * 10 times in one log), nobody pressed a music key there.
         */
        fun of(
            url: Any?,
            box: Boolean,
        ): CarScreenRequest? =
            when ((url as? String)?.trim()?.lowercase()) {
                "maps:" -> MAP
                "nowplaying:", "music:" -> if (box) null else MUSIC
                "mobilephone:", "tel:" -> PHONE
                else -> null
            }
    }
}
