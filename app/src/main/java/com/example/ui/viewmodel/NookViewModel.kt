package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.Book
import com.example.data.model.LogEntry
import com.example.data.model.ReadingStats
import com.example.data.remote.OpenLibraryDoc
import com.example.data.repository.NookRepository
import com.example.ui.export.ExportHelper
import com.example.ui.export.FolderBackupResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ShelfSortOption(val displayName: String) {
    ALL("All"),
    READING("Reading"),
    FINISHED("Finished"),
    DNF("DNF"),
    NAME("Name (A-Z)"),
    TOP_RATED("Top Rated")
}

sealed interface SearchUiState {
    data object Idle : SearchUiState
    data object Loading : SearchUiState
    data class Success(val results: List<OpenLibraryDoc>) : SearchUiState
    data class Error(val message: String) : SearchUiState
}

class NookViewModel(
    private val repository: NookRepository
) : ViewModel() {

    val shelfBooks: StateFlow<List<Book>> = repository.allBooks
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _shelfSearchQuery = MutableStateFlow("")
    val shelfSearchQuery: StateFlow<String> = _shelfSearchQuery.asStateFlow()

    private val _shelfSortOption = MutableStateFlow(ShelfSortOption.ALL)
    val shelfSortOption: StateFlow<ShelfSortOption> = _shelfSortOption.asStateFlow()

    val filteredShelfBooks: StateFlow<List<Book>> = combine(
        repository.allBooks,
        _shelfSearchQuery,
        _shelfSortOption
    ) { books, query, sort ->
        val list = if (query.isBlank()) {
            books
        } else {
            val q = query.trim().lowercase()
            books.filter {
                it.title.lowercase().contains(q) || it.author.lowercase().contains(q)
            }
        }

        when (sort) {
            ShelfSortOption.ALL -> list
            ShelfSortOption.READING -> list.filter { it.status == Book.STATUS_CURRENTLY_READING }
            ShelfSortOption.FINISHED -> list.filter { it.isFinished }
            ShelfSortOption.DNF -> list.filter { it.isDnf }
            ShelfSortOption.NAME -> list.sortedBy { it.title.lowercase() }
            ShelfSortOption.TOP_RATED -> list.sortedWith(
                compareByDescending<Book> { it.rating }.thenBy { it.title.lowercase() }
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val stats: StateFlow<ReadingStats> = combine(
        repository.allBooks,
        repository.totalEntriesCount
    ) { books, entriesCount ->
        ReadingStats(
            currentlyReadingCount = books.count { it.status == Book.STATUS_CURRENTLY_READING },
            booksFinishedCount = books.count { it.isFinished },
            dnfCount = books.count { it.isDnf },
            notesWrittenCount = entriesCount,
            pagesReadSum = books.sumOf { it.pagesRead }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReadingStats()
    )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchUiState = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
    val searchUiState: StateFlow<SearchUiState> = _searchUiState.asStateFlow()

    private val _userMessage = MutableSharedFlow<String>()
    val userMessage: SharedFlow<String> = _userMessage.asSharedFlow()

    init {
        seedSampleDataIfEmpty()
        migrateExistingCovers()
    }

    private fun migrateExistingCovers() {
        viewModelScope.launch {
            repository.migrateExistingImagesToLocalFolder()
        }
    }

    private fun seedSampleDataIfEmpty() {
        viewModelScope.launch {
            val existing = repository.getAllBooksOnce()
            if (existing.isEmpty()) {
                val book1Id = repository.insertBook(
                    Book(
                        openLibraryId = "/works/OL262758W",
                        title = "The Hobbit",
                        author = "J.R.R. Tolkien",
                        totalPages = 310,
                        pagesRead = 184,
                        status = Book.STATUS_CURRENTLY_READING,
                        coverImageUrl = "https://covers.openlibrary.org/b/id/12003527-M.jpg",
                        rating = 0f
                    )
                )
                repository.insertLogEntry(
                    LogEntry(
                        bookId = book1Id,
                        content = "The description of Bag End is the epitome of coziness. Tea, seed cake, and warm fireplaces.",
                        type = LogEntry.TYPE_NOTE,
                        timestamp = System.currentTimeMillis() - 86400000L * 2
                    )
                )
                repository.insertLogEntry(
                    LogEntry(
                        bookId = book1Id,
                        content = "Riddles in the dark was thrilling. Gollum's dialogue was so cleverly written.",
                        type = LogEntry.TYPE_REVIEW,
                        timestamp = System.currentTimeMillis() - 3600000L * 4
                    )
                )

                val book2Id = repository.insertBook(
                    Book(
                        openLibraryId = "/works/OL102749W",
                        title = "Pride and Prejudice",
                        author = "Jane Austen",
                        totalPages = 432,
                        pagesRead = 432,
                        status = Book.STATUS_FINISHED,
                        coverImageUrl = "https://covers.openlibrary.org/b/id/8231856-M.jpg",
                        rating = 5f
                    )
                )
                repository.insertLogEntry(
                    LogEntry(
                        bookId = book2Id,
                        content = "Elizabeth Bennet remains one of the sharpest protagonists in classic literature.",
                        type = LogEntry.TYPE_REVIEW,
                        timestamp = System.currentTimeMillis() - 86400000L * 5
                    )
                )
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            _searchUiState.value = SearchUiState.Idle
        }
    }

    fun executeSearch() {
        val query = _searchQuery.value.trim()
        if (query.isBlank()) return

        viewModelScope.launch {
            _searchUiState.value = SearchUiState.Loading
            try {
                val results = repository.searchBooks(query)
                if (results.isEmpty()) {
                    _searchUiState.value = SearchUiState.Success(emptyList())
                } else {
                    _searchUiState.value = SearchUiState.Success(results)
                }
            } catch (e: Exception) {
                _searchUiState.value = SearchUiState.Error(
                    e.localizedMessage ?: "Could not connect to Open Library. Please check your connection."
                )
            }
        }
    }

    fun addBookFromSearch(doc: OpenLibraryDoc, onAdded: () -> Unit) {
        viewModelScope.launch {
            try {
                val newBook = Book(
                    openLibraryId = doc.key ?: "",
                    title = doc.title ?: "Untitled",
                    author = doc.displayAuthor,
                    totalPages = doc.displayPages,
                    pagesRead = 0,
                    status = Book.STATUS_CURRENTLY_READING,
                    coverImageUrl = doc.coverUrl,
                    rating = 0f
                )
                repository.insertBook(newBook)
                _userMessage.emit("Added \"${newBook.title}\" to your shelf")
                onAdded()
            } catch (e: Exception) {
                _userMessage.emit("Failed to add book: ${e.message}")
            }
        }
    }

    fun getBook(bookId: Long) = repository.getBook(bookId)

    fun getLogEntries(bookId: Long) = repository.getLogEntries(bookId)

    fun updatePagesRead(book: Book, newPages: Int) {
        viewModelScope.launch {
            val clamped = newPages.coerceIn(0, book.totalPages.coerceAtLeast(1))
            val newStatus = when {
                book.status == Book.STATUS_DNF -> Book.STATUS_DNF
                clamped >= book.totalPages && book.totalPages > 0 -> Book.STATUS_FINISHED
                book.status == Book.STATUS_FINISHED && clamped < book.totalPages -> Book.STATUS_CURRENTLY_READING
                else -> book.status
            }
            repository.updateProgress(book.id, clamped, newStatus)
        }
    }

    fun updateBookStatus(book: Book, newStatus: String) {
        viewModelScope.launch {
            val updatedPages = if (newStatus == Book.STATUS_FINISHED && book.pagesRead < book.totalPages) {
                book.totalPages
            } else if (newStatus == Book.STATUS_CURRENTLY_READING && book.pagesRead >= book.totalPages) {
                (book.totalPages - 1).coerceAtLeast(0)
            } else {
                book.pagesRead
            }
            repository.updateProgress(book.id, updatedPages, newStatus)
        }
    }

    fun updateBookRating(book: Book, newRating: Float) {
        viewModelScope.launch {
            val clamped = newRating.coerceIn(0f, 5f)
            repository.updateRating(book.id, clamped)
        }
    }

    fun addLogEntry(
        bookId: Long,
        content: String,
        type: String,
        imagePaths: List<String> = emptyList(),
        pdfPaths: List<String> = emptyList()
    ) {
        val trimmed = content.trim()
        if (trimmed.isBlank() && imagePaths.isEmpty() && pdfPaths.isEmpty()) return
        viewModelScope.launch {
            repository.insertLogEntry(
                LogEntry(
                    bookId = bookId,
                    content = trimmed,
                    type = type,
                    timestamp = System.currentTimeMillis(),
                    imagePaths = imagePaths,
                    pdfPaths = pdfPaths
                )
            )
        }
    }

    fun updateLogEntry(
        entry: LogEntry,
        newContent: String,
        newType: String = entry.type,
        newImagePaths: List<String> = entry.imagePaths,
        newPdfPaths: List<String> = entry.pdfPaths
    ) {
        val trimmed = newContent.trim()
        if (trimmed.isBlank() && newImagePaths.isEmpty() && newPdfPaths.isEmpty()) return
        viewModelScope.launch {
            repository.updateLogEntry(
                entry.copy(
                    content = trimmed,
                    type = newType,
                    imagePaths = newImagePaths,
                    pdfPaths = newPdfPaths
                )
            )
            _userMessage.emit("Updated ${if (newType == LogEntry.TYPE_REVIEW) "review" else "note"}")
        }
    }

    fun deleteLogEntry(entry: LogEntry) {
        viewModelScope.launch {
            repository.deleteLogEntry(entry)
        }
    }

    fun updateBookProperties(
        book: Book,
        newTitle: String,
        newAuthor: String,
        newTotalPages: Int,
        newPagesRead: Int,
        newCoverUrl: String,
        newStatus: String = book.status,
        newRating: Float = book.rating
    ) {
        viewModelScope.launch {
            val total = newTotalPages.coerceAtLeast(1)
            val read = newPagesRead.coerceIn(0, total)
            val resolvedStatus = when {
                newStatus == Book.STATUS_DNF -> Book.STATUS_DNF
                read >= total && total > 0 -> Book.STATUS_FINISHED
                newStatus == Book.STATUS_FINISHED && read < total -> Book.STATUS_CURRENTLY_READING
                else -> newStatus
            }
            val updated = book.copy(
                title = newTitle.trim().ifBlank { book.title },
                author = newAuthor.trim().ifBlank { book.author },
                totalPages = total,
                pagesRead = read,
                status = resolvedStatus,
                coverImageUrl = newCoverUrl,
                rating = newRating.coerceIn(0f, 5f)
            )
            repository.updateBook(updated)
            _userMessage.emit("Updated \"${updated.title}\"")
        }
    }

    fun deleteBook(book: Book, onComplete: () -> Unit) {
        viewModelScope.launch {
            repository.deleteBook(book)
            _userMessage.emit("Removed \"${book.title}\" from your shelf")
            onComplete()
        }
    }

    fun setShelfSearchQuery(query: String) {
        _shelfSearchQuery.value = query
    }

    fun setShelfSortOption(option: ShelfSortOption) {
        _shelfSortOption.value = option
    }

    fun addManualBook(
        title: String,
        author: String,
        totalPages: Int,
        pagesRead: Int,
        status: String,
        coverImageUrl: String = "",
        rating: Float = 0f,
        onAdded: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                val newBook = Book(
                    openLibraryId = "custom_${System.currentTimeMillis()}",
                    title = title,
                    author = author,
                    totalPages = totalPages,
                    pagesRead = pagesRead,
                    status = status,
                    coverImageUrl = coverImageUrl,
                    rating = rating.coerceIn(0f, 5f)
                )
                repository.insertBook(newBook)
                _userMessage.emit("Added \"${newBook.title}\" to your shelf")
                onAdded?.invoke()
            } catch (e: Exception) {
                _userMessage.emit("Failed to add book: ${e.message}")
            }
        }
    }

    fun prepareBackupJson(onReady: (String) -> Unit) {
        viewModelScope.launch {
            val books = repository.getAllBooksOnce()
            val entries = repository.getAllEntriesOnce()
            val json = ExportHelper.generateBackupJson(books, entries)
            onReady(json)
        }
    }

    fun backupAllToDownloads(context: Context, onComplete: (FolderBackupResult) -> Unit) {
        viewModelScope.launch {
            val payload = repository.prepareFolderBackupPayload(context)
            val books = repository.getAllBooksOnce()
            val entries = repository.getAllEntriesOnce()
            val result = ExportHelper.backupAllToDownloads(
                context = context,
                books = books,
                entries = entries,
                preparedPayload = payload
            )
            if (result.success) {
                val summary = if (result.pdfsCount > 0) {
                    "${result.imagesCount} images, ${result.pdfsCount} PDFs"
                } else {
                    "${result.imagesCount} images"
                }
                _userMessage.emit("Backup saved to ${result.folderDisplayPath} ($summary)")
            } else {
                _userMessage.emit(result.errorMessage ?: "Backup failed.")
            }
            onComplete(result)
        }
    }

    fun backupAllToFolder(context: Context, parentTreeUri: Uri, onComplete: (FolderBackupResult) -> Unit) {
        viewModelScope.launch {
            val payload = repository.prepareFolderBackupPayload(context)
            val books = repository.getAllBooksOnce()
            val entries = repository.getAllEntriesOnce()
            val result = ExportHelper.backupAllToTreeUri(
                context = context,
                parentTreeUri = parentTreeUri,
                books = books,
                entries = entries,
                preparedPayload = payload
            )
            if (result.success) {
                val summary = if (result.pdfsCount > 0) {
                    "${result.imagesCount} images, ${result.pdfsCount} PDFs"
                } else {
                    "${result.imagesCount} images"
                }
                _userMessage.emit("Backup saved in folder \"${result.folderDisplayPath}\" ($summary)")
            } else {
                _userMessage.emit(result.errorMessage ?: "Folder backup failed.")
            }
            onComplete(result)
        }
    }

    fun importBackupFolder(context: Context, treeUri: Uri, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val folderRead = ExportHelper.readBackupFromTreeUri(context, treeUri)
                val jsonContent = folderRead.jsonContent
                if (jsonContent == null) {
                    _userMessage.emit(folderRead.errorMessage ?: "Unable to read backup folder.")
                    onComplete()
                    return@launch
                }
                val parsed = ExportHelper.parseBackupJson(jsonContent)
                if (parsed.isEmpty()) {
                    _userMessage.emit("No valid books or notes found in the backup folder.")
                    onComplete()
                    return@launch
                }
                val (booksCount, entriesCount) = repository.importBackup(
                    parsedBooks = parsed,
                    context = context,
                    backupImageUris = folderRead.imageUrisByName
                )
                _userMessage.emit("Restored $booksCount new books and $entriesCount notes/reviews!")
            } catch (e: Exception) {
                _userMessage.emit("Folder import failed: ${e.localizedMessage ?: "Invalid backup format"}")
            } finally {
                onComplete()
            }
        }
    }

    fun importBackupJson(jsonString: String, context: Context? = null, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val parsed = ExportHelper.parseBackupJson(jsonString)
                if (parsed.isEmpty()) {
                    _userMessage.emit("No valid books or notes found in the backup.")
                    onComplete()
                    return@launch
                }
                val (booksCount, entriesCount) = repository.importBackup(
                    parsedBooks = parsed,
                    context = context
                )
                _userMessage.emit("Imported $booksCount books and $entriesCount notes/reviews successfully!")
            } catch (e: Exception) {
                _userMessage.emit("Import failed: ${e.localizedMessage ?: "Invalid JSON format"}")
            } finally {
                onComplete()
            }
        }
    }

    fun postUserMessage(message: String) {
        viewModelScope.launch {
            _userMessage.emit(message)
        }
    }

    fun prepareExportData(onReady: (String) -> Unit) {
        viewModelScope.launch {
            val books = repository.getAllBooksOnce()
            val entries = repository.getAllEntriesOnce()
            val formatted = ExportHelper.formatReadingLog(books, entries)
            onReady(formatted)
        }
    }
}

class NookViewModelFactory(
    private val repository: NookRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(NookViewModel::class.java)) {
            return NookViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
