package com.facesweep

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

enum class SweepAngle(val label: String, val instruction: String, val targetYaw: Float) {
    LEFT("Left", "Show your left cheek", -30f),
    CENTER("Front", "Face the camera straight on", 0f),
    RIGHT("Right", "Show your right cheek", 30f);

    fun matches(yaw: Float): Boolean = when (this) {
        LEFT -> yaw in -40f..-20f
        CENTER -> yaw in -9f..9f
        RIGHT -> yaw in 20f..40f
    }
}

enum class ScanIssue(val instruction: String) {
    NO_FACE("Center your face in the outline"),
    MULTIPLE_FACES("Keep one face in view"),
    TOO_FAR("Move a little closer"),
    TOO_CLOSE("Move a little farther away"),
    OFF_CENTER("Keep the phone pointed at your face"),
    TILTED("Hold the phone upright"),
    BRIGHT("Too bright. Move into shade"),
    DARK("Too dark. Face a light source"),
    UNEVEN("Uneven light. Face one light source"),
    COLOR_CAST("Uneven or strongly colored light. Face one neutral light source"),
    BLUR("Slow down and hold the phone steady");
}

data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val width get() = right - left
    val height get() = bottom - top

    fun issue(distanceWidth: Float = width): ScanIssue? = when {
        abs(centerX - .5f) > .19f || abs(centerY - .5f) > .19f -> ScanIssue.OFF_CENTER
        distanceWidth < .37f || height < .31f -> ScanIssue.TOO_FAR
        left < .018f || right > .982f || top < .018f || bottom > .982f ->
            if (abs(centerX - .5f) > .08f || abs(centerY - .5f) > .08f) ScanIssue.OFF_CENTER
            else ScanIssue.TOO_CLOSE
        else -> null
    }

    fun mirroredForPreview() = FaceBox(mirrorPreviewX(right), top, mirrorPreviewX(left), bottom)

    fun aimInstruction(): String {
        val horizontalEdge = minOf(left, 1 - right)
        val verticalEdge = minOf(top, 1 - bottom)
        val horizontal = if (minOf(horizontalEdge, verticalEdge) < .018f) {
            horizontalEdge <= verticalEdge
        } else {
            abs(centerX - .5f) >= abs(centerY - .5f)
        }
        return if (horizontal) {
            if (centerX > .5f) "Aim the phone a little to your right" else "Aim the phone a little to your left"
        } else {
            if (centerY > .5f) "Aim the phone a little lower" else "Aim the phone a little higher"
        }
    }

    companion object {
        val GUIDE = FaceBox(.28f, .28f, .72f, .72f)
    }
}

internal fun mirrorPreviewX(sensorX: Float) = 1f - sensorX

data class ScanStatus(
    val angle: SweepAngle? = null,
    val issue: ScanIssue? = null,
    val complete: Boolean = false,
    val face: FaceBox? = null
)

data class FrameQuality(
    val brightFraction: Double,
    val darkFraction: Double,
    val lightingDifference: Double,
    val sharpness: Double,
    val lightRatio: Double = 1.0,
    val colorCast: Boolean = false
) {
    // shortcut: provisional camera thresholds, tune with S25 Ultra sweeps in several kinds of light.
    fun issue(checkSideBalance: Boolean): ScanIssue? = when {
        brightFraction > 0.06 -> ScanIssue.BRIGHT
        darkFraction > 0.15 -> ScanIssue.DARK
        colorCast -> ScanIssue.COLOR_CAST
        checkSideBalance && lightRatio > 1.85 -> ScanIssue.UNEVEN
        sharpness < 0.8 -> ScanIssue.BLUR
        else -> null
    }
}

internal fun captureScore(quality: FrameQuality, pose: FacePose, angle: SweepAngle): Double =
    quality.sharpness / (1 + .022 * abs(pose.yaw - angle.targetYaw) +
        .018 * abs(pose.pitch) + .02 * abs(pose.roll))

class SweepTracker {
    private var aligned = false
    private var nextAngle = 0
    private var stableFrames = 0
    private var firstFrame = 0L
    private var bestScore = Double.NEGATIVE_INFINITY
    val status: ScanStatus
        get() = ScanStatus(SweepAngle.entries.getOrNull(nextAngle).takeIf { aligned },
            complete = nextAngle == SweepAngle.entries.size)

    fun accept(yaw: Float, issue: ScanIssue?, now: Long, frameScore: Double,
        candidate: (SweepAngle) -> Unit, capture: (SweepAngle) -> Unit): ScanStatus {
        if (status.complete) return status
        if (!aligned) {
            stableFrames = if (issue == null && (SweepAngle.LEFT.matches(yaw) || SweepAngle.CENTER.matches(yaw))) {
                stableFrames + 1
            } else 0
            if (stableFrames == 2) {
                aligned = true
                stableFrames = 0
            }
            return status.copy(issue = issue)
        }
        val target = SweepAngle.entries[nextAngle]
        val usable = issue == null && target.matches(yaw)
        if (usable) {
            if (stableFrames == 0) firstFrame = now
            stableFrames++
            if (frameScore > bestScore) {
                candidate(target)
                bestScore = frameScore
            }
        }
        val enough = stableFrames >= 2
        if (!usable || enough && now - firstFrame >= 320) {
            if (enough) {
                capture(target)
                nextAngle++
            }
            stableFrames = 0
            bestScore = Double.NEGATIVE_INFINITY
        }
        return status.copy(issue = issue)
    }
}


data class FacePose(val yaw: Float, val pitch: Float, val roll: Float) {
    companion object {
        fun fromMatrix(matrix: FloatArray): FacePose {
            // MediaPipe packs the 4×4 face rotation and translation in column order.
            fun degrees(radians: Double) = Math.toDegrees(radians).toFloat()
            return FacePose(
                degrees(atan2(matrix[8].toDouble(), matrix[10].toDouble())),
                degrees(atan2(-matrix[9].toDouble(), hypot(matrix[8].toDouble(), matrix[10].toDouble()))),
                degrees(atan2(matrix[1].toDouble(), matrix[5].toDouble()))
            )
        }
    }
}
