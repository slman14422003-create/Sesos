package com.sesos.app

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedPickerTest {
    private fun c(h: Int, conv: Boolean = false) = QualityCandidate(h, conv)

    @Test fun picksBestAtOrUnderTarget() {
        val list = listOf(c(1080), c(720), c(480))
        assertEquals(720, RecommendedPicker.pick(list, 720))
        assertEquals(1080, RecommendedPicker.pick(list, 2160))
    }

    @Test fun fallsBackToLowestAboveTarget() {
        assertEquals(480, RecommendedPicker.pick(listOf(c(1080), c(720), c(480)), 360))
    }

    @Test fun prefersRowsThatPlayWithoutConversion() {
        assertEquals(720, RecommendedPicker.pick(listOf(c(1080, true), c(720), c(480)), 1080))
    }

    @Test fun usesAllRowsWhenEveryRowNeedsConversion() {
        assertEquals(1080, RecommendedPicker.pick(listOf(c(1080, true), c(720, true)), 1080))
    }

    @Test fun emptyListHasNoRecommendation() {
        assertNull(RecommendedPicker.pick(emptyList(), 720))
    }
}

class CodecLabelTest {
    @Test fun mapsYtDlpCodecStrings() {
        assertEquals("H.264", CodecLabel.of("avc1.640028"))
        assertEquals("HEVC", CodecLabel.of("hev1.1.6.L93"))
        assertEquals("HEVC", CodecLabel.of("hvc1.1.6"))
        assertEquals("VP9", CodecLabel.of("vp09.00.40.08"))
        assertEquals("VP9", CodecLabel.of("vp9"))
        assertEquals("AV1", CodecLabel.of("av01.0.08M.08"))
    }

    @Test fun unknownIsNull() {
        assertNull(CodecLabel.of(null))
        assertNull(CodecLabel.of("none"))
        assertNull(CodecLabel.of(""))
    }
}

class ConvertEstimateTest {
    @Test fun legacyDevicesAreSlower() {
        assertEquals(250, ConvertEstimate.seconds(100, true))
        assertEquals(50, ConvertEstimate.seconds(100, false))
        assertEquals(5, ConvertEstimate.minutes(100, true))
    }

    @Test fun minutesAreAtLeastOneWhenDurationKnown() {
        assertEquals(1, ConvertEstimate.minutes(10, false))
        assertEquals(0, ConvertEstimate.minutes(0, true))
        assertEquals(0, ConvertEstimate.minutes(-5, false))
    }
}

class QualitySummaryTest {
    private fun info(heights: List<Int>, options: List<VideoOption>) =
        MediaInfo("u", "t", null, null, 10, heights, true, true, null, options = options)

    @Test fun summaryIsTheHighestQuality() {
        val s = QualitySummaries.of(
            info(listOf(360, 1080, 720), listOf(VideoOption(1080, 1920, 5_000_000L, true, "avc1.x"), VideoOption(720, 1280, 2_000_000L, false)))
        )!!
        assertEquals(1080, s.height)
        assertEquals(1920, s.width)
        assertEquals(5_000_000L, s.sizeBytes)
        assertTrue(s.sizeExact)
        assertEquals("avc1.x", s.vcodec)
    }

    @Test fun missingOptionKeepsHeightWithoutSize() {
        val s = QualitySummaries.of(info(listOf(480), emptyList()))!!
        assertEquals(480, s.height)
        assertNull(s.sizeBytes)
        assertFalse(s.sizeExact)
    }

    @Test fun noHeightsNoSummary() {
        assertNull(QualitySummaries.of(info(emptyList(), emptyList())))
    }
}

class DateGroupingTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()
    private fun sec(s: String) = Instant.parse(s).epochSecond

    @Test fun bucketsByLocalDay() {
        assertEquals(DateBucket.TODAY, DateGrouping.bucket(sec("2026-12-07T00:30:00Z"), now, zone))
        assertEquals(DateBucket.YESTERDAY, DateGrouping.bucket(sec("2026-12-06T23:59:00Z"), now, zone))
        assertEquals(DateBucket.EARLIER, DateGrouping.bucket(sec("2026-12-05T10:00:00Z"), now, zone))
    }

    @Test fun futureTimestampsCountAsToday() {
        assertEquals(DateBucket.TODAY, DateGrouping.bucket(sec("2026-12-09T10:00:00Z"), now, zone))
    }

    @Test fun zoneDecidesTheDay() {
        // 23:30 UTC on the 6th is already the 7th in Damascus (UTC+2/+3)
        assertEquals(DateBucket.TODAY, DateGrouping.bucket(sec("2026-12-06T23:30:00Z"), now, ZoneId.of("Asia/Damascus")))
    }

    @Test fun groupKeepsOrderAndDropsEmptyBuckets() {
        val items = listOf("a" to "2026-12-05T10:00:00Z", "b" to "2026-12-07T09:00:00Z", "c" to "2026-12-07T08:00:00Z")
        val g = DateGrouping.group(items, { sec(it.second) }, now, zone)
        assertEquals(listOf(DateBucket.TODAY, DateBucket.EARLIER), g.map { it.first })
        assertEquals(listOf("b", "c"), g[0].second.map { it.first })
    }
}

