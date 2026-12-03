package com.facesweep

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private const val MARKER = "face-sweep.txt"
private const val BACKUP_MARKER = "Face Sweep backup v1"
private const val SALT = "face-sweep-v2.salt"
private const val PAYLOAD = "backup.zip"
private const val SALT_BYTES = 24
private const val MAX_ARCHIVE_BYTES = 2L * 1024 * 1024 * 1024
private const val MAX_ENTRY_BYTES = 16L * 1024 * 1024
private val scanEntry = Regex(
    "([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/(scan\\.json|(?:left|center|right)\\.(?:png|jpg)|\\.excluded)"
)

class LocalBackup(private val context: Context, private val store: ScanStore,
    private val routine: RoutineStore) {

    fun export(uri: Uri, password: CharArray) {
        val resolver = context.contentResolver
        try {
            staged("export") { staging ->
                val archive = File(staging, "encrypted.zip")
                writeArchive(archive, staging, password)
                val output = resolver.openOutputStream(uri, "wt") ?: error("Could not open backup destination")
                output.use { target -> archive.inputStream().use { it.copyToLimit(target, MAX_ARCHIVE_BYTES) } }
            }
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false).let { deleted ->
                if (!deleted) runCatching { resolver.openOutputStream(uri, "wt")?.close() }
            }
            throw error
        }
    }

    private fun writeArchive(destination: File, staging: File, password: CharArray) {
        require(password.size in 12..128)
        val inner = File(staging, "inner.zip")
        ZipOutputStream(inner.outputStream().buffered()).use { archive ->
            archive.add(MARKER, BACKUP_MARKER.encodeToByteArray())
            archive.add("routine.json", routine.encode(routine.list()))
            for (entry in store.list()) {
                if (!scanEntry.matches("${entry.folder.name}/scan.json")) continue
                val files = SweepAngle.entries.map(entry::image) + File(entry.folder, "scan.json") +
                    listOfNotNull(File(entry.folder, ".excluded").takeIf { it.isFile })
                for (file in files) {
                    require(file.length() <= MAX_ENTRY_BYTES)
                    archive.add("${entry.folder.name}/${file.name}", file)
                    require(inner.length() <= MAX_ARCHIVE_BYTES)
                }
            }
        }
        ZipFile(inner).use { archive -> checkHeaders(archive.fileHeaders, encrypted = false) }

        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val key = backupKey(password, salt)
        try {
            ZipOutputStream(destination.outputStream().buffered(), key).use { archive ->
                archive.add(SALT, salt)
                archive.add(PAYLOAD, inner, encrypted = true)
            }
            require(destination.length() <= MAX_ARCHIVE_BYTES)
            inner.delete()
            ZipFile(destination, key).use { outer ->
                outer.getInputStream(outer.requirePayload()).use { source ->
                    inner.outputStream().use { source.copyToLimit(it, MAX_ARCHIVE_BYTES) }
                }
            }
            ZipFile(inner).use { verified ->
                verified.getInputStream(checkNotNull(verified.getFileHeader(MARKER))).use(::verifyMarker)
            }
        } finally {
            key.fill('\u0000')
        }
    }

    fun restore(uri: Uri, password: CharArray): Int = staged("restore") { staging ->
        val resolver = context.contentResolver
        val archiveFile = File(staging, "restore.zip")
        resolver.openInputStream(uri)?.use { source ->
            archiveFile.outputStream().use { source.copyToLimit(it, MAX_ARCHIVE_BYTES) }
        } ?: throw IOException("Could not read backup")
        val scans = File(staging, "scans").apply { check(mkdir()) }
        val products = ZipFile(archiveFile, password).use { archive ->
            val saltHeader = archive.getFileHeader(SALT)
            if (saltHeader == null) readArchive(archive, scans, encrypted = true)
            else {
                require(!saltHeader.isEncrypted && !saltHeader.isDirectory &&
                    saltHeader.uncompressedSize == SALT_BYTES.toLong())
                val salt = archive.getInputStream(saltHeader).use { input ->
                    input.readLimited(SALT_BYTES).also { require(it.size == SALT_BYTES) }
                }
                val key = backupKey(password, salt)
                val inner = File(staging, "inner.zip")
                try {
                    ZipFile(archiveFile, key).use { outer ->
                        outer.getInputStream(outer.requirePayload()).use { source ->
                            inner.outputStream().use { source.copyToLimit(it, MAX_ARCHIVE_BYTES) }
                        }
                    }
                } finally {
                    key.fill('\u0000')
                }
                archiveFile.delete()
                ZipFile(inner).use { readArchive(it, scans, encrypted = false) }
            }
        }
        val incoming = scans.listFiles().orEmpty()
        require(incoming.all(::validScan))
        val added = mutableListOf<File>()
        try {
            store.root.mkdirs()
            for (source in incoming) {
                val target = File(store.root, source.name)
                if (target.exists()) continue
                if (!source.renameTo(target)) throw IOException("Could not restore scan")
                added += target
            }
            routine.merge(products)
            added.size
        } catch (error: Exception) {
            added.forEach { it.deleteRecursively() }
            throw error
        }
    }

    private fun readArchive(archive: ZipFile, scans: File, encrypted: Boolean): List<ProductEvent> {
        val headers = archive.fileHeaders
        checkHeaders(headers, encrypted)
        val marker = checkNotNull(archive.getFileHeader(MARKER))
        require(marker.uncompressedSize == BACKUP_MARKER.length.toLong())
        archive.getInputStream(marker).use(::verifyMarker)
        val productHeader = checkNotNull(archive.getFileHeader("routine.json"))
        require(productHeader.uncompressedSize <= MAX_ROUTINE_BYTES)
        val products = archive.getInputStream(productHeader).use { source ->
            val data = source.readLimited(MAX_ROUTINE_BYTES)
            require(data.size.toLong() == productHeader.uncompressedSize)
            routine.parse(data)
        }
        for (header in headers) {
            if (header.fileName == MARKER || header.fileName == "routine.json") continue
            val path = scanEntry.matchEntire(header.fileName) ?: error("Unexpected backup file")
            val directory = File(scans, path.groupValues[1]).apply { mkdirs() }
            val target = File(directory, path.groupValues[2])
            archive.getInputStream(header).use { source ->
                target.outputStream().use { source.copyToLimit(it, header.uncompressedSize) }
            }
            require(target.length() == header.uncompressedSize)
        }
        return products
    }

    private fun validScan(folder: File): Boolean {
        val record = ScanRecord(folder, 0)
        val doc = File(folder, "scan.json")
        return folder.listFiles().orEmpty().size == (if (record.excluded) 5 else 4) &&
            doc.length() in 1..65_536 && JSONObject(doc.readText()).getLong("timestampEpochMillis") > 0 &&
            SweepAngle.entries.all { angle ->
                val image = record.image(angle)
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(image.path, size)
                size.outWidth in 1..4096 && size.outHeight in 1..4096 &&
                    size.outMimeType in setOf("image/png", "image/jpeg")
            }
    }

    private fun <T> staged(kind: String, block: (File) -> T): T {
        val staging = File(context.noBackupFilesDir, ".$kind-${UUID.randomUUID()}")
        activeStorageFolders.add(staging)
        try {
            check(staging.mkdirs())
            return block(staging)
        } finally {
            staging.deleteRecursively()
            activeStorageFolders.remove(staging)
        }
    }
}

