package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecPolicyTest {
    @Test fun compatSelectorOnlyAsksForH264AndAac() {
        val s = CodecPolicy.videoSelector(720, direct = false, progressiveFirst = false, compat = true, avoidAv1 = false)
        assertTrue(s, s.startsWith("bv*[height<=720][vcodec^=avc1][ext=mp4]+ba[acodec^=mp4a]"))
        // the first alternatives never allow another video codec
        val firstThree = s.split("/").take(3)
        assertTrue(firstThree.all { it.contains("[vcodec^=avc1]") })
    }

    @Test fun normalSelectorKeepsOldShapeAndCanSkipAv1() {
        assertEquals(
            "bv*[height<=1080][ext=mp4]+ba[ext=m4a]/bv*[height<=1080]+ba/b[height<=1080]/b",
            CodecPolicy.videoSelector(1080, false, false, compat = false, avoidAv1 = false)
        )
        val s = CodecPolicy.videoSelector(null, false, false, compat = false, avoidAv1 = true)
        assertTrue(s, s.contains("[vcodec!^=av01]"))
    }

    @Test fun directAndInstagramSelectors() {
        assertEquals("b/best", CodecPolicy.videoSelector(720, true, false, true, true))
        assertTrue(CodecPolicy.videoSelector(480, false, true, false, false).startsWith("b[height<=480]/"))
    }

    @Test fun acceptsVideoRules() {
        val none: (String) -> Boolean = { false }
        val all: (String) -> Boolean = { true }
        assertTrue(CodecPolicy.acceptsVideo("avc1.64001f", true, none))
        assertFalse(CodecPolicy.acceptsVideo("av01.0.08M.08", true, all))
        assertFalse(CodecPolicy.acceptsVideo("vp09.00.40.08", true, all))
        assertFalse(CodecPolicy.acceptsVideo("vp9", false, none))
        assertTrue(CodecPolicy.acceptsVideo("vp9", false, all))
        // unknown codec names are never hidden
        assertTrue(CodecPolicy.acceptsVideo("unknown", true, none))
        assertTrue(CodecPolicy.acceptsVideo("none", true, none))
    }

    @Test fun transcoderDecidesWhatToFix() {
        val all: (String) -> Boolean = { true }
        val noAv1: (String) -> Boolean = { it != "video/av01" }
        val h264opus = Transcoder.Probe("video/avc", "audio/opus", 1000, 720)
        assertEquals(Transcoder.Need.AUDIO, Transcoder.need(h264opus, "mp4", all))
        // opus is fine in a webm container
        assertEquals(Transcoder.Need.NONE, Transcoder.need(h264opus, "webm", all))
        val av1 = Transcoder.Probe("video/av01", "audio/mp4a-latm", 1000, 1080)
        assertEquals(Transcoder.Need.VIDEO, Transcoder.need(av1, "mp4", noAv1))
        assertEquals(Transcoder.Need.NONE, Transcoder.need(av1, "mp4", all))
        assertEquals(Transcoder.Need.NONE, Transcoder.need(Transcoder.Probe("video/avc", "audio/mp4a-latm", 1, 480), "mp4", noAv1))
    }

    @Test fun codecAndConvertErrorsAreClassified() {
        fun c(m: String) = ErrorClassifier.classify(RuntimeException(m))
        assertEquals(ErrorType.CONVERT_FAILED, c("ERROR: Postprocessing: Conversion failed!"))
        assertEquals(ErrorType.CONVERT_FAILED, c("Could not write header for output file #0"))
        assertEquals(ErrorType.CODEC_UNSUPPORTED, c("Unknown encoder 'libx264'"))
        assertEquals(ErrorType.CODEC_UNSUPPORTED, c("codec not currently supported in container"))
        // still the old classes
        assertEquals(ErrorType.UNSUPPORTED, c("ERROR: Unsupported URL: https://example.com/x"))
        assertEquals(ErrorType.HTTP_403, c("HTTP Error 403: Forbidden"))
    }

    @Test fun codecErrorsGetOneCompatRetry() {
        assertTrue(RetryPolicy.shouldRetry(ErrorType.CODEC_UNSUPPORTED, 1))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.CODEC_UNSUPPORTED, 2))
        assertTrue(RetryPolicy.shouldRetry(ErrorType.CONVERT_FAILED, 1))
        assertFalse(RetryPolicy.shouldRetry(ErrorType.CONVERT_FAILED, 2))
        assertTrue(RetryPolicy.clearsPartial(ErrorType.CODEC_UNSUPPORTED))
    }
}

class TranscoderFormatTest {
    private val any: (String) -> Boolean = { true }

    @Test fun h264TooBigForTheChipNeedsVideoConversion() {
        val p = Transcoder.Probe("video/avc", "audio/mp4a-latm", 1000, 1080, 1920, 30.0)
        assertEquals(Transcoder.Need.VIDEO, Transcoder.need(p, "mp4", any) { false })
        assertEquals(Transcoder.Need.NONE, Transcoder.need(p, "mp4", any) { true })
    }

    @Test fun defaultFormatCheckKeepsOldBehaviour() {
        val p = Transcoder.Probe("video/avc", "audio/mp4a-latm", 1000, 1080)
        assertEquals(Transcoder.Need.NONE, Transcoder.need(p, "mp4", any))
    }
}