class LibraryQueryTest {
    @Test fun normalizeFoldsArabicVariants() {
        assertEquals("احمد", LibraryQuery.normalize("أَحْمد"))
        assertEquals("علي", LibraryQuery.normalize("علىّ"))
        assertEquals("abc", LibraryQuery.normalize("  AbC "))
    }

    @Test fun matchesIgnoresDiacriticsAndCase() {
        assertTrue(LibraryQuery.matches("أغنية جميلة", "اغنيه".replace('ه', 'ة')))
        assertTrue(LibraryQuery.matches("My Video", "video"))
        assertTrue(LibraryQuery.matches("anything", ""))
        assertFalse(LibraryQuery.matches("My Video", "audio"))
    }

    private data class F(val name: String, val size: Long, val added: Long)
    private val files = listOf(F("b", 10, 1), F("A", 30, 2), F("c", 20, 3))

    @Test fun sortsByDateNameAndSize() {
        fun names(o: SortOrder) = LibraryQuery.sorted(files, o, { it.name }, { it.size }, { it.added }).map { it.name }
        assertEquals(listOf("c", "A", "b"), names(SortOrder.DATE))
        assertEquals(listOf("A", "b", "c"), names(SortOrder.NAME))
        assertEquals(listOf("A", "c", "b"), names(SortOrder.SIZE))
    }

    @Test fun equalSizesKeepNewestFirst() {
        val same = listOf(F("x", 5, 1), F("y", 5, 9))
        assertEquals(listOf("y", "x"), LibraryQuery.sorted(same, SortOrder.SIZE, { it.name }, { it.size }, { it.added }).map { it.name })
    }
}

class QuickSiteLayoutTest {
    private val known = listOf("a", "b", "c")

    @Test fun defaultShowsAllInOrder() {
        val l = QuickSiteLayout.default(known)
        assertEquals(known, l.visible)
    }

    @Test fun toggleHidesAndShows() {
        val l = QuickSiteLayout.default(known).toggle("b")
        assertEquals(listOf("a", "c"), l.visible)
        assertEquals(known, l.toggle("b").visible)
        assertEquals(l, l.toggle("zzz"))
    }

    @Test fun moveIsClampedAndKeepsHiddenOnes() {
        val l = QuickSiteLayout.default(known)
        assertEquals(listOf("b", "a", "c"), l.move("a", 1).order)
        assertEquals(listOf("c", "a", "b"), l.move("c", -5).order)
        assertEquals(l, l.move("a", -1))
        assertEquals(l, l.move("zzz", 1))
    }

    @Test fun encodeDecodeRoundTrip() {
        val l = QuickSiteLayout.default(known).move("a", 1).toggle("a")
        assertEquals("b,a,c|a", l.encode())
        assertEquals(l, QuickSiteLayout.decode(l.encode(), known))
    }

    @Test fun decodeIsForgiving() {
        assertEquals(QuickSiteLayout.default(known), QuickSiteLayout.decode(null, known))
        assertEquals(QuickSiteLayout.default(known), QuickSiteLayout.decode("zzz|qqq", known))
        val l = QuickSiteLayout.decode("c,a|a", known)
        assertEquals(listOf("c", "a", "b"), l.order)
        assertEquals(setOf("a"), l.hidden)
    }
}

class LocalizedFormatTest {
    private val units = LocalizedFormat.Units("B", "KB", "MB", "GB")
    private val en = Locale.ENGLISH

    @Test fun sizeUsesBase1024WithDecreasingPrecision() {
        assertEquals("500 B", LocalizedFormat.size(500, en, units))
        assertEquals("2 KB", LocalizedFormat.size(2048, en, units))
        assertEquals("5.0 MB", LocalizedFormat.size(5L * 1024 * 1024, en, units))
        assertEquals("3.00 GB", LocalizedFormat.size(3L * 1024 * 1024 * 1024, en, units))
    }

    @Test fun durationHasHoursOnlyWhenNeeded() {
        assertEquals("0:00", LocalizedFormat.duration(0, en))
        assertEquals("1:05", LocalizedFormat.duration(65, en))
        assertEquals("1:02:05", LocalizedFormat.duration(3725, en))
        assertEquals("0:00", LocalizedFormat.duration(-4, en))
    }

    @Test fun percentIsClamped() {
        assertEquals("50%", LocalizedFormat.percent(0.5f, en))
        assertEquals("100%", LocalizedFormat.percent(3f, en))
        assertEquals("0%", LocalizedFormat.percent(-1f, en))
    }

    @Test fun integerHasNoGrouping() {
        assertEquals("12345", LocalizedFormat.integer(12345, en))
    }
}
