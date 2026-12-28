package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageAndNetworkPolicyTest {
    private val mb = 1024L * 1024L

    @Test fun requiredSpaceUsesTheReportedSizeOrAFloor() {
        assertEquals(100 * mb * 2 + 64 * mb, StorageGuard.requiredBytes(Kind.VIDEO, false, 100 * mb))
        assertEquals(150 * mb, StorageGuard.requiredBytes(Kind.VIDEO, false, 0L))
        assertEquals(40 * mb, StorageGuard.requiredBytes(Kind.AUDIO, false, 0L))
        assertEquals(300 * mb, StorageGuard.requiredBytes(Kind.AUDIO, true, 50 * mb))
    }

    @Test fun evaluateUsesTheTighterOfCacheAndSharedStorage() {
        val tight = StorageGuard.evaluate(100 * mb, 200 * mb, 50 * mb)
        assertFalse(tight.ok); assertEquals(50 * mb, tight.freeBytes)
        assertTrue(StorageGuard.evaluate(100 * mb, 200 * mb, null).ok)
    }

    @Test fun runningDownloadHaltsBeforeTheDiskIsFull() {
        assertTrue(StorageGuard.mustHalt(10 * mb, 0L, 0.1f))
        assertFalse(StorageGuard.mustHalt(100 * mb, 0L, 0.1f))
        assertTrue(StorageGuard.mustHalt(400 * mb, 1000 * mb, 0.5f))
        assertFalse(StorageGuard.mustHalt(600 * mb, 1000 * mb, 0.5f))
    }

    @Test fun mobileWarningsNeedAKnownSize() {
        assertFalse(DataPolicy.needsMobileWarning(true, 0L, 100 * mb))
        assertTrue(DataPolicy.needsMobileWarning(true, 200 * mb, 100 * mb))
        assertFalse(DataPolicy.needsMobileWarning(true, 50 * mb, 100 * mb))
        assertFalse(DataPolicy.needsMobileWarning(false, 200 * mb, 100 * mb))
        assertTrue(DataPolicy.needsBatchWarning(true, 3))
        assertFalse(DataPolicy.needsBatchWarning(true, 2))
        assertFalse(DataPolicy.needsBatchWarning(false, 10))
    }

    @Test fun wifiOnlyPolicyPerItem() {
        assertTrue(DataPolicy.waitsForWifi(0, true))
        assertFalse(DataPolicy.waitsForWifi(0, false))
        assertFalse(DataPolicy.waitsForWifi(1, true))
        assertTrue(DataPolicy.waitsForWifi(2, false))
    }

    @Test fun concurrencySlots() {
        assertEquals(2, DownloadScheduler.freeSlots(2, 0))
        assertEquals(1, DownloadScheduler.freeSlots(2, 1))
        assertEquals(0, DownloadScheduler.freeSlots(2, 2))
        assertEquals(0, DownloadScheduler.freeSlots(2, 3))
        assertEquals(2, AppSettings.DEFAULT_CONCURRENT)
    }

    @Test fun connectionTypes() {
        fun c(wifi: Boolean, cell: Boolean, eth: Boolean, notMetered: Boolean, internet: Boolean) =
            NetworkMonitor.classify(wifi, cell, eth, notMetered, internet)
        assertEquals(NetworkMonitor.Type.WIFI, c(true, false, false, true, true))
        assertEquals(NetworkMonitor.Type.MOBILE, c(false, true, false, false, true))
        assertEquals(NetworkMonitor.Type.NONE, c(true, false, false, true, false))
        assertEquals(NetworkMonitor.Type.OTHER, c(false, false, true, true, true))
        assertEquals(NetworkMonitor.Type.MOBILE, c(false, false, false, false, true))
        assertEquals(NetworkMonitor.Type.OTHER, c(false, false, false, true, true))
    }

    @Test fun costlyMeansMobileOrMetered() {
        assertTrue(NetworkMonitor.Snapshot(NetworkMonitor.Type.MOBILE, false, 0).costly)
        assertTrue(NetworkMonitor.Snapshot(NetworkMonitor.Type.WIFI, true, 0).costly)
        assertFalse(NetworkMonitor.Snapshot(NetworkMonitor.Type.WIFI, false, 0).costly)
        assertFalse(NetworkMonitor.Snapshot(NetworkMonitor.Type.NONE, true, 0).costly)
    }
}
