package io.github.ezn24.droidcar.airplay

import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionDiagnosticsTest {
    @Test
    fun distinguishesReceiverSignalsFromSenderFailure() {
        val d = ProjectionDiagnostics()
        assertTrue(d.summary(0, 0).startsWith("no video"))
        assertTrue(d.summary(4, 0).startsWith("no key"))
        assertTrue(d.summary(4, 1).startsWith("no UI"))
        d.command("requestUI")
        d.command("changeModes")
        assertTrue(d.summary(4, 1).contains("requestUI=1 changeModes=1"))
        d.touches.incrementAndGet()
        assertTrue(d.summary(4, 1).startsWith("input observed"))
        repeat(3) { d.command("forceKeyFrame") }
        assertTrue(d.summary(4, 1).startsWith("repeated sync"))
        assertTrue(ProjectionDiagnostics().summary(4, 1).contains("forceKeyFrame=0"))
    }

    @Test
    fun distinguishesDetectLoopFromSilenceAndProgress() {
        val d = TunnelDiagnostics()
        assertTrue(d.summary(false).startsWith("no inbound"))
        repeat(4) { d.receive(true) }
        assertTrue(d.summary(false).contains("DETECT only"))
        d.receive(false)
        assertTrue(d.summary(false).startsWith("negotiating"))
        assertTrue(d.summary(true).startsWith("established"))
    }
}
