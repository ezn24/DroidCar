package io.github.ezn24.droidcar.net

import io.github.ezn24.droidcar.net.InviteWait.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class InviteWaitTest {
    private val start = 100_000L

    private fun decide(
        after: Long,
        invitedAt: Long = 0L,
        carSeenAt: Long = 0L,
        weVisibleAt: Long = 0L,
    ) = InviteWait.decide(start + after, start, invitedAt, carSeenAt, weVisibleAt)

    @Test
    fun aVisibleVwIsNotConnectedBeforeItInvites() {
        // Issue #2: the car was visible 0.1 s after the join, we were 0.9 s after it, the invitation came 0.1 s later
        assertEquals(Decision.WAIT, decide(100, carSeenAt = start + 60))
        assertEquals(Decision.WAIT, decide(2_500, carSeenAt = start + 60, weVisibleAt = start + 900))
        assertEquals(Decision.INVITED, decide(1_000, invitedAt = start + 990, carSeenAt = start + 60, weVisibleAt = start + 900))
    }

    @Test
    fun theGraceStartsWhenWeAreVisible() {
        assertEquals(Decision.WAIT, decide(3_800, carSeenAt = start + 60, weVisibleAt = start + 900))
        assertEquals(Decision.NOT_INVITED, decide(3_900, carSeenAt = start + 60, weVisibleAt = start + 900))
        assertEquals("never longer than this", Decision.NOT_INVITED, decide(InviteWait.MAX_MILLIS, carSeenAt = start + 60))
    }

    @Test
    fun anOldInvitationDoesNotCount() {
        assertEquals(Decision.INVITED, decide(0, invitedAt = start - 13_000))
        assertEquals(Decision.WAIT, decide(0, invitedAt = start - 42_000))
    }

    @Test
    fun nothingSeenGoesOnAsBefore() {
        assertEquals(Decision.WAIT, decide(3_900, weVisibleAt = start))
        assertEquals(Decision.BLIND, decide(4_000, weVisibleAt = start))
    }
}
