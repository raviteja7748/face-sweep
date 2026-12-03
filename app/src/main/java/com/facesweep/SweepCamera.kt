package com.facesweep

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraControl
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.content.Context
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.abs

private val cameraExecutor = Executors.newSingleThreadExecutor()
private val scanSaveExecutor = Executors.newSingleThreadExecutor()

fun sweepPreview(): Preview = Preview.Builder()
    .setResolutionSelector(ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .build())
    .build()

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
fun sweepAnalysis(analyzer: SweepCamera): ImageAnalysis {
    val builder = ImageAnalysis.Builder()
        .setResolutionSelector(ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(1920, 1440),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .setResolutionFilter { sizes, _ -> sizes.filter { it.width.toLong() * it.height <= 3_150_000 } }
            .build())
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
    Camera2Interop.Extender(builder).setSessionCaptureCallback(analyzer.exposures)
    return builder.build().also { it.setAnalyzer(cameraExecutor, analyzer) }
}

class SweepCamera(
    private val context: Context,
    private val store: ScanStore,
    private val calibration: Boolean,
    private val onStatus: (ScanStatus) -> Unit,
    private val onSaved: (ScanRecord) -> Unit,
    private val onError: (String) -> Unit,
    private val onLive: (LiveFace?) -> Unit,
    private val onCaptured: () -> Unit
) : ImageAnalysis.Analyzer {
    private var detector: FaceLandmarker? = null
    private var detectorPixels = IntArray(0)
    private val tracker = SweepTracker()
    internal val exposures = ExposureResults()
    private val frames = mutableMapOf<SweepAngle, RawCapture>()
    private var candidate: RawCapture? = null
    private var capturePixels = IntArray(0)
    private var sessionStart = 0L
    private var controlsUntil = 0L
    private var pendingControls: ListenableFuture<Void>? = null
    @Volatile internal var lockControls: (() -> ListenableFuture<Void>)? = null
    private var failed = false
    @Volatile private var closed = false
    @Volatile var paused = false
    @Volatile var trimExposure: ((ScanIssue) -> Unit)? = null

    private var lastStatus: ScanStatus? = null
    private var previousTimestamp = 0L

    fun close() {
        closed = true
        cameraExecutor.execute {
            detector?.close()
            detector = null
            detectorPixels = IntArray(0)
            capturePixels = IntArray(0)
            candidate?.bitmap?.recycle()
            candidate = null
            frames.values.forEach { it.bitmap.recycle() }
            frames.clear()
        }
    }

    override fun analyze(image: ImageProxy) {
        try {
            val timestamp = image.imageInfo.timestamp
            if (closed || paused || failed || tracker.status.complete ||
                timestamp - previousTimestamp < 100_000_000L) return
            previousTimestamp = timestamp
            val now = SystemClock.elapsedRealtime()
            if (sessionStart == 0L) sessionStart = now
            if (now - sessionStart > 75_000) {
                fail("Sweep timed out. Restart and hold briefly at each angle.")
                return
            }
            if (pendingControls?.isDone == false && now < controlsUntil) return
            pendingControls = null
            val landmarker = detector ?: FaceLandmarker.createFromOptions(context,
                FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumFaces(2)
                    .setOutputFacialTransformationMatrixes(true)
                    .build()
            ).also { detector = it }
            val frame = UprightLuma(image)
            val requiredPixels = frame.detectorWidth * frame.detectorHeight
            if (detectorPixels.size != requiredPixels) detectorPixels = IntArray(requiredPixels)
            val input = BitmapImageBuilder(frame.detectorBitmap(detectorPixels)).build()
            val result = try {
                landmarker.detectForVideo(input, timestamp / 1_000_000L)
            } finally {
                input.close()
            }
            val landmarks = result.faceLandmarks().singleOrNull()
            val bounds = landmarks?.let { points ->
                Rect(
                    (points.minOf { it.x() } * frame.width).toInt(),
                    (points.minOf { it.y() } * frame.height).toInt(),
                    (points.maxOf { it.x() } * frame.width).toInt(),
                    (points.maxOf { it.y() } * frame.height).toInt()
                )
            }
            val matrix = result.facialTransformationMatrixes().orElse(emptyList()).singleOrNull()
            handle(frame, result.faceLandmarks().size, bounds, matrix?.let(FacePose::fromMatrix),
                landmarks, timestamp, now)
        } catch (error: Exception) {
            if (!closed) {
                Log.e("FaceSweep", "Could not analyze frame", error)
                fail("Face tracking stopped. Restart the scan.")
            }
        } catch (error: OutOfMemoryError) {
            if (!closed) fail("There was not enough memory for this scan. Restart and try again.")
        } finally {
            image.close()
        }
    }

    private fun handle(frame: UprightLuma, faceCount: Int, bounds: Rect?, pose: FacePose?,
        landmarks: List<NormalizedLandmark>?, timestamp: Long, now: Long) {
        if (closed) return
        val fitted = bounds?.let {
            FaceBox(it.left.toFloat() / frame.width, it.top.toFloat() / frame.height,
                it.right.toFloat() / frame.width, it.bottom.toFloat() / frame.height)
        }
        val yaw = pose?.yaw ?: 0f
        val distanceWidth = fitted?.let {
            (it.width / cos(abs(yaw).coerceAtMost(40f) * PI / 180).toFloat().coerceAtLeast(.80f)).coerceAtMost(1f)
        }
        val placementIssue = when {
            faceCount > 1 -> ScanIssue.MULTIPLE_FACES
            fitted == null || pose == null -> ScanIssue.NO_FACE
            abs(pose.roll) > 15f || abs(pose.pitch) > 18f -> ScanIssue.TILTED
            else -> fitted.issue(checkNotNull(distanceWidth))
        }
        onLive(if (faceCount == 1 && landmarks != null && pose != null && fitted != null) {
            val points = FloatArray(landmarks.size * 3)
            landmarks.forEachIndexed { i, point ->
                points[i * 3] = mirrorPreviewX(point.x())
                points[i * 3 + 1] = point.y()
                points[i * 3 + 2] = point.z()
            }
            LiveFace(points, pose.yaw, checkNotNull(distanceWidth))
        } else null)
        val front = abs(yaw) < 15f
        val quality = if (placementIssue == null && bounds != null) frame.measure(bounds, front) else null
        val issue = placementIssue ?: quality?.issue(checkSideBalance = front)
        if (tracker.status.angle == null && (issue == ScanIssue.BRIGHT || issue == ScanIssue.DARK)) {
            trimExposure?.invoke(issue)
        }
        val before = tracker.status
        val target = before.angle
        val score = if (quality != null && pose != null && target != null) captureScore(quality, pose, target) else 0.0
        val status = tracker.accept(yaw, issue, now, score, candidate = {
            val count = frame.width * frame.height
            if (capturePixels.size != count) capturePixels = IntArray(count)
            val previous = candidate?.bitmap
            val bitmap = if (previous != null && previous.width == frame.width && previous.height == frame.height) {
                previous
            } else {
                previous?.recycle()
                createBitmap(frame.width, frame.height)
            }
            candidate = RawCapture(bitmap, checkNotNull(pose), checkNotNull(fitted).width.toDouble(),
                checkNotNull(quality), checkNotNull(landmarks), exposures.at(timestamp), now - sessionStart)
            frame.copyTo(capturePixels, bitmap)
        }, capture = { angle ->
            frames[angle] = checkNotNull(candidate)
            candidate = null
        }).copy(face = fitted?.mirroredForPreview())
        if (before.angle == null && status.angle != null) {
            pendingControls = lockControls?.let { runCatching(it).getOrNull() }
            controlsUntil = now + 1_200
        }
        if (status != lastStatus) {
            lastStatus = status
            if (!status.complete) onStatus(status)
        }
        if (status.complete && !closed) {
            onCaptured()
            val accepted = frames.toMap()
            frames.clear()
            capturePixels = IntArray(0)
            detector?.close()
            detector = null
            scanSaveExecutor.execute { save(accepted) }
        }
    }

    private fun save(accepted: Map<SweepAngle, RawCapture>) {
        var refinement: FaceLandmarker? = null
        try {
            if (closed) return
            refinement = runCatching {
                FaceLandmarker.createFromOptions(context, FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                    .setRunningMode(RunningMode.IMAGE).build())
            }.getOrNull()
            val captures = accepted.mapValues { (angle, frame) ->
                val points = refinement?.let { refine(it, frame.bitmap) } ?: frame.landmarks
                val skin = measureAppearance(frame.bitmap, points, angle, frame.quality.sharpness)
                val output = ByteArrayOutputStream()
                check(frame.bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                val captured = CapturedFrame(output.toByteArray(), frame.pose, frame.width, frame.quality, skin,
                    frame.exposure, frame.bitmap.width, frame.bitmap.height, frame.analysisOffsetMillis)
                frame.bitmap.recycle()
                captured
            }
            if (!closed) onSaved(store.save(captures, calibration, frontCamera = true))
        } catch (error: Exception) {
            Log.e("FaceSweep", "Could not save scan", error)
            if (!closed) fail("The scan could not be saved. Check your storage and try again.")
        } catch (_: OutOfMemoryError) {
            if (!closed) fail("There was not enough memory to save this scan.")
        } finally {
            refinement?.close()
            accepted.values.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }

    private fun refine(detector: FaceLandmarker, bitmap: Bitmap): List<NormalizedLandmark>? = runCatching {
        val scale = minOf(1f, 640f / maxOf(bitmap.width, bitmap.height))
        val copy = bitmap.scale((bitmap.width * scale).toInt(), (bitmap.height * scale).toInt())
        val input = BitmapImageBuilder(if (copy === bitmap) bitmap.copy(Bitmap.Config.ARGB_8888, false) else copy).build()
        try {
            detector.detect(input).faceLandmarks().singleOrNull()
        } finally {
            input.close()
        }
    }.getOrNull()

    private fun fail(message: String) {
        failed = true
        onError(message)
    }
}

private data class RawCapture(
    val bitmap: Bitmap,
    val pose: FacePose,
    val width: Double,
    val quality: FrameQuality,
    val landmarks: List<NormalizedLandmark>,
    val exposure: CaptureExposure?,
    val analysisOffsetMillis: Long
)

fun exposureAdjustment(control: CameraControl, range: IntRange): (ScanIssue) -> Unit {
    val trim = ExposureTrim(range)
    return { issue ->
        trim.next(issue, SystemClock.elapsedRealtime())?.let(control::setExposureCompensationIndex)
    }
}

internal class ExposureTrim(private val range: IntRange) {
    private var index = 0
    private var steps = 0
    private var lastAdjustment = -600L

    fun next(issue: ScanIssue, now: Long): Int? {
        if (steps >= 3 || now - lastAdjustment < 600) return null
        val step = when (issue) {
            ScanIssue.BRIGHT -> -1
            ScanIssue.DARK -> 1
            else -> return null
        }
        val target = (index + step).coerceIn(range)
        if (index == target) return null
        index = target
        steps++
        lastAdjustment = now
        return target
    }
}

private class UprightLuma(image: ImageProxy) {
    private val luma = YuvPlane(image.planes[0])
    private val blue = YuvPlane(image.planes[1])
    private val red = YuvPlane(image.planes[2])
    private val coordinates = with(image.cropRect) {
        UprightCoordinates(left, top, right, bottom, image.imageInfo.rotationDegrees)
    }
    val width get() = coordinates.width
    val height get() = coordinates.height

    private fun rawX(x: Int, y: Int) = coordinates.rawX(x, y)
    private fun rawY(x: Int, y: Int) = coordinates.rawY(x, y)

    private fun sample(x: Int, y: Int) = luma[rawX(x, y), rawY(x, y)]

    private val detectorScale = ((maxOf(width, height) + 319) / 320).coerceAtLeast(1)
    val detectorWidth = width / detectorScale
    val detectorHeight = height / detectorScale

    fun detectorBitmap(pixels: IntArray): Bitmap {
        copyColor(pixels, detectorWidth, detectorHeight, detectorScale)
        return Bitmap.createBitmap(pixels, detectorWidth, detectorHeight, Bitmap.Config.ARGB_8888)
    }

    fun copyTo(pixels: IntArray, bitmap: Bitmap) {
        copyColor(pixels, width, height, 1)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private fun copyColor(pixels: IntArray, columns: Int, rows: Int, scale: Int) {
        for (y in 0 until rows) for (x in 0 until columns) {
            val sx = rawX(x * scale, y * scale)
            val sy = rawY(x * scale, y * scale)
            val value = 298 * (luma[sx, sy] - 16).coerceAtLeast(0)
            val u = blue[sx / 2, sy / 2] - 128
            val v = red[sx / 2, sy / 2] - 128
            pixels[y * columns + x] = Color.rgb(
                ((value + 409 * v + 128) shr 8).coerceIn(0, 255),
                ((value - 100 * u - 208 * v + 128) shr 8).coerceIn(0, 255),
                ((value + 516 * u + 128) shr 8).coerceIn(0, 255)
            )
        }
    }

    fun measure(bounds: Rect, front: Boolean): FrameQuality {
        val left = (bounds.left + bounds.width() * 0.20).toInt().coerceIn(1, width - 3)
        val right = (bounds.right - bounds.width() * 0.20).toInt().coerceIn(left + 1, width - 1)
        val top = (bounds.top + bounds.height() * 0.17).toInt().coerceIn(1, height - 3)
        val bottom = (bounds.bottom - bounds.height() * 0.23).toInt().coerceIn(top + 1, height - 1)
        val center = (left + right) / 2
        var light = 0
        var dark = 0
        var samples = 0
        var leftCount = 0
        var leftSum = 0
        var rightSum = 0
        var edge = 0L
        var leftBlue = 0
        var rightBlue = 0
        var leftRed = 0
        var rightRed = 0
        for (y in top until bottom step 5) {
            if (y in (top + (bottom - top) / 4)..(top + (bottom - top) * 2 / 5)) continue
            for (x in left until right step 5) {
                val value = sample(x, y)
                if (value >= 234) light++
                if (value <= 18) dark++
                val chromaX = rawX(x, y) / 2
                val chromaY = rawY(x, y) / 2
                val cb = blue[chromaX, chromaY]
                val cr = red[chromaX, chromaY]
                if (x < center) {
                    leftBlue += cb
                    leftRed += cr
                    leftSum += value
                    leftCount++
                } else {
                    rightSum += value
                    rightBlue += cb
                    rightRed += cr
                }
                edge += abs(2 * value - sample(x - 1, y) - sample(x + 1, y)) +
                    abs(2 * value - sample(x, y - 1) - sample(x, y + 1))
                samples++
            }
        }
        val leftAverage = leftSum.toDouble() / leftCount.coerceAtLeast(1)
        val rightAverage = rightSum.toDouble() / (samples - leftCount).coerceAtLeast(1)
        if (samples == 0) return FrameQuality(0.0, 1.0, 0.0, 0.0)
        val leftN = leftCount.coerceAtLeast(1).toDouble()
        val rightN = (samples - leftCount).coerceAtLeast(1).toDouble()
        val blueMean = (leftBlue + rightBlue).toDouble() / samples
        val redMean = (leftRed + rightRed).toDouble() / samples
        val colorCast = strongColorCast(blueMean, redMean) ||
            (front && leftCount > samples / 4 && samples - leftCount > samples / 4 &&
                abs(leftBlue / leftN - rightBlue / rightN) + abs(leftRed / leftN - rightRed / rightN) > 42)
        val average = (leftAverage + rightAverage) / 2
        return FrameQuality(light.toDouble() / samples, dark.toDouble() / samples,
            abs(leftAverage - rightAverage), edge.toDouble() / (2 * samples) * (110.0 / average.coerceIn(60.0, 180.0)),
            (maxOf(leftAverage, rightAverage) - 16).coerceAtLeast(16.0) /
                (minOf(leftAverage, rightAverage) - 16).coerceAtLeast(16.0), colorCast)
    }
}

internal class UprightCoordinates(private val left: Int, private val top: Int,
    private val right: Int, private val bottom: Int, private val rotation: Int) {
    val width = if (rotation % 180 == 0) right - left else bottom - top
    val height = if (rotation % 180 == 0) bottom - top else right - left

    fun rawX(x: Int, y: Int) = when (rotation) {
        90 -> left + y
        180 -> right - 1 - x
        270 -> right - 1 - y
        else -> left + x
    }

    fun rawY(x: Int, y: Int) = when (rotation) {
        90 -> bottom - 1 - x
        180 -> bottom - 1 - y
        270 -> top + x
        else -> top + y
    }
}

private class YuvPlane(plane: ImageProxy.PlaneProxy) {
    private val buffer = plane.buffer.duplicate()
    private val base = buffer.position()
    private val rowStride = plane.rowStride
    private val pixelStride = plane.pixelStride

    operator fun get(x: Int, y: Int) =
        buffer.get(base + y * rowStride + x * pixelStride).toInt() and 0xff
}


// shortcut: flag extreme casts only until the thresholds are measured on the handset.
internal fun strongColorCast(cb: Double, cr: Double): Boolean =
    cb > 159 || cb < 76 || cr > 173 || cr < 111 || cr - cb > 78
