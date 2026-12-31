package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModeTransferTest {
    private fun params(vararg resources: Map<String, Any>) = mapOf("resources" to resources.toList(), "reasonStr" to "video focus")

    @Test
    fun carTakingTheScreenIsATake() {
        val p = params(mapOf("resourceID" to 1L, "transferType" to 1L, "transferPriority" to 500L))
        assertEquals(ModeTransfer.TAKE, ModeTransfer.screenTransfer(p))
    }

    @Test
    fun screenIsFoundAmongOtherResources() {
        val p = params(mapOf("resourceID" to 2L, "transferType" to 3L), mapOf("resourceID" to 1L, "transferType" to 4L))
        assertEquals(ModeTransfer.UNBORROW, ModeTransfer.screenTransfer(p))
    }

    @Test
    fun noScreenResourceMeansNoScreenTransfer() {
        assertNull(ModeTransfer.screenTransfer(params(mapOf("resourceID" to 2L, "transferType" to 1L))))
        assertNull(ModeTransfer.screenTransfer(mapOf("appStates" to emptyList<Any>())))
        assertNull(ModeTransfer.screenTransfer(null))
    }

    @Test
    fun borrowedScreenStaysThePhonesForGood() {
        val camera = ScreenOwnership().after(ModeTransfer.BORROW, 0)
        assertEquals(2L to 1L, camera.entity to camera.permanentEntity)
        assertEquals(false, camera.touchReclaims(60_000))
        assertEquals(false, camera.after(ModeTransfer.UNBORROW, 5).withCar)
    }

    @Test
    fun aTouchLongAfterTheCarTookTheScreenMeansItShowsCarPlay() {
        val car = ScreenOwnership().after(ModeTransfer.BORROW, 0).after(ModeTransfer.TAKE, 2_000)
        assertEquals(2L to 2L, car.entity to car.permanentEntity)
        assertEquals(false, car.touchReclaims(2_500))
        assertEquals(true, car.touchReclaims(3_100))
    }

    @Test
    fun aBorrowOfTheCarsOwnScreenReturnsItToTheCar() {
        val voice = ScreenOwnership().after(ModeTransfer.TAKE, 0).after(ModeTransfer.BORROW, 10)
        assertEquals(false, voice.touchReclaims(60_000))
        assertEquals(true, voice.after(ModeTransfer.UNBORROW, 20).carOwns)
    }

    /** BMW MGU-35-P after a parking manoeuvre, 2026-12-26: the screen is back with the last borrow, not the first. */
    @Test
    fun numberedBorrowsStack() {
        fun step(
            modes: CarModes,
            type: Long,
            id: Long,
        ) = modes.after(params(mapOf("resourceID" to 1L, "transferType" to type, "borrowID" to id)), 0)
        var modes = step(step(step(CarModes(), 3, 0), 3, 1), 3, 2)
        modes = step(step(modes, 4, 2), 4, 1)
        assertEquals(true, modes.screen.withCar)
        assertEquals(false, step(modes, 4, 0).screen.withCar)
        // A borrow from an earlier session is returned in a new one
        assertEquals(false, step(CarModes(), 4, 3).screen.withCar)
    }

    /** Jetour T-1 (issue #9): the car's assistant is closed while the reversing camera is still shown. */
    @Test
    fun namedBorrowsStack() {
        fun step(
            modes: CarModes,
            type: Long,
            id: String,
        ) = modes.after(params(mapOf("resourceID" to 1L, "transferType" to type, "borrowID" to id)), 0)
        val both = step(step(CarModes(), 3, "backupCamera"), 3, "nativeVR")
        val camera = step(both, 4, "nativeVR")
        assertEquals(true, camera.screen.withCar)
        assertEquals(false, step(camera, 4, "backupCamera").screen.withCar)
    }

    @Test
    fun unnumberedBorrowsEndWithAnyReturn() {
        val camera = ScreenOwnership().after(ModeTransfer.BORROW, 0)
        assertEquals(false, camera.after(ModeTransfer.UNBORROW, 1, "7").withCar)
        assertEquals(false, ScreenOwnership().after(ModeTransfer.BORROW, 0, "7").after(ModeTransfer.UNBORROW, 1).withCar)
    }

    private fun resource(
        modes: CarModes,
        id: Long,
    ) = (modes.toParams()["resources"] as List<*>).map { it as Map<*, *> }.first { it["resourceID"] == id }

    @Test
    fun theReplyToATakeGivesTheScreenAndKeepsTheMusic() {
        val modes = CarModes().after(params(mapOf("resourceID" to 1L, "transferType" to 1L)), 0)
        assertEquals(listOf<Any?>(2L, 2L), listOf(resource(modes, 1)["entity"], resource(modes, 1)["permanentEntity"]))
        assertEquals(listOf<Any?>(1L, 1L), listOf(resource(modes, 2)["entity"], resource(modes, 2)["permanentEntity"]))
    }

    @Test
    fun theCarsAssistantBorrowsScreenAudioAndSpeech() {
        val both = arrayOf(mapOf("resourceID" to 1L, "transferType" to 3L), mapOf("resourceID" to 2L, "transferType" to 3L))
        val speaking = mapOf("appStates" to listOf(mapOf("appStateID" to 1L, "speechMode" to 1L)))
        val modes = CarModes().after(params(*both), 0).after(speaking, 1)
        assertEquals(listOf<Any?>(2L, 1L), listOf(resource(modes, 2)["entity"], resource(modes, 2)["permanentEntity"]))
        val speech = (modes.toParams()["appStates"] as List<*>).map { it as Map<*, *> }.first { it["appStateID"] == 1L }
        assertEquals(listOf<Any?>(2L, 1L), listOf(speech["entity"], speech["speechMode"]))
    }

    /** The body HyperCar sends an Audi MIB3 before the TEARDOWN: 2 / 2 for both resources, no app state left. */
    @Test
    fun theLastDeclarationGivesEverythingBack() {
        val modes = CarModes(phoneSpeech = 2, guidance = true).givenBack(5)
        for (id in listOf(1L, 2L)) {
            assertEquals(listOf<Any?>(2L, 2L), listOf(resource(modes, id)["entity"], resource(modes, id)["permanentEntity"]))
        }
        val states = (modes.toParams()["appStates"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf<Any?>(0L, 0L, 0L), states.map { it["entity"] })
        assertEquals(-1L, states.first { it["appStateID"] == 1L }["speechMode"])
        assertEquals(true, TunnelPolicy.returnsScreenFirst("VW BT 2831 VW3263_ Volkswagen"))
        assertEquals(true, TunnelPolicy.returnsScreenFirst("AUDI MMI DELPHI"))
        assertEquals(false, TunnelPolicy.returnsScreenFirst("BMW MGU-35-P"))
    }
}
