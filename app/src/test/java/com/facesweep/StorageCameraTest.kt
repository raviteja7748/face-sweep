package com.facesweep

import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageCameraTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun expiryKeepsFramesAndCleansOnlyAbandonedStaging() {
        val root = temporary.newFolder("scans")
        val store = ScanStore(root)
        val old = ScanRecord(File(root, UUID.randomUUID().toString()).apply { mkdir() }, 1)
        val now = TimeUnit.DAYS.toMillis(9)
        val fresh = ScanRecord(File(root, UUID.randomUUID().toString()).apply { mkdir() }, now)
        val orphan = File(root, ".pending-abandoned").apply { mkdir(); setLastModified(1) }
        val restore = File(root.parentFile, ".restore-abandoned").apply { mkdir(); setLastModified(1) }
        val active = File(root.parentFile, ".export-active").apply { mkdir(); setLastModified(1) }
        val frame = File(old.folder, "center.png").apply { writeText("fixture") }
        old.video.writeText("old")
        fresh.video.writeText("fresh")
        activeStorageFolders.add(active)
        try {
            store.removeExpiredVideos(now, listOf(old, fresh))
            assertFalse(old.video.exists())
            assertTrue(frame.exists())
            assertTrue(fresh.video.exists())
            assertFalse(orphan.exists())
            assertFalse(restore.exists())
            assertTrue(active.exists())
            assertTrue(store.exclude(old, true))
            assertTrue(old.excluded)
            assertTrue(store.exclude(old, false))
            assertFalse(old.excluded)
            assertTrue(store.delete(old))
            assertFalse(old.folder.exists())
        } finally {
            activeStorageFolders.remove(active)
        }
    }

    @Test fun weeklyWindowsUseOneScanPerDayAndSkipExcludedAndCalibration() {
        val root = temporary.newFolder()
        val start = LocalDate.of(2026, 12, 3).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun scan(days: Long, offset: Long = 0, calibration: Boolean = false) = ScanRecord(
            File(root, UUID.randomUUID().toString()).apply { mkdir() },
            start - TimeUnit.DAYS.toMillis(days) + offset, calibration)
        val today = scan(0)
        val recent = scan(1, 10)
        val excluded = scan(9)
        File(excluded.folder, ".excluded").createNewFile()
        val previous = scan(7)
        val older = scan(10)
        val report = reportWindow(today, listOf(today, scan(1), recent, scan(6, calibration = true),
            previous, excluded, older, scan(14)), true, ZoneOffset.UTC)
        assertEquals(listOf(today, recent), report.current)
        assertEquals(listOf(previous, older), report.earlier)
    }

    @Test fun selfieReportsAndCalibrationOnlyUseFrontCameraScans() {
        val root = temporary.newFolder()
        val front = ScanRecord(File(root, "front"), 12_000, frontCamera = true)
        val oldFront = ScanRecord(File(root, "front-earlier"), 8_000, frontCamera = true)
        val rear = ScanRecord(File(root, "rear"), 10_000)
        val rearCalibration = ScanRecord(File(root, "rear-calibration"), 9_000, calibration = true)
        val frontCalibration = ScanRecord(File(root, "front-calibration"), 7_000, calibration = true, frontCamera = true)
        val history = listOf(front, oldFront, rear, rearCalibration, frontCalibration)
        assertEquals(listOf(oldFront), reportWindow(front, history, false).earlier)
        assertEquals(listOf(frontCalibration), calibrationRecords(history, 12_000, frontCamera = true))
    }

    @Test fun rotationMapsTheViewportCropAndExposureTrimIsBounded() {
        for ((angle, origin) in mapOf(0 to (2 to 5), 90 to (2 to 8), 180 to (7 to 8), 270 to (7 to 5))) {
            val crop = UprightCoordinates(2, 5, 8, 9, angle)
            assertEquals(origin, crop.rawX(0, 0) to crop.rawY(0, 0))
            assertEquals(24, (0 until crop.width).flatMap { x -> (0 until crop.height).map { y ->
                crop.rawX(x, y) to crop.rawY(x, y)
            } }.toSet().size)
        }
        val trim = ExposureTrim(-2..2)
        assertEquals(-1, trim.next(ScanIssue.BRIGHT, 0))
        assertNull(trim.next(ScanIssue.BRIGHT, 500))
        assertEquals(-2, trim.next(ScanIssue.BRIGHT, 600))
        assertNull(trim.next(ScanIssue.BRIGHT, 1_200))
        assertEquals(-1, trim.next(ScanIssue.DARK, 1_200))
        assertNull(trim.next(ScanIssue.DARK, 2_000))
    }
}
