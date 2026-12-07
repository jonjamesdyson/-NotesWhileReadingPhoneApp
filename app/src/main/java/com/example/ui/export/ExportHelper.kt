package com.example.ui.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.local.ImageStorageHelper
import com.example.data.model.Book
import com.example.data.model.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ParsedBackupBook(
    val book: Book,
    val entries: List<LogEntry>
)

data class ImportResult(
    val success: Boolean,
    val booksCount: Int = 0,
    val entriesCount: Int = 0,
    val errorMessage: String? = null
)

data class BackupImageAsset(
    val sourceFile: File,
    val relativePath: String,
    val fileName: String,
    val mimeType: String
)

data class FolderBackupPayload(
    val jsonContent: String,
    val imageAssets: List<BackupImageAsset>,
    val updatedBooks: List<Book>,
    val updatedEntries: List<LogEntry>
)

data class FolderBackupResult(
    val success: Boolean,
    val folderDisplayPath: String = "",
    val booksCount: Int = 0,
    val entriesCount: Int = 0,
    val imagesCount: Int = 0,
    val errorMessage: String? = null
)

data class FolderBackupReadResult(
    val jsonContent: String?,
    val imageUrisByName: Map<String, Uri> = emptyMap(),
    val errorMessage: String? = null
)

object ExportHelper {

