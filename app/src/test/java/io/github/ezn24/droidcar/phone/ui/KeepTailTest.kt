package io.github.ezn24.droidcar.phone.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepTailTest {
    private val wj = "⁠"
    private val nbsp = " "

    private fun plain(s: String) = s.replace(wj, "").replace(nbsp, " ")

    @Test
    fun lastTwoCjkCharactersAreJoined() {
        assertEquals("虛擬屏與觸控可${wj}用", keepTail("虛擬屏與觸控可用"))
    }

    @Test
    fun bracketKeepsItsContentTogether() {
        assertEquals("語音助理（實${wj}驗$wj）", keepTail("語音助理（實驗）"))
        assertEquals("連線（需${nbsp}Shizuku$wj）$wj。", keepTail("連線（需 Shizuku）。"))
    }

    @Test
    fun shortBracketAtTheEndStaysWhole() {
        assertEquals("存成 PNG（需${wj}已${wj}連${wj}線$wj）", keepTail("存成 PNG（需已連線）"))
    }

    @Test
    fun textIsUnchangedApartFromJoiners() {
        for (s in listOf("Hello world", "a", "", "。", "abc\n可用", "org.fcitx.fcitx5.android.ez.action.SET_FLOATING_KEYBOARD")) {
            assertEquals(s, plain(keepTail(s)))
        }
    }

    @Test
    fun longLastWordIsLeftAlone() {
        val s = "廣播 · org.fcitx.fcitx5.android.ez"
        assertEquals(s, plain(keepTail(s)))
        assertEquals("Send verylongidentifierhere", keepTail("Send verylongidentifierhere"))
    }

    @Test
    fun englishKeepsLastTwoWordsTogether() {
        assertEquals("Turn on the${nbsp}screen", keepTail("Turn on the screen"))
    }

    @Test
    fun descriptionsBreakAtFullWidthPunctuation() {
        assertEquals("開：不鎖屏 閒置時蓋上暗幕 點兩下喚醒\n關：照常鎖屏", plain(descriptionText("開：不鎖屏，閒置時蓋上暗幕，點兩下喚醒。關：照常鎖屏。")))
        assertEquals("Turn it on, then wait.", plain(descriptionText("Turn it on, then wait.")))
    }

    @Test
    fun shortDotListsStayOnOneLine() {
        assertEquals("測試範圍 · 駕駛風險 · 系統許可權", plain(clauseLines("測試範圍 · 駕駛風險 · 系統許可權")))
        assertEquals("shell 許可權已就緒\n虛擬屏與觸控可用", plain(clauseLines("shell 許可權已就緒 · 虛擬屏與觸控可用")))
    }
}
