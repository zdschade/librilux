package com.librilux.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.dao.BookDao
import com.librilux.app.data.local.dao.ReaderDataDao
import com.librilux.app.data.local.dao.ReadingStatsDao
import com.librilux.app.data.local.dao.ShelfDao
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.IgnoredFileEntity
import com.librilux.app.data.local.entity.ShelfEntity
import com.librilux.app.data.parser.BookMetadataParser
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.RemoveBookOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Manages all book file operations strictly inside the user's designated Library Directory.
 *
 * Architectural Invariant:
 * - Books and covers are NEVER stored in app-private storage (`filesDir` / `cacheDir`).
 * - Syncing scans the user's chosen directory recursively.
 * - Extracted cover images are stored uniquely per book in `<LibraryRoot>/.covers/<fileHash>.jpg`
 *   so multiple books in the same folder never overwrite or share cover art.
 */
class LibraryStorageManager(
    private val context: Context,
    private val bookDao: BookDao,
    private val readerDataDao: ReaderDataDao,
    private val shelfDao: ShelfDao = LibriluxDatabase.getInstance(context).shelfDao(),
    private val readingStatsDao: ReadingStatsDao = LibriluxDatabase.getInstance(context).readingStatsDao()
) {
    private val json = Json { ignoreUnknownKeys = true }

    data class SyncResult(
        val scannedFiles: Int,
        val newlyAdded: Int,
        val updated: Int,
        val skippedIgnored: Int
    )

    /**
     * Recursively scans the user-selected SAF directory (`treeUri`) and syncs all discovered
     * books with the Room database. Also repairs any existing books that had shared `cover.jpg`
     * URIs or missing series metadata.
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
        onProgress("Scanning library folder...")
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

            onProgress("Indexing ${index + 1}/${discoveredFiles.size}: ${discovered.fileName}")

            val existing = existingBooksByUri[uriStr]
            if (existing != null) {
                // Check if existing book needs series heuristic repair or had a shared cover.jpg collision
                val hasSharedCoverCollision = existing.coverUri == null ||
                    existing.coverUri.lowercase().endsWith("cover.jpg") ||
                    existing.coverUri.lowercase().endsWith("cover.jpeg") ||
                    existing.coverUri.lowercase().endsWith("cover.png") ||
                    existing.coverUri.lowercase().endsWith("%2fcover.jpg")

                val titleSeries = SeriesHeuristics.extractFromTitle(existing.title)
                val needsSeriesRepair = existing.seriesName.isNullOrBlank() && !titleSeries.seriesName.isNullOrBlank()

                if (hasSharedCoverCollision || needsSeriesRepair) {
                    val metadata = BookMetadataParser.parseFromUri(
                        contentResolver = context.contentResolver,
                        uri = discovered.document.uri,
                        format = discovered.format,
                        fileName = discovered.fileName,
                        relativePath = discovered.relativePath
                    )
                    val newCoverUri = when {
                        metadata.coverBytes != null -> saveUniqueCover(
                            rootDoc = rootDoc,
                            fileHash = existing.fileHash,
                            coverBytes = metadata.coverBytes
                        )
                        discovered.soleBookSiblingCoverDoc != null -> discovered.soleBookSiblingCoverDoc.uri.toString()
                        else -> existing.coverUri
                    }
                    val updatedSeriesName = existing.seriesName?.takeIf { it.isNotBlank() }
                        ?: metadata.seriesName
                        ?: titleSeries.seriesName
                    val updatedSeriesIndex = existing.seriesIndex
                        ?: metadata.seriesIndex
                        ?: titleSeries.seriesIndex

                    bookDao.updateBook(
                        existing.copy(
                            coverUri = newCoverUri,
                            seriesName = updatedSeriesName,
                            seriesIndex = updatedSeriesIndex
                        )
                    )
                    CoverBitmapCache.clear()
                    updatedCount++
                }
                continue
            }

            // Parse metadata & cover from the newly discovered book
            val metadata = BookMetadataParser.parseFromUri(
                contentResolver = context.contentResolver,
                uri = discovered.document.uri,
                format = discovered.format,
                fileName = discovered.fileName,
                relativePath = discovered.relativePath
            )

            val fileHash = computeSha256(discovered.document.uri)
            val fileSize = discovered.document.length()

            // Always prioritize the book's own embedded cover saved to a unique hash-based file
            val coverUriStr = when {
                metadata.coverBytes != null -> {
                    saveUniqueCover(
                        rootDoc = rootDoc,
                        fileHash = fileHash,
                        coverBytes = metadata.coverBytes
                    )
                }
                discovered.soleBookSiblingCoverDoc != null -> discovered.soleBookSiblingCoverDoc.uri.toString()
                else -> null
            }

            val normKey = normalizeTitleAuthor(metadata.title, metadata.author)
            val archived = bookDao.findArchivedProgress(fileHash, normKey)

            val entity = BookEntity(
                title = metadata.title,
                author = metadata.author,
                seriesName = metadata.seriesName ?: archived?.seriesName,
                seriesIndex = metadata.seriesIndex ?: archived?.seriesIndex,
                releaseDate = metadata.releaseDate ?: archived?.releaseDate,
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
                isDrmProtected = metadata.isDrmProtected,
                externalIdsJson = archived?.externalIdsJson
            )

            val insertedId = bookDao.insertBook(entity)
            if (archived != null) {
                applyArchivedRelationsAndRemapHash(
                    bookId = insertedId,
                    newFileHash = fileHash,
                    bookTitle = entity.title,
                    bookAuthor = entity.author,
                    archived = archived
                )
            }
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
     * Library Directory, saving its unique cover in `<LibraryRoot>/.covers/`, and indexing it in Room.
     */
    suspend fun copyImportBookToLibrary(
        libraryTreeUri: Uri,
        sourceUri: Uri,
        overrideFileName: String? = null
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, libraryTreeUri)
                ?: error("Library folder is not accessible. Please re-select your Library Folder.")

            val rawFileName = overrideFileName ?: queryDisplayName(sourceUri) ?: "imported_book.epub"
            val format = BookFormat.fromFileName(rawFileName)
                ?: error("Unsupported file format for '$rawFileName'.")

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

            val authorDir = findOrCreateDirectory(rootDoc, authorFolderName)
                ?: error("Failed to create author folder '$authorFolderName'.")
            val bookDir = findOrCreateDirectory(authorDir, titleFolderName)
                ?: error("Failed to create book folder '$titleFolderName'.")

            bookDir.findFile(cleanFileName)?.delete()
            val mimeType = format.mimeTypes.firstOrNull() ?: "application/octet-stream"
            val destDoc = bookDir.createFile(mimeType, cleanFileName)
                ?: error("Failed to create destination file '$cleanFileName'.")

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                context.contentResolver.openOutputStream(destDoc.uri, "w")?.use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                } ?: error("Cannot open output stream for destination file.")
            } ?: error("Cannot open source book file.")

            val fileHash = computeSha256(destDoc.uri)
            val fileSize = destDoc.length()

            val coverUriStr = metadata.coverBytes?.let { bytes ->
                saveUniqueCover(
                    rootDoc = rootDoc,
                    fileHash = fileHash,
                    coverBytes = bytes
                )
            }

            val relativePath = "$authorFolderName/$titleFolderName/$cleanFileName"
            val destUriStr = destDoc.uri.toString()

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
                releaseDate = metadata.releaseDate ?: archived?.releaseDate,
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
                isDrmProtected = metadata.isDrmProtected,
                externalIdsJson = existingByUri?.externalIdsJson ?: archived?.externalIdsJson
            )

            val insertedId = bookDao.insertBook(entity)
            if (archived != null) {
                applyArchivedRelationsAndRemapHash(
                    bookId = insertedId,
                    newFileHash = fileHash,
                    bookTitle = entity.title,
                    bookAuthor = entity.author,
                    archived = archived
                )
            }
            insertedId
        }
    }

    /**
     * Streams a book downloaded from an OPDS catalog directly into `<LibraryRoot>/<Author>/<Title>/<FileName>`
     * inside the user's SAF Library Directory (never touching app-private storage), extracts or saves
     * its unique cover in `<LibraryRoot>/.covers/<fileHash>.jpg`, and indexes it in Room.
     */
    suspend fun saveDownloadedOpdsBookToLibrary(
        libraryTreeUri: Uri,
        bookInputStream: java.io.InputStream,
        format: BookFormat,
        opdsTitle: String,
        opdsAuthor: String,
        opdsSeriesName: String? = null,
        opdsSeriesIndex: Double? = null,
        opdsReleaseDate: String? = null,
        fallbackCoverBytes: ByteArray? = null,
        onBytesCopied: ((Long) -> Unit)? = null
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, libraryTreeUri)
                ?: error("Library folder is not accessible. Please select your Library Folder in Settings.")

            val prelimAuthor = sanitizePathSegment(opdsAuthor.ifBlank { "Unknown Author" })
            val prelimTitle = sanitizePathSegment(opdsTitle.ifBlank { "Downloaded Book" })
            val cleanFileName = sanitizeFileName("$prelimTitle.${format.extension}", format.extension)

            val authorDir = findOrCreateDirectory(rootDoc, prelimAuthor)
                ?: error("Failed to create author folder '$prelimAuthor'.")
            val bookDir = findOrCreateDirectory(authorDir, prelimTitle)
                ?: error("Failed to create book folder '$prelimTitle'.")

            bookDir.findFile(cleanFileName)?.delete()
            val mimeType = format.mimeTypes.firstOrNull() ?: "application/octet-stream"
            val destDoc = bookDir.createFile(mimeType, cleanFileName)
                ?: error("Failed to create destination file '$cleanFileName'.")

            var totalBytes = 0L
            context.contentResolver.openOutputStream(destDoc.uri, "w")?.use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = bookInputStream.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    totalBytes += read
                    onBytesCopied?.invoke(totalBytes)
                }
                output.flush()
            } ?: error("Cannot open output stream in Library Folder.")

            if (totalBytes <= 0L) {
                runCatching { destDoc.delete() }
                error("Downloaded book stream was empty.")
            }

            val parsedMeta = runCatching {
                BookMetadataParser.parseFromUri(
                    contentResolver = context.contentResolver,
                    uri = destDoc.uri,
                    format = format,
                    fileName = cleanFileName,
                    relativePath = "$prelimAuthor/$prelimTitle/$cleanFileName"
                )
            }.getOrNull()

            val finalTitle = parsedMeta?.title?.takeIf {
                it.isNotBlank() && !it.equals(cleanFileName.substringBeforeLast('.'), ignoreCase = true)
            } ?: opdsTitle.ifBlank { parsedMeta?.title ?: "Untitled Book" }

            val finalAuthor = parsedMeta?.author?.takeIf {
                it.isNotBlank() && !it.equals("Unknown Author", ignoreCase = true)
            } ?: opdsAuthor.ifBlank { parsedMeta?.author ?: "Unknown Author" }

            val finalSeriesName = parsedMeta?.seriesName?.takeIf { it.isNotBlank() } ?: opdsSeriesName
            val finalSeriesIndex = parsedMeta?.seriesIndex ?: opdsSeriesIndex
            val finalReleaseDate = parsedMeta?.releaseDate?.takeIf { it.isNotBlank() } ?: opdsReleaseDate

            val fileHash = computeSha256(destDoc.uri)
            val fileSize = destDoc.length().takeIf { it > 0L } ?: totalBytes

            val coverBytesToSave = parsedMeta?.coverBytes ?: fallbackCoverBytes
            val coverUriStr = coverBytesToSave?.let { bytes ->
                saveUniqueCover(
                    rootDoc = rootDoc,
                    fileHash = fileHash,
                    coverBytes = bytes
                )
            }

            val relativePath = "$prelimAuthor/$prelimTitle/$cleanFileName"
            val destUriStr = destDoc.uri.toString()

            bookDao.removeIgnoredFile(destUriStr)

            val normKey = normalizeTitleAuthor(finalTitle, finalAuthor)
            val archived = bookDao.findArchivedProgress(fileHash, normKey)
            val existingByUri = bookDao.getBookByUri(destUriStr)

            val entity = BookEntity(
                id = existingByUri?.id ?: 0L,
                title = finalTitle,
                author = finalAuthor,
                seriesName = finalSeriesName ?: archived?.seriesName,
                seriesIndex = finalSeriesIndex ?: archived?.seriesIndex,
                releaseDate = finalReleaseDate ?: archived?.releaseDate,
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
                totalLocations = (parsedMeta?.totalLocations ?: 1).coerceAtLeast(1),
                isFinished = existingByUri?.isFinished ?: archived?.isFinished ?: false,
                isDrmProtected = parsedMeta?.isDrmProtected ?: false,
                externalIdsJson = existingByUri?.externalIdsJson ?: archived?.externalIdsJson
            )

            val insertedId = bookDao.insertBook(entity)
            if (archived != null) {
                applyArchivedRelationsAndRemapHash(
                    bookId = insertedId,
                    newFileHash = fileHash,
                    bookTitle = entity.title,
                    bookAuthor = entity.author,
                    archived = archived
                )
            }
            insertedId
        }
    }

    suspend fun removeBook(
        book: BookItem,
        options: RemoveBookOptions
    ) = withContext(Dispatchers.IO) {
        if (options.keepReadingProgressAndNotes) {
            val dbBook = bookDao.getBookWithShelvesById(book.id)
            val shelfNames = dbBook?.shelves?.map { it.name }?.ifEmpty { null }
                ?: book.shelves.map { it.name }.ifEmpty { null }
            bookDao.upsertArchivedProgress(
                ArchivedProgressEntity(
                    fileHash = book.fileHash,
                    normalizedTitleAuthor = normalizeTitleAuthor(book.title, book.author),
                    title = book.title,
                    author = book.author,
                    seriesName = book.seriesName,
                    seriesIndex = book.seriesIndex,
                    releaseDate = book.releaseDate,
                    externalIdsJson = dbBook?.book?.externalIdsJson,
                    shelfNamesJson = shelfNames?.let { json.encodeToString(it) },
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
            bookDao.insertIgnoredFile(
                IgnoredFileEntity(
                    fileUri = book.fileUri,
                    relativePath = book.relativePath
                )
            )
        }

        bookDao.deleteBookById(book.id)
    }

    /**
     * Restores archived shelf assignments for a newly synced/imported book and remaps any
     * bookmarks, highlights, reading stats, and completions if the book matched by Title+Author
     * under a different SHA-256 hash.
     */
    private suspend fun applyArchivedRelationsAndRemapHash(
        bookId: Long,
        newFileHash: String,
        bookTitle: String,
        bookAuthor: String,
        archived: ArchivedProgressEntity
    ) {
        val rawShelves = archived.shelfNamesJson
        if (!rawShelves.isNullOrBlank()) {
            val shelfNames = runCatching { json.decodeFromString<List<String>>(rawShelves) }.getOrDefault(emptyList())
            if (shelfNames.isNotEmpty()) {
                val existingByName = shelfDao.getAllShelvesOnce().associateBy(
                    keySelector = { it.name.trim().lowercase(Locale.ROOT) },
                    valueTransform = { it.id }
                ).toMutableMap()
                for (name in shelfNames) {
                    val clean = name.trim()
                    if (clean.isEmpty()) continue
                    val key = clean.lowercase(Locale.ROOT)
                    val shelfId = existingByName[key] ?: run {
                        val inserted = shelfDao.insertShelf(ShelfEntity(name = clean))
                        if (inserted > 0L) {
                            existingByName[key] = inserted
                            inserted
                        } else {
                            shelfDao.getAllShelvesOnce()
                                .firstOrNull { it.name.trim().lowercase(Locale.ROOT) == key }?.id
                        }
                    }
                    if (shelfId != null && shelfId > 0L) {
                        shelfDao.assignBookToShelf(BookShelfCrossRef(bookId = bookId, shelfId = shelfId))
                    }
                }
            }
        }

        if (archived.fileHash.isNotBlank() && archived.fileHash != newFileHash) {
            readerDataDao.remapBookHashForBookmarks(archived.fileHash, newFileHash, bookId)
            readerDataDao.remapBookHashForHighlights(archived.fileHash, newFileHash, bookId)
            readingStatsDao.remapBookHash(
                oldHash = archived.fileHash,
                newHash = newFileHash,
                bookTitle = bookTitle,
                bookAuthor = bookAuthor
            )
        }
    }

    private fun collectBookFilesRecursively(
        rootDoc: DocumentFile,
        currentDir: DocumentFile,
        relativePrefix: String,
        outList: MutableList<DiscoveredFile>
    ) {
        val children = currentDir.listFiles()

        val bookFilesInCurrentDir = children.filter { child ->
            child.isFile && child.name?.let { !it.startsWith(".") && BookFormat.fromFileName(it) != null } == true
        }

        // Only allow a folder's cover.jpg as fallback if there is strictly 1 book in this subfolder
        val soleBookSiblingCover = if (currentDir.uri != rootDoc.uri && bookFilesInCurrentDir.size == 1) {
            children.firstOrNull { child ->
                child.isFile && child.name?.lowercase() in listOf("cover.jpg", "cover.jpeg", "cover.png")
            }
        } else {
            null
        }

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue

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
                            soleBookSiblingCoverDoc = soleBookSiblingCover
                        )
                    )
                }
            }
        }
    }

    /**
     * Saves the book's cover image to `<LibraryRoot>/.covers/<fileHash>.jpg` so every book
     * has its own collision-free cover file inside the user's Library Directory.
     */
    private fun saveUniqueCover(
        rootDoc: DocumentFile,
        fileHash: String,
        coverBytes: ByteArray
    ): String? {
        return runCatching {
            val coversDir = findOrCreateDirectory(rootDoc, ".covers") ?: return null
            val fileName = "${fileHash.take(24)}.jpg"
            coversDir.findFile(fileName)?.delete()
            val targetDoc = coversDir.createFile("image/jpeg", fileName) ?: return null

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
                val maxHashBytes = 4L * 1024L * 1024L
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
        val soleBookSiblingCoverDoc: DocumentFile?
    )
}
