package com.librilux.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.librilux.app.data.local.dao.BookDao
import com.librilux.app.data.local.dao.ReaderDataDao
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.IgnoredFileEntity
import com.librilux.app.data.parser.BookMetadataParser
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.RemoveBookOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

/**
 * Manages all book file operations strictly inside the user's designated Library Directory.
 *
 * Architectural Invariant:
 * - Books and covers are NEVER stored in app-private storage (`filesDir` / `cacheDir`).
 * - Syncing scans the user's chosen directory recursively.
 * - Importing external files or OPDS downloads copies them into `<LibraryRoot>/<Author>/<Title>/`
 *   and stores `cover.jpg` alongside the book.
 */
class LibraryStorageManager(
    private val context: Context,
    private val bookDao: BookDao,
    private val readerDataDao: ReaderDataDao
) {

    data class SyncResult(
        val scannedFiles: Int,
        val newlyAdded: Int,
        val updated: Int,
        val skippedIgnored: Int
    )

    /**
     * Recursively scans the user-selected SAF directory (`treeUri`) and syncs all discovered
     * books with the Room database.
     */
    suspend fun syncLibraryFolder(
        treeUri: Uri,
        includePreviouslyIgnored: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): SyncResult = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext SyncResult(0, 0, 0, 0)

        if (includePreviouslyIgnored) {
            bookDao.clearAllIgnoredFiles()
        }

        val ignoredUris = bookDao.getAllIgnoredUris().toHashSet()
        val existingBooksByUri = bookDao.getAllBooksOnce().associateBy { it.fileUri }

        val discoveredFiles = mutableListOf<DiscoveredFile>()
        onProgress("Scanning library directory...")
        collectBookFilesRecursively(
            rootDoc = rootDoc,
            currentDir = rootDoc,
            relativePrefix = "",
            outList = discoveredFiles
        )

        var addedCount = 0
        var updatedCount = 0
        var skippedIgnoredCount = 0

        for ((index, discovered) in discoveredFiles.withIndex()) {
            val uriStr = discovered.document.uri.toString()
            if (!includePreviouslyIgnored && ignoredUris.contains(uriStr)) {
                skippedIgnoredCount++
                continue
            }

            onProgress("Indexing [${index + 1}/${discoveredFiles.size}] ${discovered.fileName}")

            val existing = existingBooksByUri[uriStr]
            if (existing != null) {
                // Verify if cover needs linking or size changed
                if (existing.coverUri == null && discovered.siblingCoverDoc != null) {
                    bookDao.updateBook(existing.copy(coverUri = discovered.siblingCoverDoc.uri.toString()))
                    updatedCount++
                }
                continue
            }

            // Parse metadata & cover from the discovered book
            val metadata = BookMetadataParser.parseFromUri(
                contentResolver = context.contentResolver,
                uri = discovered.document.uri,
                format = discovered.format,
                fileName = discovered.fileName,
                relativePath = discovered.relativePath
            )

            val fileHash = computeSha256(discovered.document.uri)
            val fileSize = discovered.document.length()

            // Determine cover URI: reuse sibling cover.jpg if present, otherwise write coverBytes
            val coverUriStr = when {
                discovered.siblingCoverDoc != null -> discovered.siblingCoverDoc.uri.toString()
                metadata.coverBytes != null -> {
                    saveCoverInLibraryDirectory(
                        rootDoc = rootDoc,
                        parentDir = discovered.parentDir,
                        isRootLevel = discovered.parentDir.uri == rootDoc.uri,
                        fileHash = fileHash,
                        coverBytes = metadata.coverBytes
                    )
                }
                else -> null
            }

            val normKey = normalizeTitleAuthor(metadata.title, metadata.author)
            val archived = bookDao.findArchivedProgress(fileHash, normKey)

            val entity = BookEntity(
                title = metadata.title,
                author = metadata.author,
                seriesName = metadata.seriesName ?: archived?.seriesName,
                seriesIndex = metadata.seriesIndex ?: archived?.seriesIndex,
                releaseDate = metadata.releaseDate,
                addedAt = System.currentTimeMillis(),
                lastReadAt = archived?.lastReadAt,
                fileUri = uriStr,
                relativePath = discovered.relativePath,
                fileHash = fileHash,
                fileSize = fileSize,
                formatName = discovered.format.name,
                coverUri = coverUriStr,
                progressPercent = archived?.progressPercent ?: 0f,
                currentChapter = archived?.currentChapter ?: 0,
                currentOffset = archived?.currentOffset ?: 0,
                totalLocations = metadata.totalLocations.coerceAtLeast(1),
                isFinished = archived?.isFinished ?: false,
                isDrmProtected = metadata.isDrmProtected
            )

            bookDao.insertBook(entity)
            addedCount++
        }

        SyncResult(
            scannedFiles = discoveredFiles.size,
            newlyAdded = addedCount,
            updated = updatedCount,
            skippedIgnored = skippedIgnoredCount
        )
    }

    /**
     * Imports an external book file (picked via `ACTION_OPEN_DOCUMENT` or downloaded via OPDS)
     * by copying it into `<LibraryRoot>/<Author>/<Title>/<Filename>` inside the user's designated
     * Library Directory, saving `cover.jpg` alongside it, and indexing it in Room.
     */
    suspend fun copyImportBookToLibrary(
        libraryTreeUri: Uri,
        sourceUri: Uri,
        overrideFileName: String? = null
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, libraryTreeUri)
                ?: error("Library storage directory is not accessible. Please re-select your Library Folder.")

            val rawFileName = overrideFileName ?: queryDisplayName(sourceUri) ?: "imported_book.epub"
            val format = BookFormat.fromFileName(rawFileName)
                ?: error("Unsupported file format for '$rawFileName'. Supported: EPUB, MOBI, AZW, AZW3, PDF, TXT, HTML.")

            // 1. Parse metadata from source URI first so we know Author and Title for folder creation
            val metadata = BookMetadataParser.parseFromUri(
                contentResolver = context.contentResolver,
                uri = sourceUri,
                format = format,
                fileName = rawFileName,
                relativePath = ""
            )

            val authorFolderName = sanitizePathSegment(metadata.author.ifBlank { "Unknown Author" })
            val titleFolderName = sanitizePathSegment(metadata.title.ifBlank {
                rawFileName.substringBeforeLast('.')
            })
            val cleanFileName = sanitizeFileName(rawFileName, format.extension)

            // 2. Ensure <LibraryRoot>/<Author>/<Title> directory exists
            val authorDir = findOrCreateDirectory(rootDoc, authorFolderName)
                ?: error("Failed to create author folder '$authorFolderName' in library directory.")
            val bookDir = findOrCreateDirectory(authorDir, titleFolderName)
                ?: error("Failed to create book folder '$titleFolderName' in library directory.")

            // 3. Copy the book file into <LibraryRoot>/<Author>/<Title>/<cleanFileName>
            bookDir.findFile(cleanFileName)?.delete()
            val mimeType = format.mimeTypes.firstOrNull() ?: "application/octet-stream"
            val destDoc = bookDir.createFile(mimeType, cleanFileName)
                ?: error("Failed to create destination file '$cleanFileName' in library folder.")

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                context.contentResolver.openOutputStream(destDoc.uri, "w")?.use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                } ?: error("Cannot open output stream for destination file.")
            } ?: error("Cannot open source book file.")

            val fileHash = computeSha256(destDoc.uri)
            val fileSize = destDoc.length()

            // 4. Write cover.jpg inside <LibraryRoot>/<Author>/<Title>/cover.jpg if coverBytes exist
            val coverUriStr = metadata.coverBytes?.let { bytes ->
                saveCoverInLibraryDirectory(
                    rootDoc = rootDoc,
                    parentDir = bookDir,
                    isRootLevel = false,
                    fileHash = fileHash,
                    coverBytes = bytes
                )
            }

            val relativePath = "$authorFolderName/$titleFolderName/$cleanFileName"
            val destUriStr = destDoc.uri.toString()

            // Remove from ignored list if previously ignored
            bookDao.removeIgnoredFile(destUriStr)

            val normKey = normalizeTitleAuthor(metadata.title, metadata.author)
            val archived = bookDao.findArchivedProgress(fileHash, normKey)
            val existingByUri = bookDao.getBookByUri(destUriStr)

            val entity = BookEntity(
                id = existingByUri?.id ?: 0L,
                title = metadata.title,
                author = metadata.author,
                seriesName = metadata.seriesName ?: archived?.seriesName,
                seriesIndex = metadata.seriesIndex ?: archived?.seriesIndex,
                releaseDate = metadata.releaseDate,
                addedAt = existingByUri?.addedAt ?: System.currentTimeMillis(),
                lastReadAt = existingByUri?.lastReadAt ?: archived?.lastReadAt,
                fileUri = destUriStr,
                relativePath = relativePath,
                fileHash = fileHash,
                fileSize = fileSize,
                formatName = format.name,
                coverUri = coverUriStr,
                progressPercent = existingByUri?.progressPercent ?: archived?.progressPercent ?: 0f,
                currentChapter = existingByUri?.currentChapter ?: archived?.currentChapter ?: 0,
                currentOffset = existingByUri?.currentOffset ?: archived?.currentOffset ?: 0,
                totalLocations = metadata.totalLocations.coerceAtLeast(1),
                isFinished = existingByUri?.isFinished ?: archived?.isFinished ?: false,
                isDrmProtected = metadata.isDrmProtected
            )

            bookDao.insertBook(entity)
        }
    }

    /**
     * Removes a book from Librilux according to [RemoveBookOptions]:
     * 1. Optionally preserves reading progress, bookmarks, and highlights for future backups/re-imports.
     * 2. Either removes from the database only (adding the file URI to `ignored_files` so folder sync
     *    does not re-import it automatically) OR also deletes the physical book file from the
     *    user's Library Directory.
     */
    suspend fun removeBook(
        book: BookItem,
        options: RemoveBookOptions
    ) = withContext(Dispatchers.IO) {
        if (options.keepReadingProgressAndNotes) {
            bookDao.upsertArchivedProgress(
                ArchivedProgressEntity(
                    fileHash = book.fileHash,
                    normalizedTitleAuthor = normalizeTitleAuthor(book.title, book.author),
                    title = book.title,
                    author = book.author,
                    seriesName = book.seriesName,
                    seriesIndex = book.seriesIndex,
                    progressPercent = book.progressPercent,
                    currentChapter = book.currentChapter,
                    currentOffset = book.currentOffset,
                    isFinished = book.isFinished,
                    lastReadAt = book.lastReadAt
                )
            )
        } else {
            bookDao.deleteArchivedProgress(book.fileHash)
            readerDataDao.deleteBookmarksForBookHash(book.fileHash)
            readerDataDao.deleteHighlightsForBookHash(book.fileHash)
        }

        if (options.deleteFileFromStorage) {
            runCatching {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(book.fileUri))
                doc?.delete()
                if (!book.coverUri.isNullOrBlank()) {
                    DocumentFile.fromSingleUri(context, Uri.parse(book.coverUri))?.delete()
                }
            }
            bookDao.removeIgnoredFile(book.fileUri)
        } else {
            // Keep physical file on disk, mark as ignored so automatic folder sync skips it
            bookDao.insertIgnoredFile(
                IgnoredFileEntity(
                    fileUri = book.fileUri,
                    relativePath = book.relativePath
                )
            )
        }

        bookDao.deleteBookById(book.id)
    }

    private fun collectBookFilesRecursively(
        rootDoc: DocumentFile,
        currentDir: DocumentFile,
        relativePrefix: String,
        outList: MutableList<DiscoveredFile>
    ) {
        val children = currentDir.listFiles()
        // Check if currentDir has a cover.jpg / cover.png sibling
        val siblingCover = children.firstOrNull { child ->
            child.isFile && child.name?.lowercase() in listOf("cover.jpg", "cover.jpeg", "cover.png")
        }

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue // Skip .covers, .trash, hidden files

            val relPath = if (relativePrefix.isEmpty()) name else "$relativePrefix/$name"
            if (child.isDirectory) {
                collectBookFilesRecursively(rootDoc, child, relPath, outList)
            } else if (child.isFile) {
                val format = BookFormat.fromFileName(name)
                if (format != null) {
                    outList.add(
                        DiscoveredFile(
                            document = child,
                            parentDir = currentDir,
                            fileName = name,
                            relativePath = relPath,
                            format = format,
                            siblingCoverDoc = if (currentDir.uri != rootDoc.uri) siblingCover else null
                        )
                    )
                }
            }
        }
    }

    private fun saveCoverInLibraryDirectory(
        rootDoc: DocumentFile,
        parentDir: DocumentFile,
        isRootLevel: Boolean,
        fileHash: String,
        coverBytes: ByteArray
    ): String? {
        return runCatching {
            val targetDoc = if (!isRootLevel) {
                parentDir.findFile("cover.jpg")?.delete()
                parentDir.createFile("image/jpeg", "cover.jpg")
            } else {
                val coversDir = findOrCreateDirectory(rootDoc, ".covers") ?: return null
                val fileName = "${fileHash.take(16)}.jpg"
                coversDir.findFile(fileName)?.delete()
                coversDir.createFile("image/jpeg", fileName)
            } ?: return null

            context.contentResolver.openOutputStream(targetDoc.uri, "w")?.use { out ->
                out.write(coverBytes)
            }
            targetDoc.uri.toString()
        }.getOrNull()
    }

    private fun findOrCreateDirectory(parent: DocumentFile, dirName: String): DocumentFile? {
        val existing = parent.listFiles().firstOrNull {
            it.isDirectory && it.name.equals(dirName, ignoreCase = true)
        }
        return existing ?: parent.createDirectory(dirName)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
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
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun computeSha256(uri: Uri): String {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { stream: InputStream ->
                val buffer = ByteArray(16 * 1024)
                var totalRead = 0L
                val maxHashBytes = 4L * 1024L * 1024L // Hash first 4MB for fast sync on large PDFs
                while (totalRead < maxHashBytes) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    totalRead += read
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault(uri.toString().hashCode().toUInt().toString(16))
    }

    companion object {
        fun normalizeTitleAuthor(title: String, author: String): String {
            val normT = title.lowercase().replace(Regex("""[^a-z0-9]"""), "")
            val normA = author.lowercase().replace(Regex("""[^a-z0-9]"""), "")
            return "$normT::$normA"
        }

        fun sanitizePathSegment(raw: String): String {
            val cleaned = raw
                .replace(Regex("""[\\/:*?"<>|]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '.')
            return cleaned.take(64).ifEmpty { "Unknown" }
        }

        fun sanitizeFileName(raw: String, fallbackExt: String): String {
            val base = raw.substringBeforeLast('.')
            val ext = raw.substringAfterLast('.', fallbackExt).lowercase()
            return "${sanitizePathSegment(base)}.$ext"
        }
    }

    private data class DiscoveredFile(
        val document: DocumentFile,
        val parentDir: DocumentFile,
        val fileName: String,
        val relativePath: String,
        val format: BookFormat,
        val siblingCoverDoc: DocumentFile?
    )
}

