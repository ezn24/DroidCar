package io.github.ezn24.droidcar.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayMovesTest {
    @Test
    fun `one move per request`() {
        val moves = OverlayMoves()
        assertTrue(moves.claim(8754, 180))
        assertFalse(moves.claim(8754, 180))
        assertTrue(moves.claim(8755, 180))
        assertFalse(moves.claim(-1, 180))
    }

    @Test
    fun `a new request moves the same task again`() {
        val moves = OverlayMoves()
        assertTrue(moves.claim(8754, 180))
        moves.newRequest(shownOnCar = false)
        assertTrue(moves.claim(8754, 180))
    }

    @Test
    fun `an overlay shown on the car keeps its memory`() {
        val moves = OverlayMoves()
        assertTrue(moves.claim(8754, 180))
        moves.newRequest(shownOnCar = true)
        assertEquals(8754, moves.task)
        assertFalse(moves.claim(8754, 180))
    }
}
