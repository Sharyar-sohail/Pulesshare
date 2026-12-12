package com.sharyar.pulseshare.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.sharyar.pulseshare.crypto.CryptoManager
import com.sharyar.pulseshare.data.local.ReceivedFileDao
import com.sharyar.pulseshare.data.local.ReceivedFileEntity
import com.sharyar.pulseshare.domain.model.FileCategory
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.UUID

data class FileValidationResult(
    val safeName: String,
    val detectedMime: String,
    val extension: String,
    val category: FileCategory,
    val isExecutableOrApk: Boolean,
    val signatureWarning: String?
)

/**
 * Handles received file validation (magic-byte signatures, MIME check, path-traversal prevention),
 * MediaStore gallery saving, SAF/Downloads export, and FileProvider opening.
 */
class ReceivedFileManager(
    private val context: Context,
    private val receivedFileDao: ReceivedFileDao
) {
    fun receivedDir(): File = File(context.filesDir, "received").apply { mkdirs() }

    /**
     * Dedicated per-friend storage directory under Download/PulseShare/<FriendName>/
     * Automatically created when a friend is added or files are received.
     */
    fun getFriendStorageDir(friendDisplayName: String): File {
        val safeName = friendDisplayName.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { "Direct_P2P" }
        val publicDir = runCatching {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = File(File(downloads, "PulseShare"), safeName)
            if (dir.mkdirs() || dir.exists()) dir else null
        }.getOrNull()
        if (publicDir != null && publicDir.exists() && publicDir.canWrite()) {
            return publicDir
        }
        val appExt = context.getExternalFilesDir(null)
        val fallback = if (appExt != null) File(File(appExt, "PulseShare"), safeName) else File(File(context.filesDir, "PulseShare"), safeName)
        fallback.mkdirs()
        return fallback
    }

    fun sanitizeFileName(raw: String): String {
        val base = File(raw).name.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim()
        return base.ifBlank { "file_${System.currentTimeMillis()}" }
    }

    fun validateFile(file: File, declaredMime: String?): FileValidationResult {
        val safeName = sanitizeFileName(file.name)
        val ext = safeName.substringAfterLast('.', "").lowercase()
        val header = ByteArray(16)
        val readCount = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)

        val magicMime = detectMagicMime(header, readCount, ext)
        val extMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        val finalMime = magicMime ?: declaredMime?.takeIf { it.isNotBlank() } ?: extMime ?: "application/octet-stream"
        val category = categorize(finalMime, ext)
        val isApk = ext == "apk" || finalMime == "application/vnd.android.package-archive"

        val warning = when {
            isApk -> "Android APK package: verify sender identity before installing."
            magicMime != null && extMime != null && magicMime.substringBefore('/') != extMime.substringBefore('/') ->
                "File content signature ($magicMime) differs from extension (.$ext)."
            else -> null
        }

        return FileValidationResult(
            safeName = safeName,
            detectedMime = finalMime,
            extension = ext,
            category = category,
            isExecutableOrApk = isApk,
            signatureWarning = warning
        )
    }

    suspend fun registerReceivedFile(
        file: File,
        declaredMime: String?,
        senderPeerId: String,
        senderName: String,
        sha256: String? = null
    ): ReceivedFileEntity {
        val validation = validateFile(file, declaredMime)
        val digest = sha256 ?: CryptoManager.sha256Hex(file)

        // Automatically organize into dedicated per-friend folder
        val targetDir = getFriendStorageDir(senderName)
        val targetFile = File(targetDir, validation.safeName)
        val finalFile = if (file.absolutePath != targetFile.absolutePath && file.exists()) {
            runCatching {
                file.copyTo(targetFile, overwrite = true)
                if (targetFile.exists() && targetFile.length() > 0) targetFile else file
            }.getOrDefault(file)
        } else {
            file
        }

        val entity = ReceivedFileEntity(
            fileId = UUID.randomUUID().toString(),
            fileName = validation.safeName,
            filePath = finalFile.absolutePath,
            mimeType = validation.detectedMime,
            extension = validation.extension,
            sizeBytes = finalFile.length(),
            senderPeerId = senderPeerId,
            senderName = senderName,
            category = validation.category.name,
            sha256 = digest,
            receivedAtMs = System.currentTimeMillis()
        )
        receivedFileDao.upsert(entity)
        return entity
    }

    fun saveToGallery(item: ReceivedFileEntity): Result<Uri> = runCatching {
        val src = File(item.filePath)
        require(src.exists()) { "Source file missing" }
        val isVideo = item.category == FileCategory.VIDEOS.name
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (isVideo) "${Environment.DIRECTORY_MOVIES}/PulseShare" else "${Environment.DIRECTORY_PICTURES}/PulseShare"
                )
            }
        }
        val uri = context.contentResolver.insert(collection, values)
            ?: error("Unable to create MediaStore entry")
        context.contentResolver.openOutputStream(uri)?.use { out ->
            src.inputStream().use { inp -> inp.copyTo(out) }
        } ?: error("Unable to write to gallery")
        uri
    }

    fun saveToDownloads(item: ReceivedFileEntity): Result<Uri> = runCatching {
        val src = File(item.filePath)
        require(src.exists()) { "Source file missing" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, item.fileName)
                put(MediaStore.Downloads.MIME_TYPE, item.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PulseShare")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Cannot insert into Downloads")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            uri
        } else {
            @Suppress("DEPRECATION")
            val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dest = File(File(dlDir, "PulseShare").apply { mkdirs() }, item.fileName)
            src.copyTo(dest, overwrite = true)
            Uri.fromFile(dest)
        }
    }

    fun writeToSafUri(item: ReceivedFileEntity, targetUri: Uri): Result<Unit> = runCatching {
        val src = File(item.filePath)
        require(src.exists()) { "Source file missing" }
        context.contentResolver.openOutputStream(targetUri)?.use { out: OutputStream ->
            src.inputStream().use { inp -> inp.copyTo(out) }
        } ?: error("Cannot open selected destination")
    }

    fun buildOpenFileIntent(item: ReceivedFileEntity): Result<Intent> = runCatching {
        val file = File(item.filePath)
        require(file.exists()) { "File not found on disk" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildShareFileIntent(item: ReceivedFileEntity): Result<Intent> = runCatching {
        val file = File(item.filePath)
        require(file.exists()) { "File not found on disk" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(share, "Share ${item.fileName}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun renameFile(item: ReceivedFileEntity, newName: String): Result<ReceivedFileEntity> = runCatching {
        val clean = sanitizeFileName(newName)
        val src = File(item.filePath)
        require(src.exists()) { "Source file missing" }
        val dest = File(src.parentFile, clean)
        require(!dest.exists()) { "A file named $clean already exists" }
        require(src.renameTo(dest)) { "Rename failed" }
        val updated = item.copy(
            fileName = clean,
            filePath = dest.absolutePath,
            extension = clean.substringAfterLast('.', "").lowercase()
        )
        receivedFileDao.upsert(updated)
        updated
    }

    suspend fun deleteFile(item: ReceivedFileEntity) {
        runCatching { File(item.filePath).delete() }
        receivedFileDao.deleteById(item.fileId)
    }

    suspend fun deleteAllFiles() {
        runCatching {
            receivedDir().listFiles()?.forEach { it.delete() }
        }
        receivedFileDao.deleteAll()
    }

    suspend fun pruneMissingFiles() {
        val all = receivedFileDao.getAll()
        all.forEach { fileEntity ->
            if (fileEntity.filePath.isBlank() || !File(fileEntity.filePath).exists()) {
                receivedFileDao.deleteById(fileEntity.fileId)
            }
        }
    }

    private fun detectMagicMime(bytes: ByteArray, len: Int, ext: String): String? {
        if (len < 4) return null
        // PNG
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
            return "image/png"
        }
        // JPEG
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        // GIF
        if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
            return "image/gif"
        }
        // PDF
        if (bytes[0] == 0x25.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x44.toByte() && bytes[3] == 0x46.toByte()) {
            return "application/pdf"
        }
        // ZIP / APK
        if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() && (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())) {
            return if (ext == "apk") "application/vnd.android.package-archive" else "application/zip"
        }
        // MP4 / ftyp
        if (len >= 8 && bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() && bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()) {
            return "video/mp4"
        }
        // MP3 (ID3)
        if (bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) {
            return "audio/mpeg"
        }
        return null
    }

    private fun categorize(mime: String, ext: String): FileCategory = when {
        ext == "apk" || mime == "application/vnd.android.package-archive" -> FileCategory.APPLICATIONS
        mime.startsWith("image/") -> FileCategory.IMAGES
        mime.startsWith("video/") -> FileCategory.VIDEOS
        mime.startsWith("audio/") -> FileCategory.AUDIO
        ext in setOf("zip", "rar", "7z", "tar", "gz") || mime.contains("zip") -> FileCategory.ARCHIVES
        ext in setOf("pdf", "doc", "docx", "txt", "csv", "xls", "xlsx", "ppt", "pptx", "md") ||
            mime.startsWith("text/") || mime == "application/pdf" -> FileCategory.DOCUMENTS
        else -> FileCategory.OTHER
    }
}
