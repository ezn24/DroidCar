package io.github.ezn24.droidcar

import io.github.ezn24.droidcar.audio.VwCaptureGuard
import io.github.ezn24.droidcar.video.VwAvc
import io.github.ezn24.droidcar.video.annexBToLengthPrefixed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitProfileTest {
    @Test
    fun keepsVerifiedAndUnknownReceiversSeparate() {
        assertEquals(HeadUnitProfile.BMW_MGU_35_P, HeadUnitProfile.identify(" BMW Group ", "mgu-35-p"))
        assertEquals(HeadUnitProfile.BMW_NBT_EVO, HeadUnitProfile.identify("BMW Group", "F20-NBTEvo-0716"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify("BMW Group", "MGU-35-P2"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify(null, "MGU-35-P"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify("BMW", "A2LL"))
        assertEquals(HeadUnitProfile.CADILLAC_A2LL, HeadUnitProfile.identify("General Motors", "A2LL"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify(null, null))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify("Audi", "VW42110"))
        assertEquals(HeadUnitProfile.CFMOTO_FA85, HeadUnitProfile.identify("GUANGZHOU CHUANGRUI", "FA85"))
        assertEquals(HeadUnitProfile.VW3260, HeadUnitProfile.identify(null, "VW3260_"))
        assertEquals(HeadUnitProfile.VW4211, HeadUnitProfile.identify(null, "VW4211"))
        assertFalse(HeadUnitProfile.BMW_MGU_35_P.recheckHotspot())
        assertTrue(HeadUnitProfile.VW3260.recheckHotspot())
    }

    @Test
    fun modelNamesLiveOnlyInTheProfile() {
        // The checks that compared these strings in place before 2026-12-16 must keep their answers.
        assertTrue(HeadUnitProfile.BMW_ENTRY_EVO_G01.isModel(" g01-entryevo-0317 "))
        assertFalse(HeadUnitProfile.BMW_ENTRY_EVO_G01.isModel("G01-EntryEVO-0420"))
        assertEquals(HeadUnitProfile.BMW_ENTRY_EVO_G01, HeadUnitProfile.identify(null, "G01-EntryEVO-0317"))
        assertTrue(HeadUnitProfile.CFMOTO_FA85.isModel("FA85"))
        assertFalse(HeadUnitProfile.CFMOTO_FA85.isModel("FA850"))
        assertFalse(HeadUnitProfile.CFMOTO_FA85.isModel(null))
        assertFalse(HeadUnitProfile.GENERIC.isModel("FA85"))
        assertTrue(HeadUnitProfile.VW4211.isModel("VW4211_"))
        assertEquals("VW4211", HeadUnitProfile.VW4211.model)
        assertEquals("VW4211", HeadUnitProfile.VW4211.label)
        assertEquals("Cadillac CT5 · A2LL", HeadUnitProfile.CADILLAC_A2LL.label)
        // slipstream never arms touch on the FA85 and still gets touch reports (issue #1)
        assertFalse(HeadUnitProfile.CFMOTO_FA85.armsInput())
        assertTrue(HeadUnitProfile.GENERIC.armsInput())
        assertTrue(HeadUnitProfile.VW4211.armsInput())
        // slipstream's working FA85 session had a screen stream only
        assertFalse(HeadUnitProfile.CFMOTO_FA85.sendsAudio())
        assertTrue(HeadUnitProfile.GENERIC.sendsAudio())
        assertTrue(HeadUnitProfile.BMW_ENTRY_EVO_G01.sendsAudio())
    }

    @Test
    fun onlyTheJetourPausesVideoWhileTheCarHoldsTheScreen() {
        // Maker and model as the car of issue #9 reports them
        val jetour = HeadUnitProfile.identify("Chery Commercial Vehicle (Anhui) Company Limited", "JETOUR T-1")
        assertEquals(HeadUnitProfile.JETOUR_T1, jetour)
        assertTrue(jetour.pausesVideoWithCarScreen())
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.identify(null, "JETOUR T-1"))
        assertFalse(HeadUnitProfile.GENERIC.pausesVideoWithCarScreen())
        assertFalse(HeadUnitProfile.CADILLAC_A2LL.pausesVideoWithCarScreen())
    }

    @Test
    fun iap2IdentityTextNamesTheSameUnit() {
        assertEquals(HeadUnitProfile.CADILLAC_A2LL, HeadUnitProfile.ofIdentity("General Motors A2LL"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.ofIdentity("Buick A2LL"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.ofIdentity("A2LL"))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.ofIdentity(""))
        assertEquals(HeadUnitProfile.GENERIC, HeadUnitProfile.ofIdentity(null))
        assertEquals(HeadUnitProfile.CFMOTO_FA85, HeadUnitProfile.ofIdentity("GUANGZHOU CHUANGRUI FA85"))
    }

    @Test
    fun heyincarRetryDoesNotApplyToOtherAdapters() {
        assertEquals(HeadUnitProfile.SMARTBOX, HeadUnitProfile.adapter("smartBox"))
        assertEquals(HeadUnitProfile.CARLINKIT, HeadUnitProfile.adapter("Carlinkit"))
        val hey = HeadUnitProfile.adapter("Auto_Link-D34D")
        assertEquals(HeadUnitProfile.HEYINCAR, hey)
        assertFalse(hey.retryService(1L, 15000L))
        assertTrue(hey.retryService(1L, 15001L))
        assertFalse(HeadUnitProfile.CARLINKIT.retryService(1L, 30000L))
        assertFalse(HeadUnitProfile.GENERIC.retryService(1L, 30000L))
    }

    @Test
    fun vwNeedsIdrEvenWhenConfigurationOrOtherSlicesComeFirst() {
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x64, 0, 40)
        val p = byteArrayOf(0, 0, 1, 0x41, 5)
        val idr = byteArrayOf(0, 0, 1, 0x65, 1)

        fun hasIdr(bytes: ByteArray) = VwAvc.containsIdr(requireNotNull(annexBToLengthPrefixed(bytes)))
        assertTrue(hasIdr(sps + idr))
        assertFalse(hasIdr(sps + p))
        assertFalse(VwAvc.containsIdr(byteArrayOf(0, 0, 0, 7, 0x65)))
        assertFalse(VwAvc.containsIdr(byteArrayOf(-1, -1, -1, -1, 0x65)))
        assertFalse(VwAvc.containsIdr(byteArrayOf(0, 0, 0, 0)))
    }

    @Test
    fun onlyRespondToActiveCaptureWithRepeatedUnderruns() {
        assertFalse(VwCaptureGuard.starved(0, 100))
        assertFalse(VwCaptureGuard.starved(400, 1))
        assertFalse(VwCaptureGuard.starved(1000, 8))
        assertTrue(VwCaptureGuard.starved(400, 8))
    }

    @Test
    fun onlyTheBikeFollowsSlipstreamsStart() {
        assertEquals(listOf(HeadUnitProfile.CFMOTO_FA85), HeadUnitProfile.entries.filter { it.recordsWithFirstFrame() })
        assertEquals(listOf(HeadUnitProfile.CFMOTO_FA85), HeadUnitProfile.entries.filter { it.tunnelLinkOnly() })
    }

    @Test
    fun onlyTheJetourIsLeftToTakeTheScreenItself() {
        assertEquals(listOf(HeadUnitProfile.JETOUR_T1), HeadUnitProfile.entries.filter { it.waitsForCarTake() })
    }
}
