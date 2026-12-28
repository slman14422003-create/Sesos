package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntegrityAndCleanerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun expectFailure(type: ErrorType, block: () -> Unit) {
        try { block(); fail("expected DownloadFailure") } catch (e: DownloadFailure) { assertEquals(type, e.type) }
    }

    @Test fun emptyListIsUnsupported() = expectFailure(ErrorType.UNSUPPORTED) {
        Integrity.verify(emptyList(), Kind.VIDEO, null, -1)
    }

    @Test fun zeroByteFileIsNeverComplete() = expectFailure(ErrorType.NETWORK) {
        Integrity.verify(listOf(tmp.newFile("a.mp4")), Kind.VIDEO, null, -1)
    }

    @Test fun leftoverPartMeansIncomplete() = expectFailure(ErrorType.NETWORK) {
        val f = tmp.newFile("b.mp4"); f.writeText("data")
        tmp.newFile("b.mp4.part")
        Integrity.verify(listOf(f), Kind.VIDEO, null, -1)
    }

    @Test fun shorterThanAdvertisedIsIncomplete() = expectFailure(ErrorType.NETWORK) {
        val f = tmp.newFile("c.mp4"); f.writeText("12345")
        Integrity.verify(listOf(f), Kind.VIDEO, "https://x/y.mp4", 100)
    }

    @Test fun completeFilePasses() {
        val f = tmp.newFile("d.mp4"); f.writeText("12345")
        Integrity.verify(listOf(f), Kind.VIDEO, "https://x/y.mp4", 5)
        Integrity.verify(listOf(f), Kind.AUDIO, null, -1)
    }

    @Test fun cleanerNeverTouchesLiveOrResumableFiles() {
        val day = 24L * 3600_000L
        assertEquals(TempCleaner.Action.KEEP, TempCleaner.decide(true, "DONE", null, 30 * day))
        assertEquals(TempCleaner.Action.KEEP, TempCleaner.decide(false, "RUNNING", null, 2 * day))
        assertEquals(TempCleaner.Action.KEEP, TempCleaner.decide(false, "ERROR", "NETWORK", 2 * day))
        assertEquals(TempCleaner.Action.KEEP, TempCleaner.decide(false, "ERROR", "INTERRUPTED", 2 * day))
        assertEquals(TempCleaner.Action.KEEP, TempCleaner.decide(false, null, null, 60_000L))
    }

    @Test fun cleanerRemovesFinishedOrphanedOrExpired() {
        val day = 24L * 3600_000L
        assertEquals(TempCleaner.Action.DELETE, TempCleaner.decide(false, "DONE", null, 1_000L))
        assertEquals(TempCleaner.Action.DELETE, TempCleaner.decide(false, "CANCELED", null, 1_000L))
        assertEquals(TempCleaner.Action.DELETE, TempCleaner.decide(false, "ERROR", "AUTH", 1_000L))
        assertEquals(TempCleaner.Action.DELETE, TempCleaner.decide(false, null, null, 2 * 3600_000L))
        assertEquals(TempCleaner.Action.DELETE, TempCleaner.decide(false, "RUNNING", null, 8 * day))
    }
}
