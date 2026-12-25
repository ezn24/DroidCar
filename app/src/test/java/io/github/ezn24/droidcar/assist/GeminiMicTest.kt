package io.github.ezn24.droidcar.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiMicTest {
    private val component =
        "com.google.android.googlequicksearchbox/" +
            "com.google.android.apps.search.assistant.surfaces.voice.robin.ui.floaty.activity.FloatyActivity"
    private val tree =
        """
        ACTIVITY $component abc displayId=338(type=VIRTUAL)
              mResumed=true mStopped=false mFinished=false
            View Hierarchy:
              com.android.internal.policy.DecorView{abc V.E...... R....... 0,0-1786,720 aid=2}
                Frame{abc V.E...... ........ 0,473-1786,720}
                  Container{abc V.E...... ........ 1025,0-1786,247}
                    Plate{abc V.E...... ........ 67,100-694,234}
                      Wave{abc GFED..C.. ........ 0,0-80,80 #1 app:id/assistant_robin_floaty_single_line_voice_wave_view}
                      Mic{abc V.E...... ........ 440,27-520,107 #2 app:id/assistant_robin_floaty_single_line_mic_button}
                        Button{abc VFED..C.. ........ 0,0-80,80 #3 app:id/assistant_robin_mic_button}
        """.trimIndent()

    @Test
    fun locatesCurrentButtonAfterLayoutChange() {
        assertEquals(GeminiMic(1572, 640, false), geminiMic(tree, 338))
        val active = tree.replace("GFED", "VFED").replace("440,27-520", "520,27-600")
        assertEquals(GeminiMic(1652, 640, true), geminiMic(active, 338))
    }

    @Test
    fun rejectsInvalidTargets() {
        assertNull(geminiMic(tree, 337))
        assertNull(geminiMic(tree.replace("338", "0"), 0))
        for (part in listOf("FloatyActivity", "mResumed=true", "assistant_robin_floaty_single_line_mic_button", "VFED..C..")) {
            assertNull(geminiMic(tree.replace(part, "unknown"), 338))
        }
        assertNull(geminiMic(tree.replace("V.E......", "G.E......"), 338))
        assertNull(geminiMic(tree.replace("440,27-520", "700,27-780"), 338))
    }

    @Test
    fun aHotwordQuestionIsToldFromDictation() {
        assertTrue(hotwordOnlyRecording(""))
        assertTrue(hotwordOnlyRecording("com.google.android.googlequicksearchbox source=1999 device=15"))
        assertTrue(hotwordOnlyRecording("com.whatsapp source=7 device=15"))
        assertFalse(hotwordOnlyRecording("com.google.android.googlequicksearchbox source=6 device=15"))
        assertFalse(hotwordOnlyRecording("unknown (SecurityException)"))
        assertFalse(hotwordOnlyRecording(null))
    }

    @Test
    fun startsOnlyWhenIdle() {
        assertTrue(allowGeminiTap("", false))
        assertFalse(allowGeminiTap("", true))
        assertFalse(allowGeminiTap("unknown", false))
        assertFalse(allowGeminiTap("com.google.android.googlequicksearchbox source=6 device=25", false))
    }
}
