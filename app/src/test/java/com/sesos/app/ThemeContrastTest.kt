package com.sesos.app

import com.sesos.app.ui.Contrast
import com.sesos.app.ui.SesosPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    @Test fun ratioMatchesKnownValues() {
        assertEquals(21.0, Contrast.ratio(0x000000, 0xFFFFFF), 0.01)
        assertEquals(1.0, Contrast.ratio(0x777777, 0x777777), 0.0001)
        // #767676 on white is the classic 4.54:1 grey
        assertEquals(4.54, Contrast.ratio(0x767676, 0xFFFFFF), 0.02)
    }

    @Test fun everyPaletteMeetsWcagAa() {
        for (p in SesosPalette.all) {
            val failures = p.checks().filter { Contrast.ratio(it.fg, it.bg) < it.min }
                .map { "${it.label}: ${"%.2f".format(Contrast.ratio(it.fg, it.bg))} < ${it.min}" }
            assertTrue("Contrast failures in ${p.name}: $failures", failures.isEmpty())
        }
    }

    @Test fun darkGrayHasADistinctSurfaceLadder() {
        val d = SesosPalette.DarkGray
        val steps = listOf(d.surfaceContainerLowest, d.surface, d.surfaceContainer, d.surfaceContainerHigh, d.surfaceContainerHighest)
        val lum = steps.map { Contrast.luminance(it) }
        assertEquals(lum.sorted(), lum)
        assertEquals(lum.size, lum.toSet().size)
    }

    @Test fun trueBlackBackgroundIsBlack() {
        assertEquals(0x000000, SesosPalette.TrueBlack.background)
        assertEquals(0x121212, SesosPalette.DarkGray.background)
    }
}
