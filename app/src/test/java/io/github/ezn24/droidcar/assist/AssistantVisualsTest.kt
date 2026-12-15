package io.github.ezn24.droidcar.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AssistantVisualsTest {
    @Test
    fun displayMoveShortensButNeverExtendsTheHold() {
        val deadline = assistantHoldDeadline(1000L, 0L, false)
        assertEquals(2800L, deadline)
        assertEquals(2000L, assistantHoldDeadline(1600L, deadline, true))
        assertEquals(deadline, assistantHoldDeadline(2700L, deadline, true))
        assertEquals(0L, assistantHoldDeadline(1700L, 0L, true))
    }

    @Test
    fun handoffRequiresHotwordWithoutManualRecognition() {
        val hot = "00:40 rec start uid:99503 session:1 src:HOTWORD not silenced pack:com.google.android.googlequicksearchbox"
        val manual = "00:41 rec update uid:10268 session:2 src:VOICE_RECOGNITION not silenced pack:com.google.android.googlequicksearchbox"
        assertEquals(true, googleHotwordOnly(hot))
        assertEquals(false, googleHotwordOnly("$manual\n$hot"))
        assertEquals(false, googleHotwordOnly("$hot\n" + hot.replace("start", "stop")))
        assertEquals(false, googleHotwordOnly(hot.replace("not silenced", "silenced")))
        assertEquals(false, googleHotwordOnly(hot.replace("googlequicksearchbox", "other")))
    }

    @Test
    fun defaultsToGlowButHonorsAnExplicitOptOut() {
        assertEquals(AssistantMode.GLOW, assistantMode(null, null))
        assertEquals(AssistantMode.GLOW, assistantMode(null, true))
        assertEquals(AssistantMode.OFF, assistantMode(null, false))
        assertEquals(AssistantMode.NATIVE, assistantMode("NATIVE", false))
        assertEquals(AssistantMode.OFF, assistantMode("OFF", true))
    }

    @Test
    fun providerSignalsWorkWithOrWithoutAnOverlay() {
        assertEquals(AssistantPhase.REQUESTED, assistantPhase(true, false, false))
        assertEquals(AssistantPhase.LISTENING, assistantPhase(false, true, false))
        assertEquals(AssistantPhase.LISTENING, assistantPhase(true, true, true))
        assertEquals(AssistantPhase.ACTIVE, assistantPhase(false, false, true))
        assertEquals(AssistantPhase.IDLE, assistantPhase(false, false, false))
    }

    @Test
    fun interruptionAndDismissalAreContinuous() {
        val entry = AssistantGlow().change(AssistantPhase.LISTENING, 100)
        assertEquals(0f, entry.intensity(100), 0.001f)
        assertEquals(1f, entry.intensity(340), 0.001f)
        assertSame(entry, entry.change(AssistantPhase.LISTENING, 150))
        val exit = entry.change(AssistantPhase.IDLE, 220)
        assertEquals(0.5f, exit.intensity(220), 0.001f)
        assertEquals(0f, exit.intensity(580), 0.001f)
        val again = exit.change(AssistantPhase.REQUESTED, 400)
        assertEquals(exit.intensity(400), again.intensity(400), 0.001f)
    }
}
