package io.github.ezn24.droidcar.video

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamPaceTest {
    private val pace = StreamPace()

    private fun rates() = pace.main(60) to pace.cluster(30)

    @Test
    fun aGoodLinkAndOneBadSecondChangeNothing() {
        repeat(100) { pace.sample(congested = false, atFloor = false) }
        pace.sample(congested = true, atFloor = false)
        pace.sample(congested = false, atFloor = false)
        pace.sample(congested = true, atFloor = false)
        assertEquals(60 to 30, rates())
    }

    @Test
    fun theClusterGoesFirstAndTheMainPictureOnlyAtTheLowestBitrate() {
        repeat(2) { pace.sample(congested = true, atFloor = false) }
        assertEquals(60 to 10, rates())
        repeat(5) { pace.sample(congested = true, atFloor = false) }
        assertEquals(60 to 10, rates())
        pace.sample(congested = true, atFloor = true)
        assertEquals(30 to 10, rates())
        repeat(8) { pace.sample(congested = false, atFloor = true) }
        assertEquals(60 to 10, rates())
        repeat(8) { pace.sample(congested = false, atFloor = false) }
        assertEquals(60 to 30, rates())
    }

    @Test
    fun aHotPhoneSlowsDownUntilItHasCooled() {
        pace.thermal(2)
        assertEquals(60 to 30, rates())
        pace.thermal(3)
        assertEquals(30 to 10, rates())
        pace.thermal(2)
        assertEquals(30 to 10, rates())
        pace.thermal(1)
        assertEquals(60 to 30, rates())
    }

    @Test
    fun aSlowerSettingIsNeverRaised() {
        pace.thermal(4)
        assertEquals(24, pace.main(24))
        assertEquals(5, pace.cluster(5))
    }

    @Test
    fun theBitrateControllerReportsEachSecond() {
        val seen = ArrayList<Pair<Boolean, Boolean>>()
        val rate = AdaptiveBitrateController(4_000_000) { congested, atFloor -> seen += congested to atFloor }
        rate.frame(0, 0, 0)
        rate.frame(1_000, 0, 3)
        rate.frame(2_000, 0, 3)
        rate.frame(3_000, 0, 3)
        rate.frame(4_000, 0, 0)
        // Whether it was at the floor before this second's change
        assertEquals(listOf(true to false, true to false, true to true, false to true), seen)
    }
}
