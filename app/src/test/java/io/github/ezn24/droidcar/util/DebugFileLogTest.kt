package io.github.ezn24.droidcar.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Log "this launch" slice: export gives only the current session by default, and earlier rounds must not leak in.
 * The boundaries come from real scenarios -- an old-version file without a marker, a marker appearing multiple times, a file just truncated at 2MB.
 */
class DebugFileLogTest {
    @Test
    fun keepsOnlyContentAfterLastMarker() {
        val text =
            "old line 1\n" +
                "old line 2\n" +
                "[12:00:00.000] ${DebugFileLog.SESSION_MARKER}\n" +
                "previous run line\n" +
                "[13:00:00.000] ${DebugFileLog.SESSION_MARKER}\n" +
                "current line A\ncurrent line B\n"

        val slice = DebugFileLog.currentSessionSlice(text)

        assertTrue(slice.contains("current line A"))
        assertTrue(slice.contains("current line B"))
        // Nothing from the previous round or earlier may appear (the marker itself should not remain in the body either)
        assertTrue(!slice.contains("previous run line"))
        assertTrue(!slice.contains("old line 1"))
        assertTrue(!slice.contains(DebugFileLog.SESSION_MARKER))
    }

    @Test
    fun fallsBackToWholeTextWithoutMarker() {
        val text = "line 1\nline 2\n"
        assertEquals(text, DebugFileLog.currentSessionSlice(text))
    }

    @Test
    fun emptyFileStaysEmpty() {
        assertEquals("", DebugFileLog.currentSessionSlice(""))
    }

    @Test
    fun markerAsLastLineYieldsEmptySlice() {
        // Marker just written, no other logs yet: slice is empty, the export layer falls back to the UI buffer
        val text = "[13:00:00.000] ${DebugFileLog.SESSION_MARKER}\n"
        assertEquals("\n", DebugFileLog.currentSessionSlice(text))
    }

    @Test
    fun aFullLogKeepsItsNewestHalf() {
        val lines = (1..100).joinToString("\n", postfix = "\n") { "line $it" }
        val kept = DebugFileLog.newestHalf(DebugFileLog.SESSION_MARKER + "\n" + lines, "[t] ")
        assertTrue(kept.startsWith("[t] " + DebugFileLog.SESSION_MARKER))
        assertTrue(kept.endsWith("line 99\nline 100\n"))
        assertTrue("line 1\n" !in kept)
        // A run that began in the kept half has its own marker already
        val late = DebugFileLog.newestHalf(lines + DebugFileLog.SESSION_MARKER + "\nnew run\n", "[t] ")
        assertEquals(1, late.split(DebugFileLog.SESSION_MARKER).size - 1)
    }
}