    fun generateBackupFolderName(now: Date = Date()): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        return "nook_${formatter.format(now)}"
    }

    /**
     * Generates a complete JSON backup containing all books, ratings, DNF statuses,
     * notes, reviews, and image references.
     */
    fun generateBackupJson(
        books: List<Book>,
        entries: List<LogEntry>,
        coverOverrideByBookId: Map<Long, String> = emptyMap(),
        entryImagesOverrideById: Map<Long, List<String>> = emptyMap()
    ): String {
        val root = JSONObject()
        root.put("app", "Nook")
        root.put("version", 2)
        root.put("exportTimestamp", System.currentTimeMillis())
        root.put("booksCount", books.size)
        root.put("entriesCount", entries.size)

        val entriesByBook = entries.groupBy { it.bookId }

        val booksArray = JSONArray()
        books.forEach { book ->
            val bookObj = JSONObject()
            bookObj.put("id", book.id)
            bookObj.put("openLibraryId", book.openLibraryId)
            bookObj.put("title", book.title)
            bookObj.put("author", book.author)
            bookObj.put("totalPages", book.totalPages)
            bookObj.put("pagesRead", book.pagesRead)
            bookObj.put("status", book.status)
            bookObj.put("rating", book.rating.toDouble())
            bookObj.put("coverImageUrl", coverOverrideByBookId[book.id] ?: book.coverImageUrl)

            val bookEntries = entriesByBook[book.id] ?: emptyList()
            val entriesArray = JSONArray()
            bookEntries.forEach { entry ->
                val entryObj = JSONObject()
                entryObj.put("id", entry.id)
                entryObj.put("bookId", entry.bookId)
                entryObj.put("content", entry.content)
                entryObj.put("type", entry.type)
                entryObj.put("timestamp", entry.timestamp)

                val imgList = entryImagesOverrideById[entry.id] ?: entry.imagePaths
                val imagesArray = JSONArray()
                imgList.forEach { path -> imagesArray.put(path) }
                entryObj.put("imagePaths", imagesArray)

                entriesArray.put(entryObj)
            }
            bookObj.put("entries", entriesArray)
            booksArray.put(bookObj)
        }

        root.put("books", booksArray)
        return root.toString(2)
    }

    /**
     * Parses a JSON backup string (both legacy v1 and v2 formats) into books and their
     * associated log entries (notes, reviews, and image references).
     */
    fun parseBackupJson(jsonString: String): List<ParsedBackupBook> {
        val trimmedJson = jsonString.trim()
        val booksArray = if (trimmedJson.startsWith("[")) {
            JSONArray(trimmedJson)
        } else {
            val root = JSONObject(trimmedJson)
            if (root.has("books")) {
                root.getJSONArray("books")
            } else {
                JSONArray()
            }
        }

        val result = mutableListOf<ParsedBackupBook>()

        for (i in 0 until booksArray.length()) {
            val bObj = booksArray.getJSONObject(i)
            val title = bObj.optString("title", "Untitled Book")
            val author = bObj.optString("author", "Unknown Author")
            val totalPages = bObj.optInt("totalPages", 100)
            val pagesRead = bObj.optInt("pagesRead", 0)
            val rawStatus = bObj.optString("status", Book.STATUS_CURRENTLY_READING)
            val status = when {
                rawStatus.equals(Book.STATUS_DNF, ignoreCase = true) ||
                    rawStatus.equals("Did Not Finish", ignoreCase = true) -> Book.STATUS_DNF
                rawStatus.equals(Book.STATUS_FINISHED, ignoreCase = true) -> Book.STATUS_FINISHED
                else -> Book.STATUS_CURRENTLY_READING
            }
            val rating = bObj.optDouble("rating", 0.0).toFloat().coerceIn(0f, 5f)
            val coverImageUrl = listOf(
                bObj.optString("coverImageUrl", ""),
                bObj.optString("coverBase64", ""),
                bObj.optString("coverImageBase64", ""),
                bObj.optString("cover", "")
            ).firstOrNull { it.isNotBlank() } ?: ""
            val openLibraryId = bObj.optString("openLibraryId", "imported_${System.currentTimeMillis()}_$i")

            val book = Book(
                id = 0,
                openLibraryId = openLibraryId,
                title = title,
                author = author,
                totalPages = totalPages,
                pagesRead = pagesRead,
                status = status,
                coverImageUrl = coverImageUrl,
                rating = rating
            )

            val entriesList = mutableListOf<LogEntry>()
            if (bObj.has("entries")) {
                val entriesArray = bObj.getJSONArray("entries")
                for (j in 0 until entriesArray.length()) {
                    val eObj = entriesArray.getJSONObject(j)
                    val content = eObj.optString("content", "")
                    val type = eObj.optString("type", LogEntry.TYPE_NOTE)
                    val timestamp = eObj.optLong("timestamp", System.currentTimeMillis())

                    val parsedImages = mutableListOf<String>()
                    extractImageReferences(eObj, "imagePaths", parsedImages)
                    extractImageReferences(eObj, "images", parsedImages)
                    val singleImg = listOf(
                        eObj.optString("image", ""),
                        eObj.optString("imageUrl", ""),
                        eObj.optString("imageBase64", "")
                    ).firstOrNull { it.isNotBlank() }
                    if (!singleImg.isNullOrBlank() && !parsedImages.contains(singleImg)) {
                        parsedImages.add(singleImg)
                    }

                    if (content.isNotBlank() || parsedImages.isNotEmpty()) {
                        entriesList.add(
                            LogEntry(
                                id = 0,
                                bookId = 0,
                                content = content,
                                type = type,
                                timestamp = timestamp,
                                imagePaths = parsedImages
                            )
                        )
                    }
                }
            }

            result.add(ParsedBackupBook(book, entriesList))
        }

        return result
    }

    private fun extractImageReferences(obj: JSONObject, key: String, dest: MutableList<String>) {
        if (!obj.has(key)) return
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            for (k in 0 until arr.length()) {
                val item = arr.optString(k, "")
                if (item.isNotBlank() && !dest.contains(item)) {
                    dest.add(item)
                }
            }
        } else {
            val single = obj.optString(key, "")
            if (single.isNotBlank() && !dest.contains(single)) {
                dest.add(single)
            }
        }
    }

    /**
     * Migrates any non-local cover or note images before backup and collects all
     * local image files into a unified folder backup payload.
     */
    suspend fun prepareFolderBackupPayload(
        context: Context,
        books: List<Book>,
        entries: List<LogEntry>
    ): FolderBackupPayload = withContext(Dispatchers.IO) {
        val updatedBooks = mutableListOf<Book>()
        val updatedEntries = mutableListOf<LogEntry>()
        val resolvedBooks = mutableListOf<Book>()
        val resolvedEntries = mutableListOf<LogEntry>()

        for (book in books) {
            if (book.coverImageUrl.isNotBlank()) {
                val resolved = ImageStorageHelper.resolveOrMigrateImage(context, book.coverImageUrl, isCover = true)
                if (resolved != book.coverImageUrl) {
                    val updated = book.copy(coverImageUrl = resolved)
                    updatedBooks.add(updated)
                    resolvedBooks.add(updated)
                } else {
                    resolvedBooks.add(book)
                }
            } else {
                resolvedBooks.add(book)
            }
        }

        for (entry in entries) {
            if (entry.imagePaths.isNotEmpty()) {
                var changed = false
                val migratedPaths = entry.imagePaths.map { path ->
                    val resolved = ImageStorageHelper.resolveOrMigrateImage(context, path, isCover = false)
                    if (resolved != path) changed = true
                    resolved
                }
                if (changed) {
                    val updated = entry.copy(imagePaths = migratedPaths)
                    updatedEntries.add(updated)
                    resolvedEntries.add(updated)
                } else {
                    resolvedEntries.add(entry)
                }
            } else {
                resolvedEntries.add(entry)
            }
        }

        val imageAssets = mutableListOf<BackupImageAsset>()
        val usedFileNames = mutableSetOf<String>()
        val coverOverrideByBookId = mutableMapOf<Long, String>()
        val entryImagesOverrideById = mutableMapOf<Long, List<String>>()

        fun registerAsset(file: File, prefix: String): String {
            var candidate = "${prefix}_${file.name}"
            if (usedFileNames.contains(candidate)) {
                val ext = file.extension.ifBlank { "jpg" }
                val base = file.nameWithoutExtension
                var counter = 1
                while (usedFileNames.contains("${prefix}_${base}_$counter.$ext")) {
                    counter++
                }
                candidate = "${prefix}_${base}_$counter.$ext"
            }
            usedFileNames.add(candidate)
            val relativePath = "images/$candidate"
            imageAssets.add(
                BackupImageAsset(
                    sourceFile = file,
                    relativePath = relativePath,
                    fileName = candidate,
                    mimeType = ImageStorageHelper.inferMimeTypeFromFileName(candidate)
                )
            )
            return relativePath
        }

        for (book in resolvedBooks) {
            if (book.coverImageUrl.isNotBlank()) {
                val file = File(book.coverImageUrl)
                if (file.exists() && file.isFile) {
                    coverOverrideByBookId[book.id] = registerAsset(file, "cover_${book.id}")
                }
            }
        }

        for (entry in resolvedEntries) {
            if (entry.imagePaths.isNotEmpty()) {
                val overrides = entry.imagePaths.mapIndexed { idx, path ->
                    val file = File(path)
                    if (file.exists() && file.isFile) {
                        registerAsset(file, "note_${entry.id}_$idx")
                    } else {
                        path
                    }
                }
                entryImagesOverrideById[entry.id] = overrides
            }
        }

        val jsonContent = generateBackupJson(
            books = resolvedBooks,
            entries = resolvedEntries,
            coverOverrideByBookId = coverOverrideByBookId,
            entryImagesOverrideById = entryImagesOverrideById
        )

        FolderBackupPayload(
            jsonContent = jsonContent,
            imageAssets = imageAssets,
            updatedBooks = updatedBooks,
            updatedEntries = updatedEntries
        )
    }

    /**
     * Resolves imported image references from either a backup folder's images/ directory
     * or legacy JSON formats (URLs, data:image/base64, content:// URIs, old paths),
     * saving every image as an actual file inside filesDir/nook_images/.
     */
    suspend fun resolveImportedBackupImages(
        context: Context,
        parsedBooks: List<ParsedBackupBook>,
        backupImageUris: Map<String, Uri> = emptyMap()
    ): List<ParsedBackupBook> = withContext(Dispatchers.IO) {
        parsedBooks.map { item ->
            val resolvedCover = resolveSingleImportedImage(
                context = context,
                rawRef = item.book.coverImageUrl,
                isCover = true,
                backupImageUris = backupImageUris
            )

            val resolvedEntries = item.entries.map { entry ->
                if (entry.imagePaths.isEmpty()) {
                    entry
                } else {
                    val resolvedPaths = entry.imagePaths.mapNotNull { rawImg ->
                        val resolved = resolveSingleImportedImage(
                            context = context,
                            rawRef = rawImg,
                            isCover = false,
                            backupImageUris = backupImageUris
                        )
                        resolved.takeIf { it.isNotBlank() }
                    }
                    entry.copy(imagePaths = resolvedPaths)
                }
            }

            item.copy(
                book = item.book.copy(coverImageUrl = resolvedCover),
                entries = resolvedEntries
            )
        }
    }

    private suspend fun resolveSingleImportedImage(
        context: Context,
        rawRef: String,
        isCover: Boolean,
        backupImageUris: Map<String, Uri>
    ): String {
        val trimmed = rawRef.trim()
        if (trimmed.isBlank()) return ""

        if (backupImageUris.isNotEmpty()) {
            val fileNameOnly = trimmed.substringAfterLast('/').substringAfterLast('\\')
            val matchedUri = backupImageUris[trimmed]
                ?: backupImageUris["images/$fileNameOnly"]
                ?: backupImageUris[fileNameOnly]
            if (matchedUri != null) {
                ImageStorageHelper.saveUriToFolder(context, matchedUri, isCover = isCover)?.let {
                    return it
                }
            }
        }

        return ImageStorageHelper.resolveOrMigrateImage(context, trimmed, isCover = isCover)
    }

    /**
     * Writes the complete backup (nook_backup.json + images/ folder) into a new
     * timestamped subfolder (nook_YYYY-MM-DD_HH-mm-ss) inside the user-selected SAF directory.
     */
    suspend fun backupAllToTreeUri(
        context: Context,
        parentTreeUri: Uri,
        books: List<Book>,
        entries: List<LogEntry>,
        preparedPayload: FolderBackupPayload? = null
    ): FolderBackupResult = withContext(Dispatchers.IO) {
        try {
            val payload = preparedPayload ?: prepareFolderBackupPayload(context, books, entries)
            val resolver = context.contentResolver
            val folderName = generateBackupFolderName()

            val parentDocId = DocumentsContract.getTreeDocumentId(parentTreeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(parentTreeUri, parentDocId)

            val backupFolderUri = DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                folderName
            ) ?: return@withContext FolderBackupResult(
                success = false,
                errorMessage = "Could not create backup folder in selected directory."
            )

            val jsonFileUri = DocumentsContract.createDocument(
                resolver,
                backupFolderUri,
                "application/json",
                "nook_backup.json"
            ) ?: return@withContext FolderBackupResult(
                success = false,
                errorMessage = "Could not create nook_backup.json."
            )

            resolver.openOutputStream(jsonFileUri)?.use { os ->
                os.write(payload.jsonContent.toByteArray(Charsets.UTF_8))
                os.flush()
            } ?: return@withContext FolderBackupResult(
                success = false,
                errorMessage = "Failed writing nook_backup.json."
            )

            var imagesCopied = 0
            if (payload.imageAssets.isNotEmpty()) {
                val imagesDirUri = DocumentsContract.createDocument(
                    resolver,
                    backupFolderUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    "images"
                )
                if (imagesDirUri != null) {
                    for (asset in payload.imageAssets) {
                        val imgDocUri = DocumentsContract.createDocument(
                            resolver,
                            imagesDirUri,
                            asset.mimeType,
                            asset.fileName
                        )
                        if (imgDocUri != null) {
                            resolver.openOutputStream(imgDocUri)?.use { os ->
                                asset.sourceFile.inputStream().use { input ->
                                    input.copyTo(os)
                                }
                                os.flush()
                            }
                            imagesCopied++
                        }
                    }
                }
            }

            FolderBackupResult(
                success = true,
                folderDisplayPath = folderName,
                booksCount = books.size,
                entriesCount = entries.size,
                imagesCount = imagesCopied
            )
        } catch (e: Exception) {
            e.printStackTrace()
            FolderBackupResult(
                success = false,
                errorMessage = e.localizedMessage ?: "Folder backup failed."
            )
        }
    }

    /**
     * One-tap backup on Android 10+ (API 29+) saving directly to
     * Downloads/nook_YYYY-MM-DD_HH-mm-ss/ using MediaStore.Downloads (zero permissions).
     */
    suspend fun backupAllToDownloads(
        context: Context,
        books: List<Book>,
        entries: List<LogEntry>,
        preparedPayload: FolderBackupPayload? = null
    ): FolderBackupResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext FolderBackupResult(
                success = false,
                errorMessage = "Direct Downloads folder backup requires Android 10 or newer. Please choose a folder instead."
            )
        }
        try {
            val payload = preparedPayload ?: prepareFolderBackupPayload(context, books, entries)
            val resolver = context.contentResolver
            val folderName = generateBackupFolderName()
            val baseRelativePath = "${Environment.DIRECTORY_DOWNLOADS}/$folderName"

            val jsonValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "nook_backup.json")
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, baseRelativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val jsonUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, jsonValues)
                ?: return@withContext FolderBackupResult(
                    success = false,
                    errorMessage = "Could not create backup file in Downloads."
                )

            resolver.openOutputStream(jsonUri)?.use { os ->
                os.write(payload.jsonContent.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            jsonValues.clear()
            jsonValues.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(jsonUri, jsonValues, null, null)

            var imagesCopied = 0
            val imagesRelativePath = "$baseRelativePath/images"
            for (asset in payload.imageAssets) {
                val imgValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, asset.fileName)
                    put(MediaStore.Downloads.MIME_TYPE, asset.mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, imagesRelativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val imgUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, imgValues)
                if (imgUri != null) {
                    resolver.openOutputStream(imgUri)?.use { os ->
                        asset.sourceFile.inputStream().use { input ->
                            input.copyTo(os)
                        }
                        os.flush()
                    }
                    imgValues.clear()
                    imgValues.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(imgUri, imgValues, null, null)
                    imagesCopied++
                }
            }

            FolderBackupResult(
                success = true,
                folderDisplayPath = "Downloads/$folderName",
                booksCount = books.size,
                entriesCount = entries.size,
                imagesCount = imagesCopied
            )
        } catch (e: Exception) {
            e.printStackTrace()
            FolderBackupResult(
                success = false,
                errorMessage = e.localizedMessage ?: "Downloads backup failed."
            )
        }
    }

    /**
     * Reads a Nook backup folder selected via OpenDocumentTree (nook_backup.json + images/).
     */
    suspend fun readBackupFromTreeUri(
        context: Context,
        treeUri: Uri
    ): FolderBackupReadResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val children = queryDocumentChildren(context, treeUri, rootDocId)

            var jsonUri: Uri? = children.firstOrNull {
                it.name.equals("nook_backup.json", ignoreCase = true)
            }?.uri ?: children.firstOrNull {
                !it.isDirectory && it.name.endsWith(".json", ignoreCase = true)
            }?.uri

            val imageMap = mutableMapOf<String, Uri>()

            val imagesDir = children.firstOrNull {
                it.isDirectory && it.name.equals("images", ignoreCase = true)
            }
            if (imagesDir != null) {
                val imageChildren = queryDocumentChildren(context, treeUri, imagesDir.docId)
                for (img in imageChildren) {
                    if (!img.isDirectory) {
                        imageMap[img.name] = img.uri
                        imageMap["images/${img.name}"] = img.uri
                    }
                }
            }

            // Also collect any loose image files in the selected root folder
            for (child in children) {
                if (!child.isDirectory && isImageFileName(child.name)) {
                    imageMap.putIfAbsent(child.name, child.uri)
                    imageMap.putIfAbsent("images/${child.name}", child.uri)
                }
            }

            if (jsonUri == null) {
                return@withContext FolderBackupReadResult(
                    jsonContent = null,
                    errorMessage = "No nook_backup.json file found in the selected folder."
                )
            }

            val jsonContent = readJsonFromUri(context, jsonUri)
                ?: return@withContext FolderBackupReadResult(
                    jsonContent = null,
                    errorMessage = "Unable to read backup JSON file."
                )

            FolderBackupReadResult(
                jsonContent = jsonContent,
                imageUrisByName = imageMap
            )
        } catch (e: Exception) {
            e.printStackTrace()
            FolderBackupReadResult(
                jsonContent = null,
                errorMessage = e.localizedMessage ?: "Failed to read backup folder."
            )
        }
    }

    private data class DocChild(
        val docId: String,
        val name: String,
        val isDirectory: Boolean,
        val uri: Uri
    )

    private fun queryDocumentChildren(
        context: Context,
        treeUri: Uri,
        parentDocId: String
    ): List<DocChild> {
        val list = mutableListOf<DocChild>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx)
                val name = cursor.getString(nameIdx) ?: ""
                val mime = cursor.getString(mimeIdx) ?: ""
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                list.add(DocChild(docId, name, isDir, docUri))
            }
        }
        return list
    }

    private fun isImageFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("jpg", "jpeg", "png", "webp", "gif")
    }

    /**
     * Writes JSON content to an OutputStream from a Storage Access Framework Uri.
     */
    fun saveJsonToUri(context: Context, uri: Uri, jsonContent: String): Boolean {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(jsonContent.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Reads JSON content from an InputStream from a Storage Access Framework Uri.
     */
    fun readJsonFromUri(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Shares a .json file via Android Share sheet using FileProvider.
     */
    fun shareJsonFile(context: Context, jsonContent: String, fileName: String = "nook_backup.json") {
        try {
            val cacheFile = File(context.cacheDir, fileName)
            FileOutputStream(cacheFile).use { fos ->
                fos.write(jsonContent.toByteArray(Charsets.UTF_8))
                fos.flush()
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                cacheFile
            )

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Nook Reading Log Backup (JSON)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val chooser = Intent.createChooser(sendIntent, "Export Nook Backup JSON")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Could not share backup file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun formatReadingLog(books: List<Book>, entries: List<LogEntry>): String {
        val dateFormat = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
        val exportDate = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

        val sb = StringBuilder()
        sb.appendLine("========================================")
        sb.appendLine("        NOOK - READING LOG EXPORT       ")
        sb.appendLine("========================================")
        sb.appendLine("Export Date: $exportDate")
        sb.appendLine("Total Books: ${books.size}")
        val finishedCount = books.count { it.isFinished }
        val dnfCount = books.count { it.isDnf }
        val readingCount = books.count { !it.isFinished && !it.isDnf }
        val pagesSum = books.sumOf { it.pagesRead }
        sb.appendLine("Finished: $finishedCount | Reading: $readingCount | DNF: $dnfCount")
        sb.appendLine("Total Pages Read: $pagesSum")
        sb.appendLine("Total Notes & Reviews: ${entries.size}")
        sb.appendLine("========================================\n")

        val entriesByBook = entries.groupBy { it.bookId }

        books.forEachIndexed { index, book ->
            sb.appendLine("----------------------------------------")
            sb.appendLine("[${index + 1}] ${book.title.uppercase()}")
            sb.appendLine("Author: ${book.author}")
            sb.appendLine("Status: ${book.status}")
            if (book.rating > 0f) {
                val ratingDisplay = if (book.rating % 1f == 0f) "${book.rating.toInt()}" else "${book.rating}"
                sb.appendLine("Rating: $ratingDisplay / 5 stars")
            }
            sb.appendLine("Progress: ${book.pagesRead} / ${book.totalPages} pages (${book.progressPercent}%)")
            if (book.openLibraryId.isNotBlank()) {
                sb.appendLine("Open Library ID: ${book.openLibraryId}")
            }

            val bookEntries = entriesByBook[book.id] ?: emptyList()
            if (bookEntries.isNotEmpty()) {
                sb.appendLine("\n  Notes & Reviews (${bookEntries.size}):")
                bookEntries.sortedBy { it.timestamp }.forEach { entry ->
                    val dateStr = dateFormat.format(Date(entry.timestamp))
                    sb.appendLine("  • [${entry.type.uppercase()}] ($dateStr):")
                    if (entry.content.isNotBlank()) {
                        sb.appendLine("    \"${entry.content}\"")
                    }
                    if (entry.imagePaths.isNotEmpty()) {
                        sb.appendLine("    [Attached images: ${entry.imagePaths.size}]")
                    }
                }
            } else {
                sb.appendLine("  (No notes or reviews recorded yet)")
            }
            sb.appendLine()
        }

        sb.appendLine("========================================")
        sb.appendLine("Exported from Nook • Cozy Reading Log")
        sb.appendLine("========================================")

        return sb.toString()
    }
}

/**
 * Android Context extension function to launch an email share intent specifically via Email.
 */
fun Context.sendExportEmail(
    subject: String = "Nook Reading Log Export",
    body: String,
    recipientEmail: String? = null
) {
    val emailIntent = Intent(Intent.ACTION_SEND).apply {
        type = "message/rfc822"
        if (!recipientEmail.isNullOrBlank()) {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(recipientEmail))
        }
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }

    try {
        val chooserIntent = Intent.createChooser(emailIntent, "Export Reading Log via Email")
        chooserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(chooserIntent)
    } catch (e: Exception) {
        try {
            val mailtoIntent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(mailtoIntent)
        } catch (fallbackError: Exception) {
            Toast.makeText(this, "No email client found on device", Toast.LENGTH_SHORT).show()
        }
    }
}
