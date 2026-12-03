package com.facesweep

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs

internal fun measureAppearance(bitmap: Bitmap, points: List<NormalizedLandmark>,
    angle: SweepAngle, sharpness: Double): Map<String, SkinReading> {
    val width = bitmap.width
    val height = bitmap.height
    val facePixels = abs(points[454].x() - points[234].x()) * width
    val radius = (facePixels * .075f).toInt()
    if (radius < 18) return emptyMap()
    val patches = when (angle) {
        SweepAngle.LEFT -> mapOf("Left cheek" to 280)
        SweepAngle.CENTER -> mapOf("Forehead" to 151, "Nose" to 327)
        SweepAngle.RIGHT -> mapOf("Right cheek" to 50)
    }
    return buildMap {
        for ((region, index) in patches) {
            val x = (points[index].x() * width).toInt()
            val y = (points[index].y() * height).toInt()
            val side = 2 * radius + 1
            if (x - radius < 0 || x + radius >= width || y - radius < 0 || y + radius >= height) continue
            val pixels = IntArray(side * side)
            bitmap.getPixels(pixels, 0, side, x - radius, y - radius, side, side)
            val light = DoubleArray(pixels.size)
            val red = DoubleArray(pixels.size)
            for ((i, pixel) in pixels.withIndex()) {
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                light[i] = (r * .2126 + g * .7152 + b * .0722)
                red[i] = (r - g).toDouble() / maxOf(30, r + g)
            }
            val local = (radius / 5).coerceAtLeast(3)
            val detail = (facePixels * .005f).toInt().coerceAtLeast(2)
            val inner = radius - maxOf(local, 2 * detail)
            var count = 0
            var glare = 0
            var spots = 0
            var redness = 0
            var fineDots = 0
            var lightSum = 0.0
            var contrast = 0.0
            var texture = 0.0
            for (dy in -inner..inner) for (dx in -inner..inner) {
                if (dx * dx + dy * dy > inner * inner) continue
                val p = (dy + radius) * side + dx + radius
                val surrounding = ring(light, p, side, local)
                val redDifference = red[p] - ring(red, p, side, local)
                val darkDifference = (surrounding - light[p]) / surrounding.coerceAtLeast(30.0)
                if (light[p] > 235) glare++
                lightSum += light[p]
                count++
                if (redDifference >= .055) redness++
                if (darkDifference >= .08 && redDifference < .045) {
                    spots++
                    contrast += darkDifference
                }
                val fine = (ring(light, p, side, detail) - light[p]) / surrounding.coerceAtLeast(30.0)
                val broad = (ring(light, p, side, detail * 2) - light[p]) / surrounding.coerceAtLeast(30.0)
                texture += abs(fine)
                if (fine > .055 && broad > .04 && redDifference < .045 &&
                    light[p] < minOf(light[p - 1], light[p + 1], light[p - side], light[p + side])) fineDots++
            }
            val mean = lightSum / count
            if (mean < 32 || glare > count * .07) continue
            put(region, SkinReading(contrast / maxOf(1, spots), texture / count, mean,
                FaceBox((x - radius).toFloat() / width, (y - radius).toFloat() / height,
                    (x + radius).toFloat() / width, (y + radius).toFloat() / height),
                spotArea = spots.toDouble() / count, visibleRedArea = redness.toDouble() / count,
                fineDarkDotRate = fineDots.toDouble() / count))
        }
    }
}

private fun ring(values: DoubleArray, center: Int, width: Int, step: Int): Double {
    val stride = width * step
    val diagonal = (step * .7).toInt()
    val offset = width * diagonal
    return (values[center - stride] + values[center + stride] +
        values[center - step] + values[center + step] +
        values[center - offset - diagonal] + values[center - offset + diagonal] +
        values[center + offset - diagonal] + values[center + offset + diagonal]) / 8
}
