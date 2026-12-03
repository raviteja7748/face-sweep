package com.facesweep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepTrackerTest {
    @Test fun outlineAllowsLargeFacesWhenForeheadAndChinFit() {
        assertNull(FaceBox.GUIDE.issue())
        assertNull(FaceBox(.07f, .075f, .93f, .925f).issue())
        assertEquals(ScanIssue.TOO_CLOSE, FaceBox(.005f, .05f, .995f, .95f).issue())
        assertEquals(ScanIssue.OFF_CENTER, FaceBox(-.05f, .12f, .67f, .87f).issue())
        assertEquals(ScanIssue.TOO_FAR, FaceBox(.34f, .32f, .66f, .68f).issue())
    }

    @Test fun clippedEdgeTakesPriorityOverTheCenterAndPoseBreaksSharpnessTies() {
        assertEquals("Aim the phone a little to your left", FaceBox(-.05f, .33f, .72f, .99f).aimInstruction())
        assertEquals("Aim the phone a little lower", FaceBox(.10f, .28f, .90f, 1.02f).aimInstruction())
        val quality = FrameQuality(.0, .0, 5.0, 1.5)
        assertTrue(captureScore(quality, FacePose(-30f, 0f, 0f), SweepAngle.LEFT) >
            captureScore(quality.copy(sharpness = 1.6), FacePose(-23f, 3f, 2f), SweepAngle.LEFT))
    }

    @Test fun selfiePreviewMirrorsTheOutlineAndAimingCueWithoutChangingCapturedSide() {
        val sensorBox = FaceBox(.22f, .23f, 1.01f, .77f)
        val preview = sensorBox.mirroredForPreview()
        assertEquals(-.01f, preview.left, .001f)
        assertEquals(.78f, preview.right, .001f)
        assertEquals(sensorBox.width, preview.width, .001f)
        assertEquals(sensorBox.top, preview.top, .001f)
        assertEquals(.7f, mirrorPreviewX(.3f), .001f)
        assertEquals("Aim the phone a little to your left", preview.aimInstruction())
        assertTrue(SweepAngle.LEFT.matches(-30f))
    }

    @Test fun onlyComparableCalibratedChangesAreReported() {
        fun sample(contrast: Double, texture: Double = .04, light: Double = 128.0, yaw: Double = 2.0) =
            SkinSample(mapOf("Left cheek" to SkinReading(contrast, texture, light)), yaw, .64)
        val repeats = listOf(sample(.10), sample(.10), sample(.11), sample(.11), sample(.12))
        assertNull(formatTrend(sample(.15), sample(.10), repeats.take(4)).single().contrast)
        assertEquals(AppearanceTrend.STEADY, formatTrend(sample(.103), sample(.10), repeats).single().contrast)
        assertEquals(AppearanceTrend.LOWER, formatTrend(sample(.09), sample(.16), repeats).single().contrast)
        assertEquals(AppearanceTrend.HIGHER,
            formatTrend(sample(.15, .06), sample(.10), repeats).single().texture)
        assertEquals(AppearanceTrend.UNMATCHED,
            formatTrend(sample(.16, light = 175.0), sample(.10), repeats).single().contrast)
        assertEquals(AppearanceTrend.UNMATCHED,
            formatTrend(sample(.16, yaw = -8.0), sample(.10), repeats).single().contrast)
        assertEquals(AppearanceTrend.UNMATCHED,
            formatTrend(sample(.16).copy(frontCamera = true), sample(.10), repeats).single().contrast)
        val weekly = formatTrend(sample(.45), sample(.10), repeats,
            listOf(sample(.45), sample(.095), sample(.101)), List(3) { sample(.10) }, true)
        assertEquals(AppearanceTrend.STEADY, weekly.single().contrast)
        assertEquals(AppearanceTrend.UNMATCHED,
            formatTrend(sample(.45), sample(.10), repeats, weekly = true).single().contrast)

    }


    @Test fun sweepVideoExpiresAtSevenDays() {
        val timestamp = 1_786_400_000_000L
        val expiry = timestamp + java.util.concurrent.TimeUnit.DAYS.toMillis(7)
        assertFalse(videoExpired(timestamp, expiry - 1))
        assertTrue(videoExpired(timestamp, expiry))
    }

    @Test fun faceMatrixYawDrivesTheLeftAndRightCues() {
        fun pose(degrees: Double): FacePose {
            val radians = Math.toRadians(degrees)
            val cosine = kotlin.math.cos(radians).toFloat()
            val sine = kotlin.math.sin(radians).toFloat()
            return FacePose.fromMatrix(floatArrayOf(
                cosine, 0f, -sine, 0f,
                0f, 1f, 0f, 0f,
                sine, 0f, cosine, 0f,
                0f, 0f, -20f, 1f
            ))
        }
        assertTrue(SweepAngle.LEFT.matches(pose(-28.0).yaw))
        assertTrue(SweepAngle.CENTER.matches(pose(0.0).yaw))
        assertTrue(SweepAngle.RIGHT.matches(pose(28.0).yaw))
        assertEquals(0f, pose(28.0).pitch, 0.01f)
    }

    @Test fun startsAtTheLeftAndCapturesTheSharpestOfEachAngle() {
        val tracker = SweepTracker()
        val captures = mutableListOf<Pair<SweepAngle, Double>>()
        var best = 0.0
        var time = 0L
        fun frame(yaw: Float, sharpness: Double = 3.0, issue: ScanIssue? = null): ScanStatus {
            time += 110
            return tracker.accept(yaw, issue, time, sharpness, { best = sharpness }) {
                captures.add(it to best)
            }
        }

        assertNull(frame(-26f).angle)
        assertNull(frame(-26f, issue = ScanIssue.BRIGHT).angle)
        frame(-26f)
        assertEquals(SweepAngle.LEFT, frame(-26f).angle)
        repeat(2) { frame(26f) }
        assertTrue(captures.isEmpty())
        frame(-26f, 4.0)
        frame(-26f, 8.0)
        frame(-26f, 6.0)
        assertEquals(SweepAngle.CENTER, frame(0f).angle)
        repeat(3) { frame(0f) }
        assertEquals(SweepAngle.RIGHT, frame(0f).angle)
        repeat(3) { frame(26f) }
        assertTrue(frame(26f).complete)
        assertEquals(listOf(SweepAngle.LEFT to 8.0, SweepAngle.CENTER to 3.0, SweepAngle.RIGHT to 3.0), captures)
    }

    @Test fun calibrationRetainsACompletedGroupAfterTheWindowAndResetsStalePartialGroups() {
        fun scans(vararg minutes: Long) = minutes.map {
            ScanRecord(java.io.File("time-$it"), it * 60_000, calibration = true)
        }
        val records = scans(100, 60, 57, 54)
        assertEquals(1, calibrationRecords(records, 105 * 60_000L).size)
        assertEquals(3, calibrationRecords(records, 122 * 60_000L).size)
        assertTrue(calibrationRecords(scans(100), 122 * 60_000L).isEmpty())
    }

    @Test fun keepsCappedClipsAndRejectsFailedOrEmptyClips() {
        val duration = androidx.camera.video.VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
        val size = androidx.camera.video.VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
        val failure = androidx.camera.video.VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED
        assertTrue(usableSweepVideo(duration, 100))
        assertTrue(usableSweepVideo(size, 100))
        assertFalse(usableSweepVideo(size, 0))
        assertFalse(usableSweepVideo(failure, 100))
    }

    @Test fun qualityDistinguishesLostDetailAndMixedLightWithoutRatingSkinBrightness() {
        val clear = FrameQuality(.01, .02, 20.0, 3.0)
        assertNull(clear.issue(true))
        assertEquals(ScanIssue.BRIGHT, clear.copy(brightFraction = .10).issue(true))
        assertEquals(ScanIssue.DARK, clear.copy(darkFraction = .20).issue(true))
        assertEquals(ScanIssue.UNEVEN, clear.copy(lightingDifference = 52.0, lightRatio = 2.0).issue(true))
        assertNull(clear.copy(lightingDifference = 52.0, lightRatio = 2.0).issue(false))
        assertEquals(ScanIssue.BLUR, clear.copy(sharpness = .1).issue(true))
        assertEquals(ScanIssue.COLOR_CAST, clear.copy(colorCast = true).issue(false))
        assertTrue(strongColorCast(93.0, 182.0))
        assertFalse(strongColorCast(105.0, 148.0))
    }
}
