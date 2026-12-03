package com.facesweep

import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

data class SkinReading(val darkContrast: Double, val texture: Double, val lightLevel: Double,
    val patch: FaceBox? = null, val angle: SweepAngle = SweepAngle.CENTER, val yaw: Double? = null,
    val faceWidth: Double? = null, val pitch: Double = 0.0, val roll: Double = 0.0,
    val imageWidth: Int = 0, val exposure: CaptureExposure? = null, val spotArea: Double? = null,
    val visibleRedArea: Double? = null, val fineDarkDotRate: Double? = null)

data class SkinSample(val regions: Map<String, SkinReading>, val yaw: Double, val faceWidth: Double,
    val version: Int = 4, val timestamp: Long = 0L, val frontCamera: Boolean = false)

enum class AppearanceTrend(val label: String) {
    LOWER("Improving"), HIGHER("Worse"), STEADY("Steady"), MIXED("Mixed"),
    UNMATCHED("Retake in similar light and position")
}

data class RegionTrend(val region: String, val contrast: AppearanceTrend?, val texture: AppearanceTrend?,
    val earlierPatch: FaceBox? = null, val currentPatch: FaceBox? = null,
    val angle: SweepAngle = SweepAngle.CENTER)

internal data class ReportWindow(val current: List<ScanRecord>, val earlier: List<ScanRecord>)

internal fun reportWindow(record: ScanRecord, records: List<ScanRecord>, weekly: Boolean,
    zone: ZoneId = ZoneId.systemDefault()): ReportWindow {
    fun day(timestamp: Long) = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val end = day(record.timestamp)
    val available = records.filter { it.timestamp <= record.timestamp && !it.calibration && !it.excluded && it.frontCamera == record.frontCamera }
    val earlier = available.filter { it.timestamp < record.timestamp }
    if (!weekly) {
        return ReportWindow(listOf(record), listOfNotNull(earlier.maxByOrNull { it.timestamp }))
    }
    fun daily(from: Long, to: Long) = available.filter { day(it.timestamp) in end.minusDays(from)..end.minusDays(to) }
        .groupBy { day(it.timestamp) }.values.mapNotNull { scans -> scans.maxByOrNull { it.timestamp } }
        .sortedByDescending { it.timestamp }
    return ReportWindow(daily(6, 0), daily(13, 7))
}

fun formatTrend(current: SkinSample, previous: SkinSample, repeats: List<SkinSample>,
    currentWindow: List<SkinSample> = listOf(current), earlierWindow: List<SkinSample> = listOf(previous),
    weekly: Boolean = false): List<RegionTrend> {
    return current.regions.map { (name, value) ->
        val earlier = previous.regions[name]?.takeIf { it.angle == value.angle }
        fun matched(scans: List<SkinSample>) = scans.mapNotNull { sample ->
            sample.regions[name]?.takeIf { comparable(current, sample, value, it) }
        }
        val recent = matched(currentWindow)
        val prior = matched(earlierWindow)
        val minimum = if (weekly) 2 else 1
        if (recent.size < minimum || prior.size < minimum) {
            RegionTrend(name, AppearanceTrend.UNMATCHED, AppearanceTrend.UNMATCHED, earlier?.patch, value.patch, value.angle)
        } else {
            val groups = calibrationGroups(repeats).map(::matched).filter { it.size >= 2 }
            val legacy = current.version < 4
            RegionTrend(name,
                direction(recent, prior, groups, if (legacy) .035 else .006) { reading ->
                    reading.darkContrast * (reading.spotArea ?: 1.0)
                },
                direction(recent, prior, groups, if (legacy) .012 else .008) { it.texture },
                earlier?.patch, value.patch, value.angle)
        }
    }
}

