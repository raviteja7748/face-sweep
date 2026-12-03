package com.facesweep

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap

data class ScanRecord(val folder: File, val timestamp: Long, val calibration: Boolean = false,
    val frontCamera: Boolean = false) {
    private val document by lazy { runCatching { JSONObject(File(folder, "scan.json").readText()) }.getOrNull() }
    private fun losslessImage(angle: SweepAngle) = File(folder, "${angle.name.lowercase()}.png")
    fun image(angle: SweepAngle): File = losslessImage(angle).takeIf { it.isFile }
        ?: File(folder, "${angle.name.lowercase()}.jpg")
    fun writeImage(angle: SweepAngle, png: ByteArray) = losslessImage(angle).writeSynced(png)
    fun readQuality(angle: SweepAngle): ViewQuality? = runCatching {
        val values = checkNotNull(document).getJSONObject("views").getJSONObject(angle.name)
        ViewQuality(
            values.getDouble("yaw").also { require(it in -180.0..180.0) },
            values.getDouble("highlightClipping").also { require(it in 0.0..1.0) },
            values.getDouble("shadowClipping").also { require(it in 0.0..1.0) },
            values.getDouble("lightingDifference").also { require(it in 0.0..255.0) },
            values.getDouble("sharpness").also { require(it in 0.0..1024.0) }
        )
    }.getOrNull()

    fun skinSample(): SkinSample? = runCatching {
        val doc = checkNotNull(document)
        val views = doc.getJSONObject("views")
        val front = views.getJSONObject("CENTER")
        val version = doc.optInt("version")
        val samples = buildMap {
            for (angle in SweepAngle.entries) {
                val view = views.optJSONObject(angle.name) ?: continue
                val skin = view.optJSONObject("skin") ?: continue
                for (name in skin.keys()) {
                    val region = skin.getJSONObject(name)
                    put(name, SkinReading(
                        region.getDouble("darkContrast").also { require(it in 0.0..1.0) },
                        region.getDouble("texture").also { require(it in 0.0..2.0) },
                        region.getDouble("lightLevel").also { require(it in 0.0..255.0) }, region.optJSONArray("patch")?.let { values ->
                            FaceBox(values.getDouble(0).toFloat(), values.getDouble(1).toFloat(),
                                values.getDouble(2).toFloat(), values.getDouble(3).toFloat())
                        },
                        angle = angle, yaw = view.getDouble("yaw"), faceWidth = view.getDouble("faceWidthFraction"),
                        pitch = view.optDouble("pitch", 0.0), roll = view.optDouble("roll", 0.0),
                        imageWidth = view.optInt("imageWidth"),
                        exposure = view.optJSONObject("captureExposure")?.let { info ->
                            CaptureExposure(info.optLong("nanos").takeIf { it > 0 },
                                info.optInt("iso").takeIf { it > 0 },
                                info.optJSONArray("gains")?.let { gains -> (0 until gains.length()).map {
                                    gains.getDouble(it).toFloat()
                                } }, info.optBoolean("aeLocked"), info.optBoolean("awbLocked"))
                        },
                        spotArea = region.optDouble("spotArea").takeIf { it in 0.0..1.0 },
                        visibleRedArea = region.optDouble("visibleRedArea").takeIf { it in 0.0..1.0 },
                        fineDarkDotRate = region.optDouble("fineDarkDotRate").takeIf { it in 0.0..1.0 }
                    ))
                }
            }
        }
        SkinSample(samples, front.getDouble("yaw"), front.getDouble("faceWidthFraction"), version, timestamp, frontCamera)
            .takeIf { samples.isNotEmpty() }
    }.getOrNull()

    val video: File get() = File(folder, "sweep.mp4")
    val excluded get() = File(folder, ".excluded").isFile

    fun attachVideo(temporary: File): Boolean = temporary.renameTo(video).also { moved ->
        if (!moved) temporary.delete()
    }
}

data class ViewQuality(
    val yaw: Double,
    val clippedHighlights: Double,
    val clippedShadows: Double,
    val lightingDifference: Double,
    val sharpness: Double
)

data class CapturedFrame(
    val png: ByteArray,
    val pose: FacePose,
    val faceWidthFraction: Double,
    val quality: FrameQuality,
    val skin: Map<String, SkinReading>,
    val exposure: CaptureExposure?,
    val imageWidth: Int,
    val imageHeight: Int,
    val analysisOffsetMillis: Long
)

