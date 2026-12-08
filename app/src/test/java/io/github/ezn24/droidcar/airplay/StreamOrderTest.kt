package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamOrderTest {
    @Test
    fun iDrive6TakesOneRecord() {
        assertTrue(StreamOrder.oneRecord("BMW G32-NBTEvo-0716"))
        assertTrue(StreamOrder.oneRecord("unknown BMW Group F20-NBT-Evo"))
        assertTrue(StreamOrder.oneRecord("Magic Tec. Magic-Car-Link-1.00"))
    }

    @Test
    fun everyoneElseKeepsTheOrderThatWorks() {
        for (identity in listOf("DELPHI MIB3", "BMW MGU-86-BMW", "BMW EntryNav2", "Volkswagen VW3260_", "CHUANGRUI FA85", "unknown", "")) {
            assertFalse(identity, StreamOrder.oneRecord(identity))
        }
    }
}
