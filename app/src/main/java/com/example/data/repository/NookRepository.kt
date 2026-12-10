package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.data.local.BookDao
import com.example.data.local.ImageStorageHelper
import com.example.data.local.LogEntryDao
import com.example.data.local.PdfStorageHelper
import com.example.data.model.Book
import com.example.data.model.LogEntry
import com.example.data.remote.OpenLibraryApi
import com.example.data.remote.OpenLibraryDoc
import com.example.ui.export.ExportHelper
import com.example.ui.export.FolderBackupPayload
import com.example.ui.export.ParsedBackupBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class NookRepository(
    private val bookDao: BookDao,
    private val logEntryDao: LogEntryDao,
    private val openLibraryApi: OpenLibraryApi,
    private val appContext: Context? = null
) {
    val allBooks: Flow<List<Book>> = bookDao.getAllBooks()

    val totalEntriesCount: Flow<Int> = logEntryDao.getTotalEntriesCount()

    fun getBook(id: Long): Flow<Book?> = bookDao.getBookById(id)

    fun getLogEntries(bookId: Long): Flow<List<LogEntry>> = logEntryDao.getEntriesForBook(bookId)

    suspend fun getBookOnce(id: Long): Book? = withContext(Dispatchers.IO) {
        bookDao.getBookByIdOnce(id)
    }

    suspend fun getAllBooksOnce(): List<Book> = withContext(Dispatchers.IO) {
        bookDao.getAllBooksOnce()
    }

    suspend fun getAllEntriesOnce(): List<LogEntry> = withContext(Dispatchers.IO) {
        logEntryDao.getAllEntriesOnce()
    }

    suspend fun insertBook(book: Book): Long = withContext(Dispatchers.IO) {
        val resolvedBook = if (appContext != null && book.coverImageUrl.isNotBlank()) {
            val savedPath = ImageStorageHelper.resolveOrMigrateImage(appContext, book.coverImageUrl, isCover = true)
            book.copy(coverImageUrl = savedPath)
        } else {
            book
        }
        bookDao.insertBook(resolvedBook)
    }

    suspend fun updateBook(book: Book) = withContext(Dispatchers.IO) {
        val resolvedBook = if (appContext != null && book.coverImageUrl.isNotBlank()) {
            val savedPath = ImageStorageHelper.resolveOrMigrateImage(appContext, book.coverImageUrl, isCover = true)
            book.copy(coverImageUrl = savedPath)
        } else {
            book
        }
        bookDao.updateBook(resolvedBook)
    }

    suspend fun updateProgress(bookId: Long, pagesRead: Int, status: String) = withContext(Dispatchers.IO) {
        bookDao.updateProgress(bookId, pagesRead, status)
    }

    suspend fun updateRating(bookId: Long, rating: Float) = withContext(Dispatchers.IO) {
        bookDao.updateRating(bookId, rating)
    }

    suspend fun deleteBook(book: Book) = withContext(Dispatchers.IO) {
        val entries = logEntryDao.getAllEntriesOnce().filter { it.bookId == book.id }
        bookDao.deleteBook(book)
        if (appContext != null) {
            if (book.coverImageUrl.isNotBlank()) {
                ImageStorageHelper.deleteImageIfOwned(appContext, book.coverImageUrl)
            }
            entries.forEach { entry ->
                entry.imagePaths.forEach { path ->
                    ImageStorageHelper.deleteImageIfOwned(appContext, path)
                }
                entry.pdfPaths.forEach { path ->
                    PdfStorageHelper.deletePdfIfOwned(appContext, path)
                }
            }
        }
    }

    suspend fun insertLogEntry(entry: LogEntry): Long = withContext(Dispatchers.IO) {
        logEntryDao.insertEntry(entry)
    }

    suspend fun updateLogEntry(entry: LogEntry) = withContext(Dispatchers.IO) {
        logEntryDao.updateEntry(entry)
    }

    suspend fun deleteLogEntry(entry: LogEntry) = withContext(Dispatchers.IO) {
        logEntryDao.deleteEntry(entry)
        if (appContext != null) {
            entry.imagePaths.forEach { path ->
                ImageStorageHelper.deleteImageIfOwned(appContext, path)
            }
            entry.pdfPaths.forEach { path ->
                PdfStorageHelper.deletePdfIfOwned(appContext, path)
            }
        }
    }

    suspend fun migrateExistingImagesToLocalFolder() = withContext(Dispatchers.IO) {
        val ctx = appContext ?: return@withContext
        val books = bookDao.getAllBooksOnce()
        for (book in books) {
            if (book.coverImageUrl.isNotBlank() && !ImageStorageHelper.isInsideNookImagesDir(ctx, book.coverImageUrl)) {
                val resolved = ImageStorageHelper.resolveOrMigrateImage(ctx, book.coverImageUrl, isCover = true)
                if (resolved != book.coverImageUrl) {
                    bookDao.updateBook(book.copy(coverImageUrl = resolved))
                }
            }
        }
    }

    suspend fun prepareFolderBackupPayload(context: Context): FolderBackupPayload = withContext(Dispatchers.IO) {
        val books = bookDao.getAllBooksOnce()
        val entries = logEntryDao.getAllEntriesOnce()
        val payload = ExportHelper.prepareFolderBackupPayload(context, books, entries)
        payload.updatedBooks.forEach { bookDao.updateBook(it) }
        payload.updatedEntries.forEach { logEntryDao.updateEntry(it) }
        payload
    }

    suspend fun importBackup(
        parsedBooks: List<ParsedBackupBook>,
        context: Context? = appContext,
        backupImageUris: Map<String, Uri> = emptyMap()
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val resolvedBooks = if (context != null) {
            ExportHelper.resolveImportedBackupImages(context, parsedBooks, backupImageUris)
        } else {
            parsedBooks
        }

        var booksImported = 0
        var entriesImported = 0

        val existingBooks = bookDao.getAllBooksOnce()
        val existingEntries = logEntryDao.getAllEntriesOnce()

        for (item in resolvedBooks) {
            val incomingBook = item.book
            val matchedBook = existingBooks.find { existing ->
                (existing.openLibraryId.isNotBlank() && existing.openLibraryId == incomingBook.openLibraryId) ||
                    (existing.title.equals(incomingBook.title, ignoreCase = true) && existing.author.equals(incomingBook.author, ignoreCase = true))
            }

            val targetBookId = if (matchedBook != null) {
                val mergedStatus = when {
                    matchedBook.status == Book.STATUS_FINISHED || incomingBook.status == Book.STATUS_FINISHED -> Book.STATUS_FINISHED
                    incomingBook.status == Book.STATUS_DNF -> Book.STATUS_DNF
                    else -> matchedBook.status
                }
                val mergedRating = if (matchedBook.rating <= 0f && incomingBook.rating > 0f) {
                    incomingBook.rating
                } else {
                    matchedBook.rating
                }
                val mergedCover = if (matchedBook.coverImageUrl.isBlank() && incomingBook.coverImageUrl.isNotBlank()) {
                    incomingBook.coverImageUrl
                } else if (context != null && incomingBook.coverImageUrl.isNotBlank() &&
                    !ImageStorageHelper.isInsideNookImagesDir(context, matchedBook.coverImageUrl)
                ) {
                    incomingBook.coverImageUrl
                } else {
                    matchedBook.coverImageUrl
                }

                val updatedBook = matchedBook.copy(
                    pagesRead = maxOf(matchedBook.pagesRead, incomingBook.pagesRead),
                    status = mergedStatus,
                    rating = mergedRating,
                    coverImageUrl = mergedCover
                )
                bookDao.updateBook(updatedBook)
                matchedBook.id
            } else {
                val newId = bookDao.insertBook(incomingBook.copy(id = 0))
                booksImported++
                newId
            }

            val existingForBook = existingEntries.filter { it.bookId == targetBookId }
            for (entry in item.entries) {
                val matchingExisting = existingForBook.find { existing ->
                    existing.timestamp == entry.timestamp &&
                        existing.type == entry.type &&
                        existing.content == entry.content
                }
                if (matchingExisting == null) {
                    logEntryDao.insertEntry(
                        entry.copy(
                            id = 0,
                            bookId = targetBookId
                        )
                    )
                    entriesImported++
                } else {
                    val missingImages = entry.imagePaths.filter { img ->
                        matchingExisting.imagePaths.none { it == img }
                    }
                    val missingPdfs = entry.pdfPaths.filter { pdf ->
                        matchingExisting.pdfPaths.none { it == pdf }
                    }
                    val needsImagesRestore = matchingExisting.imagePaths.isEmpty() && entry.imagePaths.isNotEmpty()
                    val needsPdfsRestore = matchingExisting.pdfPaths.isEmpty() && entry.pdfPaths.isNotEmpty()
                    if (needsImagesRestore || needsPdfsRestore ||
                        (missingImages.isNotEmpty() && matchingExisting.imagePaths.size < entry.imagePaths.size) ||
                        (missingPdfs.isNotEmpty() && matchingExisting.pdfPaths.size < entry.pdfPaths.size)
                    ) {
                        logEntryDao.updateEntry(
                            matchingExisting.copy(
                                imagePaths = if (needsImagesRestore) entry.imagePaths else matchingExisting.imagePaths,
                                pdfPaths = if (needsPdfsRestore) entry.pdfPaths else matchingExisting.pdfPaths
                            )
                        )
                    }
                }
            }
        }

        Pair(booksImported, entriesImported)
    }

    suspend fun searchBooks(query: String): List<OpenLibraryDoc> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val response = openLibraryApi.searchBooks(trimmed)
        response.docs ?: emptyList()
    }
}