class ScanStore internal constructor(internal val root: File) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "scans"))

    fun temporaryVideo(): File {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Could not create scan storage")
        return File.createTempFile(".clip-", ".mp4", root)
    }

    fun removeExpiredVideos(now: Long = System.currentTimeMillis(), records: List<ScanRecord>? = null) {
        val clips = records ?: root.listFiles().orEmpty().mapNotNull { folder ->
            if (File(folder, "sweep.mp4").isFile) readRecord(folder) else null
        }
        for (entry in clips) if (videoExpired(entry.timestamp, now)) entry.video.delete()
        val expiredTemporary = now - TimeUnit.HOURS.toMillis(1)
        root.listFiles().orEmpty()
            .filter { it.name.startsWith(".clip-") && it.lastModified() < expiredTemporary }
            .forEach { it.delete() }
        val abandoned = now - TimeUnit.DAYS.toMillis(1)
        (root.listFiles().orEmpty().filter { it.name.startsWith(".pending-") || it.name.startsWith(".deleted-") } +
            root.parentFile?.listFiles().orEmpty().filter { it.name.startsWith(".restore-") || it.name.startsWith(".export-") })
            .filter { it.lastModified() < abandoned && it !in activeStorageFolders }
            .forEach { it.deleteRecursively() }
    }

    fun delete(record: ScanRecord): Boolean {
        require(record.folder.parentFile == root && scanId(record.folder.name))
        val discarded = File(root, ".deleted-${UUID.randomUUID()}")
        if (!record.folder.renameTo(discarded)) return false
        discarded.deleteRecursively()
        return true
    }

    fun exclude(record: ScanRecord, excluded: Boolean): Boolean {
        require(record.folder.parentFile == root && scanId(record.folder.name))
        val marker = File(record.folder, ".excluded")
        return if (excluded) marker.isFile || marker.createNewFile() else !marker.exists() || marker.delete()
    }

    fun save(frames: Map<SweepAngle, CapturedFrame>, calibration: Boolean, frontCamera: Boolean): ScanRecord {
        check(frames.keys.containsAll(SweepAngle.entries))
        val id = UUID.randomUUID().toString()
        val temporary = File(root, ".pending-$id")
        val destination = File(root, id)
        val timestamp = System.currentTimeMillis()
        activeStorageFolders.add(temporary)
        try {
            if (!temporary.mkdirs()) throw IOException("Could not create scan storage")
            val capture = ScanRecord(temporary, timestamp)
            val views = JSONObject()
            for ((angle, frame) in frames) {
                capture.writeImage(angle, frame.png)
                views.put(angle.name, JSONObject()
                    .put("yaw", frame.pose.yaw)
                    .put("pitch", frame.pose.pitch)
                    .put("roll", frame.pose.roll)
                    .put("faceWidthFraction", frame.faceWidthFraction)
                    .put("highlightClipping", frame.quality.brightFraction)
                    .put("shadowClipping", frame.quality.darkFraction)
                    .put("lightingDifference", frame.quality.lightingDifference)
                    .put("sharpness", frame.quality.sharpness)
                    .put("imageWidth", frame.imageWidth)
                    .put("imageHeight", frame.imageHeight)
                    .put("analysisOffsetMillis", frame.analysisOffsetMillis)
                    .put("lightRatio", frame.quality.lightRatio)
                    .put("captureExposure", frame.exposure?.let { exposure ->
                        JSONObject().put("nanos", exposure.exposureNanos).put("iso", exposure.iso)
                            .put("gains", exposure.whiteBalance?.let { JSONArray(it) })
                            .put("aeLocked", exposure.exposureLocked).put("awbLocked", exposure.whiteBalanceLocked)
                    })
                    .put("skin", JSONObject().apply {
                        for ((name, reading) in frame.skin) put(name, JSONObject()
                            .put("darkContrast", reading.darkContrast)
                            .put("texture", reading.texture)
                            .put("lightLevel", reading.lightLevel)
                            .put("spotArea", reading.spotArea)
                            .put("visibleRedArea", reading.visibleRedArea)
                            .put("fineDarkDotRate", reading.fineDarkDotRate)
                            .put("patch", reading.patch?.let { patch ->
                                JSONArray(listOf(patch.left, patch.top, patch.right, patch.bottom))
                            }))
                    }))
            }
            File(temporary, "scan.json").writeSynced(JSONObject()
                .put("version", 4)
                .put("calibration", calibration)
                .put("frontCamera", frontCamera)
                .put("timestampEpochMillis", timestamp)
                .put("views", views)
                .toString().encodeToByteArray())
            if (!temporary.renameTo(destination)) throw IOException("Could not save scan")
            return ScanRecord(destination, timestamp, calibration, frontCamera)
        } finally {
            temporary.deleteRecursively()
            activeStorageFolders.remove(temporary)
        }
    }

    fun list(): List<ScanRecord> = root.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") }
        .mapNotNull { folder -> readRecord(folder)?.takeIf { record ->
            SweepAngle.entries.all { record.image(it).length() > 0 }
        } }
        .sortedByDescending { it.timestamp }

    private fun readRecord(folder: File): ScanRecord? = runCatching {
        val document = JSONObject(File(folder, "scan.json").readText())
        ScanRecord(folder, document.getLong("timestampEpochMillis"), document.optBoolean("calibration"),
            document.optBoolean("frontCamera"))
    }.getOrNull()
}

internal val activeStorageFolders: MutableSet<File> = ConcurrentHashMap.newKeySet()

private fun scanId(value: String) = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

private fun File.writeSynced(bytes: ByteArray) = outputStream().use { stream ->
    require(bytes.isNotEmpty())
    stream.write(bytes)
    stream.fd.sync()
}

fun videoExpired(timestamp: Long, now: Long) = timestamp <= now - TimeUnit.DAYS.toMillis(7)


private val calibrationWindow = TimeUnit.MINUTES.toMillis(20)

fun calibrationRecords(records: List<ScanRecord>, now: Long = System.currentTimeMillis(),
    frontCamera: Boolean = false): List<ScanRecord> {
    val repeats = records.filter { it.calibration && !it.excluded && it.timestamp <= now &&
        it.frontCamera == frontCamera }.sortedByDescending { it.timestamp }
    val active = repeats.takeWhile { now - it.timestamp <= calibrationWindow }.take(3)
    if (active.isNotEmpty()) return active
    return repeats.zipWithNext().zip(repeats.drop(2)).firstOrNull { (pair, last) ->
        pair.first.timestamp - last.timestamp <= calibrationWindow
    }?.let { (pair, last) -> listOf(pair.first, pair.second, last) }.orEmpty()
}
