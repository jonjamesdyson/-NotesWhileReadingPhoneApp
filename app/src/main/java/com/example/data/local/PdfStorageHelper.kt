package com.example.data.local

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object PdfStorageHelper {

    private const val PDFS_DIR = "nook_pdfs"
    private const val NAME_SEPARATOR = "__"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getPdfsDir(context: Context): File {
        val dir = File(context.filesDir, PDFS_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sanitizeFileName(rawName: String?): String {
        val base = rawName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
            .ifBlank { "document.pdf" }
        val withoutExt = if (base.lowercase(Locale.US).endsWith(".pdf")) {
            base.dropLast(4)
        } else {
            base
        }
        val cleaned = withoutExt
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "document" }
        return "$cleaned.pdf"
    }

    private fun generateStoredFileName(originalName: String?): String {
        val cleanName = sanitizeFileName(originalName)
        val unique = UUID.randomUUID().toString().take(8)
        return "pdf_${System.currentTimeMillis()}_${unique}${NAME_SEPARATOR}$cleanName"
    }

    fun getDisplayName(path: String): String {
        val fileName = File(path).name
        return if (fileName.contains(NAME_SEPARATOR)) {
            fileName.substringAfterLast(NAME_SEPARATOR).ifBlank { fileName }
        } else {
            fileName
        }
    }

    fun getFormattedFileSize(path: String): String {
        val file = File(path)
        if (!file.exists() || !file.isFile) return ""
        val bytes = file.length()
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun isInsideNookPdfsDir(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        val file = File(path)
        if (!file.exists()) return false
        val rootPath = getPdfsDir(context).canonicalPath
        return try {
            file.canonicalPath.startsWith(rootPath)
        } catch (_: Exception) {
            false
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        } ?: uri.lastPathSegment
    }

    fun saveUriToFolder(context: Context, uri: Uri, preferredName: String? = null): String? {
        return try {
            val originalName = preferredName ?: queryDisplayName(context, uri)
            val destFile = File(getPdfsDir(context), generateStoredFileName(originalName))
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
        preferredFileName: String? = null
    ): String? {
        if (bytes.isEmpty()) return null
        return try {
            val destFile = File(getPdfsDir(context), generateStoredFileName(preferredFileName))
            destFile.outputStream().use { it.write(bytes) }
            if (destFile.exists() && destFile.length() > 0) destFile.absolutePath else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun saveFileToFolder(context: Context, sourceFile: File): String? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        if (isInsideNookPdfsDir(context, sourceFile.absolutePath)) {
            return sourceFile.absolutePath
        }
        return try {
            val destFile = File(getPdfsDir(context), generateStoredFileName(sourceFile.name))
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

    fun looksLikeBase64Pdf(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.startsWith("data:application/pdf", ignoreCase = true) && trimmed.contains("base64,", ignoreCase = true)) {
            return true
        }
        // "%PDF" base64 prefix is "JVBERi0"
        return trimmed.length > 32 && trimmed.startsWith("JVBERi0")
    }

    fun saveBase64ToFolder(context: Context, base64OrDataUri: String): String? {
        return try {
            val trimmed = base64OrDataUri.trim()
            val payload = if (trimmed.contains("base64,", ignoreCase = true)) {
                trimmed.substringAfter("base64,", "")
            } else {
                trimmed
            }
            if (payload.isBlank()) return null
            val bytes = Base64.decode(payload.replace("\\s".toRegex(), ""), Base64.DEFAULT)
            if (bytes.isEmpty()) return null
            saveBytesToFolder(context, bytes)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun downloadUrlToFolder(context: Context, urlString: String): String? =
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
                    val fileName = urlString.substringAfterLast('/').substringBefore('?')
                    saveBytesToFolder(context, bytes, preferredFileName = fileName)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

    suspend fun resolveOrMigratePdf(context: Context, rawReference: String): String {
        val trimmed = rawReference.trim()
        if (trimmed.isBlank()) return ""

        if (isInsideNookPdfsDir(context, trimmed)) {
            return trimmed
        }

        val localPath = if (trimmed.startsWith("file://")) {
            Uri.parse(trimmed).path ?: trimmed
        } else {
            trimmed
        }
        if (localPath.startsWith("/")) {
            val file = File(localPath)
            if (file.exists() && file.isFile) {
                saveFileToFolder(context, file)?.let { return it }
            }
        }

        if (looksLikeBase64Pdf(trimmed)) {
            saveBase64ToFolder(context, trimmed)?.let { return it }
        }

        if (trimmed.startsWith("content://", ignoreCase = true)) {
            saveUriToFolder(context, Uri.parse(trimmed))?.let { return it }
        }

        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            downloadUrlToFolder(context, trimmed)?.let { return it }
        }

        return trimmed
    }

    fun deletePdfIfOwned(context: Context, path: String) {
        if (path.isBlank()) return
        try {
            val file = File(path)
            if (!file.exists()) return
            val rootPath = getPdfsDir(context).canonicalPath
            if (file.canonicalPath.startsWith(rootPath)) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun openPdf(context: Context, path: String) {
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            Toast.makeText(context, "PDF file not found on device", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(viewIntent, "Open PDF")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (_: Exception) {
            Toast.makeText(context, "No PDF viewer app found on this device", Toast.LENGTH_SHORT).show()
        }
    }
}