internal fun overallAppearance(regions: List<RegionTrend>): AppearanceTrend? {
    val usable = regions.filter { it.contrast != null && it.contrast != AppearanceTrend.UNMATCHED &&
        it.texture != null && it.texture != AppearanceTrend.UNMATCHED }
    if (usable.size < 2) return null
    val directions = usable.flatMap { listOf(it.contrast, it.texture) }.toSet()
    return when {
        AppearanceTrend.LOWER in directions && AppearanceTrend.HIGHER in directions -> AppearanceTrend.MIXED
        AppearanceTrend.LOWER in directions -> AppearanceTrend.LOWER
        AppearanceTrend.HIGHER in directions -> AppearanceTrend.HIGHER
        else -> AppearanceTrend.STEADY
    }
}

private fun comparable(a: SkinSample, b: SkinSample, first: SkinReading, second: SkinReading): Boolean {
    val widthA = first.faceWidth ?: a.faceWidth
    val widthB = second.faceWidth ?: b.faceWidth
    val yawA = first.yaw ?: a.yaw
    val yawB = second.yaw ?: b.yaw
    if (a.version != b.version || a.frontCamera != b.frontCamera || first.angle != second.angle ||
        !yawA.isFinite() || !yawB.isFinite() || !widthA.isFinite() || !widthB.isFinite() ||
        abs(yawA - yawB) > 6 ||
        abs(first.pitch - second.pitch) > 6 || abs(first.roll - second.roll) > 6 ||
        widthA <= 0 || widthB <= 0 || maxOf(widthA, widthB) / minOf(widthA, widthB) > 1.15 ||
        abs(first.lightLevel - second.lightLevel) > 19) return false
    if (first.imageWidth > 0 && second.imageWidth > 0 &&
        maxOf(first.imageWidth * widthA, second.imageWidth * widthB) /
        minOf(first.imageWidth * widthA, second.imageWidth * widthB) > 1.2) return false
    val previous = second.exposure
    val current = first.exposure
    if (current != null && previous != null) {
        val currentLight = current.exposureNanos?.let { nanos -> current.iso?.let { it * nanos.toDouble() } }
        val earlierLight = previous.exposureNanos?.let { nanos -> previous.iso?.let { it * nanos.toDouble() } }
        if (currentLight != null && earlierLight != null &&
            maxOf(currentLight, earlierLight) / minOf(currentLight, earlierLight) > 3) return false
        val nextGains = current.whiteBalance
        val prevGains = previous.whiteBalance
        if (nextGains?.size == 4 && prevGains?.size == 4 && nextGains.zip(prevGains).any { (u, v) ->
                minOf(u, v) > 0 && maxOf(u, v) / minOf(u, v) > 1.25
            }) return false
    }
    return true
}

private fun calibrationGroups(repeats: List<SkinSample>): List<List<SkinSample>> {
    val sets = mutableListOf<MutableList<SkinSample>>()
    for (scan in repeats.sortedByDescending { it.timestamp }) {
        val last = sets.lastOrNull()
        if (last != null && last.first().timestamp - scan.timestamp <= TimeUnit.MINUTES.toMillis(20)) last.add(scan)
        else sets.add(mutableListOf(scan))
    }
    return sets
}

private fun direction(current: List<SkinReading>, earlier: List<SkinReading>, groups: List<List<SkinReading>>,
    floor: Double, metric: (SkinReading) -> Double): AppearanceTrend? {
    if (groups.sumOf { it.size } < 5) return null
    var squaredError = 0.0
    var degrees = 0
    for (group in groups) {
        val values = group.map(metric)
        val center = values.average()
        squaredError += values.sumOf { (it - center) * (it - center) }
        degrees += values.size - 1
    }
    // shortcut: conservative repeatability threshold until real scans establish camera-specific limits.
    val noise = maxOf(floor, 4.5 * sqrt(squaredError / degrees *
        (1.57 / current.size + 1.57 / earlier.size)))
    val difference = median(current.map(metric)) - median(earlier.map(metric))
    return when {
        difference > noise -> AppearanceTrend.HIGHER
        difference < -noise -> AppearanceTrend.LOWER
        else -> AppearanceTrend.STEADY
    }
}

private fun median(values: List<Double>): Double {
    val sorted = values.sorted()
    return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
}
