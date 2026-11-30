package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPolicyTest {
    private fun f(
        url: String, h: Int, v: Boolean = true, a: Boolean = true, proto: String = "https", ext: String = "mp4",
        vcodec: String = "avc1", manifest: String? = null, tbr: Double = 500.0
    ) = PFmt(url, h, v, a, proto, ext, vcodec, manifest, tbr)

    @Test fun screenCapRoundsUpToTheLadder() {
        assertEquals(480, PreviewPolicy.screenCap(400))
        assertEquals(240, PreviewPolicy.screenCap(100))
        assertEquals(1080, PreviewPolicy.screenCap(2000))
    }

    @Test fun smallScreenMobileAndDataSaverCaps() {
        assertEquals(1080, PreviewPolicy.policyCap(1080, smallScreen = false, dataSaver = false, mobile = false))
        assertEquals(480, PreviewPolicy.policyCap(1080, smallScreen = true, dataSaver = false, mobile = false))
        assertEquals(480, PreviewPolicy.policyCap(1080, smallScreen = false, dataSaver = false, mobile = true))
        assertEquals(360, PreviewPolicy.policyCap(1080, smallScreen = false, dataSaver = true, mobile = false))
        assertEquals(240, PreviewPolicy.policyCap(240, smallScreen = true, dataSaver = true, mobile = true))
    }

    @Test fun bandwidthCapKeepsHeadroomAndNeverGuesses() {
        assertNull(PreviewPolicy.bandwidthCap(0))
        assertEquals(240, PreviewPolicy.bandwidthCap(100_000))
        assertEquals(240, PreviewPolicy.bandwidthCap(1_000_000))
        assertEquals(480, PreviewPolicy.bandwidthCap(2_000_000))
        assertEquals(1080, PreviewPolicy.bandwidthCap(10_000_000))
    }

    @Test fun ladderSteps() {
        assertEquals(720, PreviewPolicy.nextUp(480))
        assertEquals(1080, PreviewPolicy.nextUp(1080))
        assertEquals(360, PreviewPolicy.nextDown(480))
        assertEquals(240, PreviewPolicy.nextDown(240))
    }

    @Test fun governorDropsAtOnceInTheFirstSeconds() {
        val g = QualityGovernor(1080, 720)
        assertEquals(240, g.onSample(500_000, false))
    }

    @Test fun governorDropsSlowerLaterAndRisesSlowest() {
        val g = QualityGovernor(1080, 480)
        repeat(5) { assertNull(g.onSample(5_000_000, false)) }
        assertNull(g.onSample(500_000, false))
        assertEquals(240, g.onSample(500_000, false))

        val up = QualityGovernor(1080, 240)
        repeat(5) { assertNull(up.onSample(10_000_000, false)) }
        assertEquals(360, up.onSample(10_000_000, false))
    }

    @Test fun governorStepsDownOnRebufferingAndRespectsPolicy() {
        assertEquals(480, QualityGovernor(1080, 720).onSample(10_000_000, true))
        val capped = QualityGovernor(480, 480)
        repeat(20) { assertNull(capped.onSample(50_000_000, false)) }
    }

    @Test fun progressiveMp4PicksTheBestUnderTheCap() {
        val c = PreviewSelector.candidates(listOf(f("a", 360), f("b", 720)))
        assertEquals("a", PreviewSelector.choose(c, 480)?.stream?.video)
        assertEquals("b", PreviewSelector.choose(c, 1080)?.stream?.video)
        assertTrue(c.none { it.adaptive })
    }

    @Test fun hlsAndDashManifestsAreAdaptiveCandidates() {
        val hls = PreviewSelector.candidates(listOf(f("v1", 720, proto = "m3u8_native", manifest = "m")))
        val pickedHls = PreviewSelector.choose(hls, 480)
        assertTrue(pickedHls!!.adaptive && pickedHls.stream.hls && pickedHls.stream.video == "m")

        val dash = PreviewSelector.candidates(listOf(f("d1", 1080, proto = "http_dash_segments", manifest = "d")))
        val pickedDash = PreviewSelector.choose(dash, 480)
        assertTrue(pickedDash!!.adaptive && pickedDash.stream.dash && pickedDash.stream.video == "d")
    }

    @Test fun separateVideoAndAudioArePlayedTogether() {
        val c = PreviewSelector.candidates(
            listOf(
                f("v", 480, a = false, tbr = 800.0),
                f("au", 0, v = false, ext = "m4a", tbr = 128.0)
            )
        )
        val p = PreviewSelector.choose(c, 480)
        assertEquals("v", p?.stream?.video)
        assertEquals("au", p?.stream?.audio)
    }

    @Test fun exactFitProgressiveBeatsAManifest() {
        val c = PreviewSelector.candidates(
            listOf(f("p", 480), f("v1", 720, proto = "m3u8_native", manifest = "m"))
        )
        assertEquals("p", PreviewSelector.choose(c, 480)?.stream?.video)
    }

    @Test fun nothingToChooseFrom() {
        assertNull(PreviewSelector.choose(emptyList(), 480))
    }
}
