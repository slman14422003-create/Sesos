package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ResolutionAndSizeTest {
    @Test fun fullHdAndHdAreNamedFromRealDimensions() {
        assertEquals("Full HD (1080p)", Resolution.label(1920, 1080))
        assertEquals("HD (720p)", Resolution.label(1280, 720))
        assertEquals("SD (480p)", Resolution.label(854, 480))
    }

    @Test fun qhdAndUhdOnlyWhenTheDimensionsQualify() {
        assertEquals("2K QHD (1440p)", Resolution.label(2560, 1440))
        assertEquals("4K UHD (2160p)", Resolution.label(3840, 2160))
        // wide 1080p and 1200p screens are not 2K
        assertEquals("Full HD (1080p)", Resolution.label(2048, 1080))
        assertEquals("Full HD (1080p)", Resolution.label(1920, 1200))
    }

    @Test fun unknownWidthUsesTheHeightAsShortSide() {
        assertEquals("Full HD (1080p)", Resolution.label(0, 1080))
        assertEquals("HD (720p)", Resolution.label(0, 720))
        assertEquals("2K QHD (1440p)", Resolution.label(0, 1440))
        assertEquals("SD", Resolution.label(0, 0))
    }

    @Test fun portraitVideoIsNamedByItsShortSide() {
        assertEquals("Full HD (1080p)", Resolution.label(1080, 1920))
        assertEquals("HD (720p)", Resolution.label(720, 1280))
    }

    @Test fun sizeText() {
        assertEquals("512 B", SizeText.bytes(512))
        assertEquals("2 KB", SizeText.bytes(2048))
        assertEquals("5.0 MB", SizeText.bytes(5L * 1024 * 1024))
        assertEquals("1.50 GB", SizeText.bytes(1536L * 1024 * 1024))
    }
}
