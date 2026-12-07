package com.example.data.local

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

object ImageStorageHelper {

    private const val ROOT_IMAGES_DIR = "nook_images"
    private const val COVERS_SUBDIR = "covers"
    private const val NOTES_SUBDIR = "notes"
    private const val LEGACY_COVERS_DIR = "custom_covers"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getRootImagesDir(context: Context): File {
        val dir = File(context.filesDir, ROOT_IMAGES_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCoversDir(context: Context): File {
        val dir = File(getRootImagesDir(context), COVERS_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getNotesDir(context: Context): File {
        val dir = File(getRootImagesDir(context), NOTES_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun targetDir(context: Context, isCover: Boolean): File {
        return if (isCover) getCoversDir(context) else getNotesDir(context)
    }

    private fun generateFileName(isCover: Boolean, extension: String): String {
        val prefix = if (isCover) "cover" else "note"
        val cleanExt = extension.lowercase().trimStart('.').ifBlank { "jpg" }
        val unique = UUID.randomUUID().toString().take(8)
        return "${prefix}_${System.currentTimeMillis()}_${unique}.$cleanExt"
    }

    private fun inferExtensionFromMimeType(mimeType: String?): String {
        if (mimeType.isNullOrBlank()) return "jpg"
        return when {
            mimeType.contains("png", ignoreCase = true) -> "png"
            mimeType.contains("webp", ignoreCase = true) -> "webp"
            mimeType.contains("gif", ignoreCase = true) -> "gif"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "jpg"
        }
    }

    fun inferMimeTypeFromFileName(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/jpeg"
        }
    }

    fun isInsideNookImagesDir(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        val file = File(path)
        if (!file.exists()) return false
        val rootPath = getRootImagesDir(context).canonicalPath
        return try {
            file.canonicalPath.startsWith(rootPath)
        } catch (_: Exception) {
            false
        }
    }

    fun saveUriToFolder(context: Context, uri: Uri, isCover: Boolean): String? {
        return try {
            val mimeType = context.contentResolver.getType(uri)
            val ext = inferExtensionFromMimeType(mimeType)
            val destFile = File(targetDir(context, isCover), generateFileName(isCover, ext))
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (destFile.exists() && destFile.length() > 0) {
                destFile.absolutePath
            } else {
                destFile.delete()
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun saveBytesToFolder(
        context: Context,
        bytes: ByteArray,
        extension: String = "jpg",
        isCover: Boolean,
        preferredFileName: String? = null
    ): String? {
        if (bytes.isEmpty()) return null
        return try {
            val dir = targetDir(context, isCover)
            val safeName = preferredFileName
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.takeIf { it.isNotBlank() }
                ?: generateFileName(isCover, extension)
            val destFile = if (File(dir, safeName).exists()) {
                File(dir, generateFileName(isCover, extension))
            } else {
                File(dir, safeName)
            }
            destFile.outputStream().use { it.write(bytes) }
            if (destFile.exists() && destFile.length() > 0) destFile.absolutePath else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun saveFileToFolder(context: Context, sourceFile: File, isCover: Boolean): String? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        if (isInsideNookImagesDir(context, sourceFile.absolutePath)) {
            return sourceFile.absolutePath
        }
        return try {
            val ext = sourceFile.extension.ifBlank { "jpg" }
            val destFile = File(targetDir(context, isCover), generateFileName(isCover, ext))
            sourceFile.inputStream().use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (destFile.exists() && destFile.length() > 0) destFile.absolutePath else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun looksLikeBase64Image(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.startsWith("data:image/", ignoreCase = true) && trimmed.contains("base64,", ignoreCase = true)) {
            return true
        }
        // Heuristic for raw base64 encoded JPEG/PNG/GIF/WEBP payloads stored in JSON
        if (trimmed.length > 100 && !trimmed.startsWith("http", ignoreCase = true) &&
            !trimmed.startsWith("/") && !trimmed.startsWith("content://") && !trimmed.startsWith("file://")
        ) {
            return trimmed.startsWith("/9j/") || // JPEG
                trimmed.startsWith("iVBORw0KGgo") || // PNG
                trimmed.startsWith("R0lGOD") || // GIF
                trimmed.startsWith("UklGR") // WEBP
        }
        return false
    }

    fun saveBase64ToFolder(context: Context, base64OrDataUri: String, isCover: Boolean): String? {
        return try {
            val trimmed = base64OrDataUri.trim()
            var extension = "jpg"
            val payload = if (trimmed.startsWith("data:image/", ignoreCase = true)) {
                val header = trimmed.substringBefore(",", "")
                val mime = header.substringAfter("data:", "").substringBefore(";", "")
                extension = inferExtensionFromMimeType(mime)
                trimmed.substringAfter(",", "")
            } else {
                when {
                    trimmed.startsWith("iVBORw0KGgo") -> extension = "png"
                    trimmed.startsWith("R0lGOD") -> extension = "gif"
                    trimmed.startsWith("UklGR") -> extension = "webp"
                }
                trimmed
            }

            if (payload.isBlank()) return null
            val bytes = Base64.decode(payload.replace("\\s".toRegex(), ""), Base64.DEFAULT)
            if (bytes.isEmpty()) return null
            // Verify decodable bitmap so invalid text is not saved as an image
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            saveBytesToFolder(context, bytes, extension = extension, isCover = isCover)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun downloadUrlToFolder(context: Context, urlString: String, isCover: Boolean): String? =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(urlString)
                    .header("User-Agent", "NookReadingLog/1.0")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val body = response.body ?: return@withContext null
                    val bytes = body.bytes()
                    if (bytes.isEmpty()) return@withContext null

                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    if (opts.outWidth <= 0 || opts.outHeight <= 0) return@withContext null

                    val contentType = response.header("Content-Type") ?: opts.outMimeType
                    val ext = inferExtensionFromMimeType(contentType)
                    saveBytesToFolder(context, bytes, extension = ext, isCover = isCover)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

    /**
     * Converts any legacy or remote image reference (URL, data URI/base64, content:// URI,
     * file:// URI, or legacy custom_covers file path) into a local image file inside
     * filesDir/nook_images/(covers|notes).
     */
    suspend fun resolveOrMigrateImage(
        context: Context,
        rawReference: String,
        isCover: Boolean
    ): String {
        val trimmed = rawReference.trim()
        if (trimmed.isBlank()) return ""

        // Already saved in nook_images
        if (isInsideNookImagesDir(context, trimmed)) {
            return trimmed
        }

        // Legacy local file path or file:// URI
        val localPath = if (trimmed.startsWith("file://")) {
            Uri.parse(trimmed).path ?: trimmed
        } else {
            trimmed
        }
        if (localPath.startsWith("/")) {
            val file = File(localPath)
            if (file.exists() && file.isFile) {
                saveFileToFolder(context, file, isCover)?.let { return it }
            }
        }

        // Legacy custom_covers relative path
        val legacyFile = File(context.filesDir, "$LEGACY_COVERS_DIR/${File(localPath).name}")
        if (legacyFile.exists() && legacyFile.isFile) {
            saveFileToFolder(context, legacyFile, isCover)?.let { return it }
        }

        // Base64 or data:image/... URI
        if (looksLikeBase64Image(trimmed)) {
            saveBase64ToFolder(context, trimmed, isCover)?.let { return it }
        }

        // content:// URI
        if (trimmed.startsWith("content://", ignoreCase = true)) {
            saveUriToFolder(context, Uri.parse(trimmed), isCover)?.let { return it }
        }

        // Remote HTTP/HTTPS URL
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            downloadUrlToFolder(context, trimmed, isCover)?.let { return it }
        }

        return trimmed
    }

    fun deleteImageIfOwned(context: Context, path: String) {
        if (path.isBlank()) return
        try {
            val file = File(path)
            if (!file.exists()) return
            val rootPath = getRootImagesDir(context).canonicalPath
            val legacyPath = File(context.filesDir, LEGACY_COVERS_DIR).canonicalPath
            val canonical = file.canonicalPath
            if (canonical.startsWith(rootPath) || canonical.startsWith(legacyPath)) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }
}
