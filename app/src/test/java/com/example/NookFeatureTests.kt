package com.example

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ImageStorageHelper
import com.example.data.local.NookDatabase
import com.example.data.model.Book
import com.example.data.model.LogEntry
import com.example.ui.export.ExportHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NookFeatureTests {

    private lateinit var context: Context
    private lateinit var db: NookDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, NookDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createValidPngBase64DataUri(): String {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
        val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        return "data:image/png;base64,$encoded"
    }

    @Test
    fun `book DNF status is not treated as finished and preserves rating`() = runTest {
        val book = Book(
            openLibraryId = "custom_1",
            title = "Moby Dick",
            author = "Herman Melville",
            totalPages = 600,
            pagesRead = 600,
            status = Book.STATUS_DNF,
            rating = 3f
        )
        assertTrue(book.isDnf)
        assertFalse(book.isFinished)

        val id = db.bookDao().insertBook(book)
        db.bookDao().updateRating(id, 4f)
        val loaded = db.bookDao().getBookByIdOnce(id)
        assertEquals(4f, loaded?.rating ?: 0f, 0.01f)
        assertEquals(Book.STATUS_DNF, loaded?.status)
    }

    @Test
    fun `log entry persists imagePaths in Room`() = runTest {
        val bookId = db.bookDao().insertBook(
            Book(
                openLibraryId = "custom_2",
                title = "Dune",
                author = "Frank Herbert",
                totalPages = 500
            )
        )
        val entry = LogEntry(
            bookId = bookId,
            content = "Map note",
            type = LogEntry.TYPE_NOTE,
            imagePaths = listOf("/tmp/img1.jpg", "/tmp/img2.png")
        )
        db.logEntryDao().insertEntry(entry)

        val entries = db.logEntryDao().getAllEntriesOnce()
        assertEquals(1, entries.size)
        assertEquals(listOf("/tmp/img1.jpg", "/tmp/img2.png"), entries.first().imagePaths)
    }

    @Test
    fun `backup folder name starts with nook and timestamp`() {
        val folderName = ExportHelper.generateBackupFolderName(Date(1733591936000L))
        assertTrue(folderName.startsWith("nook_"))
        assertFalse(folderName.contains(":"))
    }

    @Test
    fun `legacy json import converts base64 cover and note images into local files`() = runTest {
        val dataUri = createValidPngBase64DataUri()
        val legacyJson = """
            {
              "app": "Nook",
              "version": 1,
              "books": [
                {
                  "openLibraryId": "legacy_1",
                  "title": "Legacy Book",
                  "author": "Author A",
                  "totalPages": 200,
                  "pagesRead": 50,
                  "status": "DNF",
                  "rating": 4,
                  "coverImageUrl": "$dataUri",
                  "entries": [
                    {
                      "content": "Photo note",
                      "type": "Note",
                      "timestamp": 1700000000000,
                      "image": "$dataUri"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = ExportHelper.parseBackupJson(legacyJson)
        assertEquals(1, parsed.size)
        assertEquals(Book.STATUS_DNF, parsed[0].book.status)
        assertEquals(4f, parsed[0].book.rating, 0.01f)

        val resolved = ExportHelper.resolveImportedBackupImages(context, parsed)
        val coverPath = resolved[0].book.coverImageUrl
        val noteImagePath = resolved[0].entries[0].imagePaths.first()

        assertTrue(File(coverPath).exists())
        assertTrue(ImageStorageHelper.isInsideNookImagesDir(context, coverPath))
        assertTrue(File(noteImagePath).exists())
        assertTrue(ImageStorageHelper.isInsideNookImagesDir(context, noteImagePath))
    }

    @Test
    fun `prepareFolderBackupPayload collects cover and note images directly into backup folder`() = runTest {
        val dataUri = createValidPngBase64DataUri()
        val coverPath = ImageStorageHelper.saveBase64ToFolder(context, dataUri, isCover = true)!!
        val notePath = ImageStorageHelper.saveBase64ToFolder(context, dataUri, isCover = false)!!

        val book = Book(
            id = 7L,
            openLibraryId = "b7",
            title = "Backed Up Book",
            author = "Writer",
            totalPages = 150,
            pagesRead = 150,
            status = Book.STATUS_FINISHED,
            coverImageUrl = coverPath,
            rating = 5f
        )
        val entry = LogEntry(
            id = 9L,
            bookId = 7L,
            content = "Great ending",
            type = LogEntry.TYPE_REVIEW,
            imagePaths = listOf(notePath)
        )

        val payload = ExportHelper.prepareFolderBackupPayload(context, listOf(book), listOf(entry))
        assertEquals(2, payload.imageAssets.size)
        assertTrue(payload.imageAssets.all { !it.relativePath.contains("/") && it.sourceFile.exists() })

        val reparsed = ExportHelper.parseBackupJson(payload.jsonContent)
        assertEquals(1, reparsed.size)
        assertEquals(5f, reparsed[0].book.rating, 0.01f)
        assertTrue(reparsed[0].book.coverImageUrl.startsWith("cover_7_"))
        assertTrue(reparsed[0].entries[0].imagePaths[0].startsWith("note_9_0_"))
    }

    @Test
    fun `log entry persists pdfPaths and backup payload includes and restores PDFs`() = runTest {
        val samplePdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF".toByteArray(Charsets.UTF_8)
        val savedPdfPath = com.example.data.local.PdfStorageHelper.saveBytesToFolder(
            context = context,
            bytes = samplePdfBytes,
            preferredFileName = "ReadingNotes.pdf"
        )!!
        assertTrue(File(savedPdfPath).exists())
        assertTrue(com.example.data.local.PdfStorageHelper.isInsideNookPdfsDir(context, savedPdfPath))
        assertEquals("ReadingNotes.pdf", com.example.data.local.PdfStorageHelper.getDisplayName(savedPdfPath))

        val bookId = db.bookDao().insertBook(
            Book(
                openLibraryId = "custom_pdf_book",
                title = "The Odyssey",
                author = "Homer",
                totalPages = 400
            )
        )
        val entry = LogEntry(
            bookId = bookId,
            content = "Study guide attached",
            type = LogEntry.TYPE_NOTE,
            pdfPaths = listOf(savedPdfPath)
        )
        val entryId = db.logEntryDao().insertEntry(entry)

        val storedEntries = db.logEntryDao().getAllEntriesOnce()
        assertEquals(1, storedEntries.size)
        assertEquals(listOf(savedPdfPath), storedEntries.first().pdfPaths)

        val book = db.bookDao().getBookByIdOnce(bookId)!!
        val payload = ExportHelper.prepareFolderBackupPayload(
            context = context,
            books = listOf(book),
            entries = listOf(storedEntries.first().copy(id = entryId))
        )
        assertEquals(1, payload.imageAssets.size)
        val pdfAsset = payload.imageAssets.first()
        assertTrue(pdfAsset.isPdf)
        assertEquals("application/pdf", pdfAsset.mimeType)
        assertTrue(pdfAsset.fileName.startsWith("pdf_${entryId}_0_"))

        // Simulate restore from a backup folder URI map pointing to the exported PDF file
        val parsedBackup = ExportHelper.parseBackupJson(payload.jsonContent)
        assertEquals(1, parsedBackup.size)
        assertEquals(listOf(pdfAsset.fileName), parsedBackup[0].entries[0].pdfPaths)

        val restored = ExportHelper.resolveImportedBackupImages(
            context = context,
            parsedBooks = parsedBackup,
            backupImageUris = mapOf(pdfAsset.fileName to android.net.Uri.fromFile(pdfAsset.sourceFile))
        )
        val restoredPdfPath = restored[0].entries[0].pdfPaths.first()
        assertTrue(File(restoredPdfPath).exists())
        assertTrue(com.example.data.local.PdfStorageHelper.isInsideNookPdfsDir(context, restoredPdfPath))
        assertEquals("ReadingNotes.pdf", com.example.data.local.PdfStorageHelper.getDisplayName(restoredPdfPath))
    }
}
