package io.github.ezn24.droidcar.util

import org.junit.Assert.assertEquals
import org.junit.Test

class LogCountersTest {
    @Test
    fun pastedSessionCountersAreNotIssueLinks() {
        val log = "VIDEO: frame #1 208B (key #1) sent\nAIRPLAY: retry #2\nVIDEO: keepAlive #3\nTIMING: timesync reply #4"
        val expected = "VIDEO: frame=1 208B (key=1) sent\nAIRPLAY: retry=2\nVIDEO: keepAlive=3\nTIMING: timesync reply=4"
        assertEquals(expected, LogCounters.format(log))
        assertEquals(expected, LogCounters.format(expected))
    }

    @Test
    fun oldLogsIncludeParenthesizedAndParameterNumbers() {
        val log = "ctrl invitation (#6, receiver=12)\r\nparams: #1(71B) #2(4B)\nparams: #0=abcd #1=ef"
        assertEquals(
            "ctrl invitation (count=6, receiver=12)\r\nparams: param[1](71B) param[2](4B)\nparams: param[0]=abcd param[1]=ef",
            LogCounters.format(log),
        )
    }

    @Test
    fun displayAndTouchIndicesStayReadable() {
        assertEquals("opened on display=2: display=3 app t7", LogCounters.format("opened on #2: #3 app t7"))
        assertEquals("slot=1(35,20)↓", LogCounters.format("#1(35,20)↓"))
    }

    @Test
    fun leaveUnrelatedValuesAlone() {
        val log = "ssid=CAR#123 color=#123456 https://example.org/path#123 name=\"Model #5\" C# frame #12ab"
        assertEquals(log, LogCounters.format(log))
    }
}
