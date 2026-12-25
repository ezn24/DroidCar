package io.github.ezn24.droidcar.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTurnTest {
    private val turn = AssistantTurn()

    private fun at(
        now: Long,
        preparing: Boolean = false,
        listening: Boolean = false,
        replying: Boolean = false,
        micAt: Long = 0,
        voiceAt: Long = 0,
        over: Boolean = false,
        offline: Boolean = false,
    ) = turn.next(AssistantTurn.Signals(preparing, listening, replying, micAt, voiceAt, over, offline), now)

    @Test
    fun aQuestionIsFollowedToItsAnswer() {
        assertEquals(AssistantNote.PREPARING, at(1_000, preparing = true, listening = true))
        assertEquals(AssistantNote.SPEAK, at(2_000, listening = true, micAt = 2_000, voiceAt = 500))
        assertEquals(AssistantNote.HEARING, at(3_000, listening = true, micAt = 3_000, voiceAt = 2_900))
        assertEquals(AssistantNote.THINKING, at(4_000, micAt = 4_000, voiceAt = 3_500))
        assertEquals(AssistantNote.THINKING, at(7_000, micAt = 7_000, voiceAt = 3_500))
        assertEquals(AssistantNote.ANSWERING, at(8_000, replying = true))
        assertEquals(AssistantNote.NONE, at(12_000))
    }

    @Test
    fun silenceIsSaidOnlyWhenTheCarMicrophoneWasInUse() {
        at(1_000, listening = true, micAt = 1_000)
        assertEquals(AssistantNote.NOT_HEARD, at(6_000, micAt = 5_900))
        assertEquals(AssistantNote.NONE, at(10_000))
        at(20_000, listening = true, micAt = 5_900)
        assertEquals(AssistantNote.THINKING, at(25_000, micAt = 5_900))
        // On the phone's microphone only Gemini's own time limit says so
        at(40_000, listening = true)
        assertEquals(AssistantNote.NOT_HEARD, at(50_400))
    }

    @Test
    fun aConversationThatEndsWithoutAReplySaysSo() {
        at(1_000, listening = true, micAt = 1_000, voiceAt = 1_100)
        assertEquals(AssistantNote.THINKING, at(5_000))
        assertEquals(AssistantNote.NO_ANSWER, at(9_000, over = true))
        assertEquals(AssistantNote.NO_ANSWER, at(12_000, over = true))
        assertEquals(AssistantNote.NONE, at(13_000, over = true))
    }

    @Test
    fun withoutInternetNothingElseIsPromised() {
        assertEquals(AssistantNote.OFFLINE, at(1_000, listening = true, offline = true))
        assertEquals(AssistantNote.OFFLINE, at(5_000, offline = true, over = true))
        assertEquals(AssistantNote.NONE, at(9_000, offline = true, over = true))
        // Back on: the next question is an ordinary one
        assertEquals(AssistantNote.SPEAK, at(20_000, listening = true))
        assertEquals(AssistantNote.ANSWERING, at(25_000, replying = true))
    }

    @Test
    fun aChimeIsNoReply() {
        val talk = SustainedSound(minMs = 1_200, gapMs = 500)
        assertFalse(talk.feed(true, 0))
        assertFalse(talk.feed(true, 600))
        // Another chime later starts over
        assertFalse(talk.feed(true, 2_000))
        assertFalse(talk.feed(false, 2_300))
        assertTrue((2_400L..3_400L step 200).map { talk.feed(true, it) }.last())
    }
}