private fun ZipFile.requirePayload(): FileHeader = checkNotNull(getFileHeader(PAYLOAD)).also { payload ->
    require(fileHeaders.size == 2 && !payload.isDirectory && payload.stronglyEncrypted() &&
        payload.uncompressedSize in 1..MAX_ARCHIVE_BYTES)
}

private fun FileHeader.stronglyEncrypted() = isEncrypted && encryptionMethod == EncryptionMethod.AES &&
    aesExtraDataRecord?.aesKeyStrength == AesKeyStrength.KEY_STRENGTH_256

private fun checkHeaders(headers: List<FileHeader>, encrypted: Boolean) {
    require(headers.size in 2..50_002 && headers.map { it.fileName }.toSet().size == headers.size)
    require(headers.all {
        !it.isDirectory && (if (encrypted) it.stronglyEncrypted() else !it.isEncrypted) &&
            it.uncompressedSize in 0..MAX_ENTRY_BYTES
    })
    require(headers.sumOf { it.uncompressedSize } <= MAX_ARCHIVE_BYTES)
}

private fun ZipOutputStream.add(name: String, data: ByteArray) {
    putNextEntry(backupEntry(name, data.size.toLong(), false))
    write(data)
    closeEntry()
}

private fun ZipOutputStream.add(name: String, file: File, encrypted: Boolean = false) {
    putNextEntry(backupEntry(name, file.length(), encrypted))
    file.inputStream().use { it.copyToLimit(this, file.length()) }
    closeEntry()
}

private fun backupEntry(name: String, size: Long, encrypted: Boolean) = ZipParameters().apply {
    fileNameInZip = name
    entrySize = size
    compressionMethod = CompressionMethod.STORE
    isEncryptFiles = encrypted
    if (encrypted) {
        encryptionMethod = EncryptionMethod.AES
        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
    }
}

private fun verifyMarker(source: InputStream) {
    require(source.readLimited(BACKUP_MARKER.length).decodeToString() == BACKUP_MARKER)
}

internal fun backupKey(password: CharArray, salt: ByteArray): CharArray {
    require(password.size in 12..128 && salt.size == SALT_BYTES)
    val spec = PBEKeySpec(password, salt, 600_000, 256)
    try {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val encoded = try { Base64.getEncoder().encode(key) } finally { key.fill(0) }
        return CharArray(encoded.size) { encoded[it].toInt().toChar() }.also { encoded.fill(0) }
    } finally {
        spec.clearPassword()
    }
}

private fun InputStream.readLimited(limit: Int): ByteArray = ByteArrayOutputStream().use { output ->
    copyToLimit(output, limit.toLong())
    output.toByteArray()
}

internal fun InputStream.copyToLimit(output: OutputStream, limit: Long) {
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        total += read
        if (total > limit) throw IOException("Backup file exceeds its limit")
        output.write(buffer, 0, read)
    }
}
