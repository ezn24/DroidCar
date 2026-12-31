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
        const val MAIN_SCREEN = 1
        const val MAIN_AUDIO = 2

        /** The screen transfer in [params] (the command's `params` dict); null when it names no screen resource. */
        fun screenTransfer(params: Any?): ModeTransfer? = transfer(params, MAIN_SCREEN)

        fun transfer(
            params: Any?,
            resourceId: Int,
        ): ModeTransfer? =
            when ((resource(params, resourceId)?.get("transferType") as? Number)?.toInt()) {
                1 -> TAKE
                2 -> UNTAKE
                3 -> BORROW
                4 -> UNBORROW
                else -> null
            }

        /** Which borrow a borrow / unborrow is about, a number or a name; null when the car does not tell them apart. */
        fun borrowId(
            params: Any?,
            resourceId: Int,
        ): String? =
            when (val id = resource(params, resourceId)?.get("borrowID")) {
                is Number -> id.toLong().toString()
                is String -> id.takeIf { it.isNotEmpty() }
                else -> null
            }

        /** Why the car asks (`reasonStr`), free text; null when it does not say. */
        fun reason(params: Any?): String? = (params as? Map<*, *>)?.get("reasonStr") as? String

        private fun resource(
            params: Any?,
            resourceId: Int,
        ): Map<*, *>? =
            ((params as? Map<*, *>)?.get("resources") as? List<*>)
                ?.mapNotNull { it as? Map<*, *> }
                ?.firstOrNull { (it["resourceID"] as? Number)?.toInt() == resourceId }
    }
}

/**
 * Screen, audio and app states as both ends see them. The car's `changeModes` is a request whose answer carries the new
 * state: receivers read `params.resources` from the reply (catplay's receiver fails the call without it, CarPlayStation
 * reads the same path). A bare 200 left the Jetour T-1 on CarPlay although it had asked for its own screen (issue #9).
 */
internal data class CarModes(
    val screen: ScreenOwnership = ScreenOwnership(),
    val audio: ScreenOwnership = ScreenOwnership(),
    /** The car's own speech session (-1 none, 1 speaking, 2 recognising), phone call and route guidance. */
    val speech: Long = NO_SPEECH,
    /**
     * The phone's own assistant (-1 none, 1 speaking, 2 recognising), declared as speech owned by the phone as an iPhone
     * does for Siri (Apple's reference receiver reads appStateID 1 with entity and speechMode). See
     * [io.github.ezn24.droidcar.airplay.AirPlayClient.setPhoneSpeech].
     */
    val phoneSpeech: Long = NO_SPEECH,
    val call: Boolean = false,
    val guidance: Boolean = false,
) {
    /** The state after the car's `changeModes` [params]. */
    fun after(
        params: Any?,
        now: Long,
    ): CarModes {
        val states = ((params as? Map<*, *>)?.get("appStates") as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }

        fun ScreenOwnership.moved(id: Int) =
            ModeTransfer.transfer(params, id)?.let { after(it, now, ModeTransfer.borrowId(params, id)) } ?: this

        fun state(id: Int) = states.firstOrNull { (it["appStateID"] as? Number)?.toInt() == id }
        return copy(
            screen = screen.moved(ModeTransfer.MAIN_SCREEN),
            audio = audio.moved(ModeTransfer.MAIN_AUDIO),
            speech = (state(SPEECH)?.get("speechMode") as? Number)?.toLong() ?: speech,
            call = state(CALL)?.get("state") as? Boolean ?: call,
            guidance = state(GUIDANCE)?.get("state") as? Boolean ?: guidance,
        )
    }

    /** `params` of modesChanged and of the changeModes reply. Entities: 0 = nobody, 1 = phone, 2 = car. */
    fun toParams(): Map<String, Any?> {
        fun app(
            id: Int,
            car: Boolean,
            phone: Boolean = false,
        ) = linkedMapOf<String, Any?>(
            "appStateID" to id.toLong(),
            "entity" to
                if (car) {
                    2L
                } else if (phone) {
                    1L
                } else {
                    0L
                },
        )

        fun resource(
            id: Int,
            owner: ScreenOwnership,
        ) = linkedMapOf<String, Any?>(
            "resourceID" to id.toLong(),
            "entity" to owner.entity,
            "permanentEntity" to owner.permanentEntity,
        )
        return linkedMapOf(
            "appStates" to
                listOf(
                    app(CALL, call),
                    app(GUIDANCE, guidance),
                    if (phoneSpeech > 0) {
                        app(SPEECH, car = false, phone = true).apply { put("speechMode", phoneSpeech) }
                    } else {
                        app(SPEECH, speech > 0).apply { put("speechMode", if (speech > 0) speech else NO_SPEECH) }
                    },
                ),
            "resources" to listOf(resource(ModeTransfer.MAIN_SCREEN, screen), resource(ModeTransfer.MAIN_AUDIO, audio)),
        )
    }

    /** Everything back to the car, nothing of the phone's left: the last modesChanged of a session. */
    fun givenBack(now: Long): CarModes {
        val car = ScreenOwnership(carOwns = true, since = now)
        return CarModes(screen = car, audio = car)
    }

    private companion object {
        const val SPEECH = 1
        const val CALL = 2
        const val GUIDANCE = 3
        const val NO_SPEECH = -1L
    }
}

/**
 * Who has the main screen (or main audio), as we last told the car. A borrow (reversing camera, the car's voice assistant) leaves the
 * phone the permanent owner; a take makes the car that.
 *
 * Borrows are numbered and stack: a BMW (MGU-35-P, 2026-12-26) borrowed the screen six times while parking (borrowID 0-5)
 * and returned them one by one within 40 ms. The screen is back only when none is left; before, the first return already
 * told the car the phone had it. The Jetour T-1 names them instead (`backupCamera`, `nativeVR`, logs of issue #9): until
 * 2026-12-30 a name was not read, so its assistant's return also ended a reversing camera still on the screen.
 */
internal data class ScreenOwnership(
    val carOwns: Boolean = false,
    val borrows: Set<String> = emptySet(),
    val since: Long = 0L,
) {
    val borrowed get() = borrows.isNotEmpty()
    val withCar get() = carOwns || borrowed

    /** modesChanged entity / permanentEntity: 1 = phone, 2 = car. */
    val entity get() = if (withCar) 2L else 1L
    val permanentEntity get() = if (carOwns) 2L else 1L

    fun after(
        transfer: ModeTransfer,
        now: Long,
        borrowId: String? = null,
    ) = when (transfer) {
        ModeTransfer.TAKE -> ScreenOwnership(carOwns = true, since = now)
        ModeTransfer.UNTAKE -> ScreenOwnership(since = now)
        ModeTransfer.BORROW -> copy(borrows = borrows + (borrowId ?: UNNUMBERED), since = now)
        ModeTransfer.UNBORROW -> copy(borrows = if (borrowId == null) emptySet() else borrows - borrowId - UNNUMBERED, since = now)
    }

    /**
     * A finger on the CarPlay picture means the car shows it although the screen counts as the car's: the Jetour T-1 took
     * the screen after every reversing-camera view and sent touches seconds later (issue #9; it got no proper answer then). Never
     * during a borrow: that may be the reversing camera.
     */
    fun touchReclaims(now: Long) = carOwns && !borrowed && now - since > SETTLE_MS

    private companion object {
        /** A finger still down from the tap that gave the screen away. */
        const val SETTLE_MS = 1_000L

        const val UNNUMBERED = ""
    }
}
