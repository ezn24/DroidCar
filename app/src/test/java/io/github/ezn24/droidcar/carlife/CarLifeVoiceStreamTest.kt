package io.github.ezn24.droidcar.carlife

import io.github.ezn24.droidcar.nav.NavInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeVoiceStreamTest {
    private var now = 0L
    private var channelUp = true
    private val events = ArrayList<String>()
    private val voice =
        CarLifeVoiceStream(
            CarLifeVoiceStream.Line.NAVI,
            { channelUp },
            { id, _ -> events += CarLifeProtocol.name(id) },
            { events += "navi=$it" },
            { now },
        )
    private val pcm = ByteArray(640)

    @Test fun aPromptOpensTheChannelAndSilenceClosesIt() {
        assertTrue(voice.frame(pcm, false))
        assertTrue(events.isEmpty())
        voice.frame(pcm, true)
        now = 1_000
        voice.frame(pcm, false) // a pause between two sentences
        now = 1_500
        voice.frame(pcm, false)
        voice.frame(pcm, false)
        assertEquals(listOf("navi=true", "TTS_INIT", "TTS_DATA", "TTS_DATA", "TTS_END", "navi=false"), events)
    }

    @Test fun withoutTheChannelTheSoundIsHandedBack() {
        channelUp = false
        assertFalse(voice.frame(pcm, true))
        assertTrue(events.isEmpty())
        channelUp = true
        assertTrue(voice.frame(pcm, true))
    }

    @Test fun theAssistantUsesItsOwnMessages() {
        val sent = ArrayList<Int>()
        val vr = CarLifeVoiceStream(CarLifeVoiceStream.Line.VR, { true }, { id, _ -> sent += id }, {}, { now })
        vr.frame(pcm, true)
        now = 1_500
        vr.frame(pcm, false)
        assertEquals(listOf(0x00050002, 0x00050003, 0x00050004), sent)
    }

    @Test fun aPromptDoesNotEndTheRoute() {
        val module = ArrayList<Boolean>()
        val nav = CarLifeNavigation({}, { module += it })
        nav.voice(true)
        nav.voice(false)
        assertEquals(listOf(true, false), module)
        nav.subscribe(true)
        nav.update(
            NavInfo(
                source = "test",
                toManeuver =
                    io.github.ezn24.droidcar.iap2.RouteGuidanceUpdate
                        .Distance(300, "300", io.github.ezn24.droidcar.iap2.RouteGuidanceUpdate.UNIT_METERS),
            ),
        )
        nav.voice(true)
        nav.voice(false)
        assertEquals(listOf(true, false, true), module)
    }
}
