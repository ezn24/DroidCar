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
}
