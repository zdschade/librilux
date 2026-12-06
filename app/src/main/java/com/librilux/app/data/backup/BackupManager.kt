package com.librilux.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.librilux.app.BuildConfig
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import com.librilux.app.data.local.entity.ShelfEntity
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Handles exporting and importing `.librilux.json` reading-data backups, as well as
 * writing and pruning scheduled automatic backups in a user-selected SAF directory.
 */
class BackupManager(
    private val context: Context,
    private val database: LibriluxDatabase = LibriluxDatabase.getInstance(context),
    private val preferences: AppPreferences = AppPreferences(context)
) {
    private val bookDao = database.bookDao()
    private val shelfDao = database.shelfDao()
    private val readerDataDao = database.readerDataDao()
    private val readingStatsDao = database.readingStatsDao()

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Collects all current reading data, shelves, bookmarks, highlights, archived progress,
     * and app/reader settings into a [LibriluxBackupPayload].
     */
    suspend fun buildBackupPayload(): LibriluxBackupPayload = withContext(Dispatchers.IO) {
        val booksWithShelves = bookDao.getAllBooksWithShelvesOnce()
        val allShelves = shelfDao.getAllShelvesOnce()
        val allBookmarks = readerDataDao.getAllBookmarksOnce()
        val allHighlights = readerDataDao.getAllHighlightsOnce()
        val allArchived = bookDao.getAllArchivedProgressOnce()
        val allStatsBuckets = readingStatsDao.getAllBucketsOnce()
        val allBookCompletions = readingStatsDao.getAllCompletionsOnce()

        val prefsRecord = BackupPreferencesRecord(
            isDarkMode = preferences.isDarkMode.value,
            viewModeName = preferences.viewMode.value.name,
            sortFieldName = preferences.sortField.value.name,
            sortOrderName = preferences.sortOrder.value.name,
            groupBySeries = preferences.groupBySeries.value,
            reopenLastBookOnStartup = preferences.reopenLastBookOnStartup.value,
            readerSettings = preferences.readerSettings.value
        )

        val shelfRecords = allShelves.map { shelf ->
            BackupShelfRecord(
                name = shelf.name,
                createdAt = shelf.createdAt
            )
        }

        val bookRecords = booksWithShelves.map { bws ->
            val b = bws.book
            BackupBookRecord(
                fileHash = b.fileHash,
                title = b.title,
                author = b.author,
                seriesName = b.seriesName,
                seriesIndex = b.seriesIndex,
                releaseDate = b.releaseDate,
                relativePath = b.relativePath,
                formatName = b.formatName,
                progressPercent = b.progressPercent,
                currentChapter = b.currentChapter,
                currentOffset = b.currentOffset,
                totalLocations = b.totalLocations,
                isFinished = b.isFinished,
                addedAt = b.addedAt,
                lastReadAt = b.lastReadAt,
                shelfNames = bws.shelves.map { it.name }
            )
        }

        val archivedRecords = allArchived.map { arch ->
            BackupArchivedProgressRecord(
                fileHash = arch.fileHash,
                normalizedTitleAuthor = arch.normalizedTitleAuthor,
                title = arch.title,
                author = arch.author,
                seriesName = arch.seriesName,
                seriesIndex = arch.seriesIndex,
                progressPercent = arch.progressPercent,
                currentChapter = arch.currentChapter,
                currentOffset = arch.currentOffset,
                isFinished = arch.isFinished,
                lastReadAt = arch.lastReadAt,
                updatedAt = arch.updatedAt
            )
        }

        val bookmarkRecords = allBookmarks.map { bm ->
            BackupBookmarkRecord(
                bookHash = bm.bookHash,
                bookTitle = bm.bookTitle,
                bookAuthor = bm.bookAuthor,
                chapterIndex = bm.chapterIndex,
                chapterTitle = bm.chapterTitle,
                textOffset = bm.textOffset,
                progressPercent = bm.progressPercent,
                snippet = bm.snippet,
                note = bm.note,
                createdAt = bm.createdAt
            )
        }

        val highlightRecords = allHighlights.map { hl ->
            BackupHighlightRecord(
                bookHash = hl.bookHash,
                bookTitle = hl.bookTitle,
                bookAuthor = hl.bookAuthor,
                chapterIndex = hl.chapterIndex,
                startOffset = hl.startOffset,
                endOffset = hl.endOffset,
                selectedText = hl.selectedText,
                note = hl.note,
                colorHex = hl.colorHex,
                createdAt = hl.createdAt
            )
        }

        val statsBucketRecords = allStatsBuckets.map { bucket ->
            BackupReadingStatsBucket(
                dateIso = bucket.dateIso,
                dateEpochDay = bucket.dateEpochDay,
                hourOfDay = bucket.hourOfDay,
                bookHash = bucket.bookHash,
                bookTitle = bucket.bookTitle,
                bookAuthor = bucket.bookAuthor,
                readingTimeMs = bucket.readingTimeMs,
                pagesRead = bucket.pagesRead,
                wordsRead = bucket.wordsRead,
                wordsHighlighted = bucket.wordsHighlighted,
                updatedAt = bucket.updatedAt
            )
        }

        val completionRecords = allBookCompletions.map { c ->
            BackupBookCompletionRecord(
                bookHash = c.bookHash,
                bookTitle = c.bookTitle,
                bookAuthor = c.bookAuthor,
                completedAt = c.completedAt,
                completedDateIso = c.completedDateIso,
                completedEpochDay = c.completedEpochDay,
                completedHour = c.completedHour,
                totalReadingTimeMs = c.totalReadingTimeMs,
                source = c.source,
                updatedAt = c.updatedAt
            )
        }

        LibriluxBackupPayload(
            schemaVersion = 2,
            appVersion = BuildConfig.VERSION_NAME,
            exportedAt = System.currentTimeMillis(),
            preferences = prefsRecord,
            shelves = shelfRecords,
            books = bookRecords,
            archivedProgress = archivedRecords,
            bookmarks = bookmarkRecords,
            highlights = highlightRecords,
            readingStatsBuckets = statsBucketRecords,
            bookCompletions = completionRecords
        )
    }

    /**
     * Exports a `.librilux.json` backup file directly to the given document [targetUri].
     */
    suspend fun exportBackupToUri(targetUri: Uri): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildBackupPayload()
            val encoded = json.encodeToString(payload)

            context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                out.write(encoded.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open output stream for backup file.")

            val fileName = DocumentFile.fromSingleUri(context, targetUri)?.name
                ?: defaultBackupFileName(isAutoBackup = false)

            val result = BackupExportResult(
                fileName = fileName,
                bookCount = payload.books.size,
                shelfCount = payload.shelves.size,
                bookmarkCount = payload.bookmarks.size,
                highlightCount = payload.highlights.size,
                statsBucketCount = payload.readingStatsBuckets.size,
                bookCompletionCount = payload.bookCompletions.size
            )
            preferences.recordBackupSuccess(
                timestampMs = payload.exportedAt,
                summary = "Exported ${result.bookCount} books, ${result.bookmarkCount} bookmarks, ${result.highlightCount} highlights, ${result.statsBucketCount} stat buckets"
            )
            result
        }
    }

    /**
     * Writes a timestamped `.librilux.json` backup file into a SAF directory [directoryTreeUri]
     * and prunes older auto-backup files beyond [maxRetainedFiles].
     */
    suspend fun exportBackupToDirectory(
        directoryTreeUri: Uri,
        isScheduledAutoBackup: Boolean,
        maxRetainedFiles: Int = preferences.backupMaxRetainedFiles.value
    ): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDir = DocumentFile.fromTreeUri(context, directoryTreeUri)
                ?: error("Cannot access selected backup folder.")
            if (!rootDir.canWrite()) {
                error("Selected backup folder is not writable.")
            }

            val payload = buildBackupPayload()
            val encoded = json.encodeToString(payload)
            val fileName = defaultBackupFileName(isAutoBackup = isScheduledAutoBackup)

            val createdFile = rootDir.createFile("application/json", fileName)
                ?: error("Failed to create $fileName in backup folder.")

            context.contentResolver.openOutputStream(createdFile.uri, "wt")?.use { out ->
                out.write(encoded.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Failed to write backup contents.")

            // Prune older auto-backup files in this directory so storage stays clean
            pruneOldBackupsInDirectory(rootDir, maxRetainedFiles.coerceAtLeast(1))

            val actualName = createdFile.name ?: fileName
            val prefix = if (isScheduledAutoBackup) "Auto-backup saved" else "Folder backup saved"
            preferences.recordBackupSuccess(
                timestampMs = payload.exportedAt,
                summary = "$prefix: $actualName (${payload.books.size} books)"
            )

            BackupExportResult(
                fileName = actualName,
                bookCount = payload.books.size,
                shelfCount = payload.shelves.size,
                bookmarkCount = payload.bookmarks.size,
                highlightCount = payload.highlights.size,
                statsBucketCount = payload.readingStatsBuckets.size,
                bookCompletionCount = payload.bookCompletions.size
            )
        }
    }

    private fun pruneOldBackupsInDirectory(rootDir: DocumentFile, maxRetained: Int) {
        runCatching {
            val backupFiles = rootDir.listFiles().filter { file ->
                val name = file.name?.lowercase() ?: ""
                file.isFile &&
                    (name.startsWith("librilux_auto_backup_") || name.startsWith("librilux_backup_")) &&
                    name.endsWith(".json")
            }.sortedByDescending { it.lastModified() }

            if (backupFiles.size > maxRetained) {
                backupFiles.drop(maxRetained).forEach { oldFile ->
                    runCatching { oldFile.delete() }
                }
            }
        }
    }

    /**
     * Imports reading data from the newest `.librilux.json` file located inside [directoryTreeUri].
     */
    suspend fun importLatestFromBackupDirectory(
        directoryTreeUri: Uri,
        mode: BackupImportMode,
        restoreAppSettings: Boolean
    ): Result<BackupImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDir = DocumentFile.fromTreeUri(context, directoryTreeUri)
                ?: error("Cannot access selected backup folder.")

            val newestBackup = rootDir.listFiles()
                .filter { file ->
                    val name = file.name?.lowercase() ?: ""
                    file.isFile && name.endsWith(".json") && name.contains("librilux")
                }
                .maxByOrNull { it.lastModified() }
                ?: error("No Librilux backup (.librilux.json) files found in the backup folder.")

            importBackupFromUri(
                sourceUri = newestBackup.uri,
                mode = mode,
                restoreAppSettings = restoreAppSettings
            ).getOrThrow()
        }
    }

    /**
     * Imports a `.librilux.json` backup file from [sourceUri], matching books by SHA-256 `fileHash`
     * with fallback to normalized `title + author`.
     */
    suspend fun importBackupFromUri(
        sourceUri: Uri,
        mode: BackupImportMode,
        restoreAppSettings: Boolean
    ): Result<BackupImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val rawJson = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: error("Unable to read selected backup file.")

            val payload = json.decodeFromString<LibriluxBackupPayload>(rawJson)
            applyBackupPayload(payload, mode, restoreAppSettings)
        }
    }

    internal suspend fun applyBackupPayload(
        payload: LibriluxBackupPayload,
        mode: BackupImportMode,
        restoreAppSettings: Boolean
    ): BackupImportResult {
        // 1. Restore Custom Shelves & build name -> shelfId lookup map
        val existingShelves = shelfDao.getAllShelvesOnce().toMutableList()
        val shelfNameToId = existingShelves.associateBy(
            keySelector = { it.name.trim().lowercase(Locale.ROOT) },
            valueTransform = { it.id }
        ).toMutableMap()

        var shelvesRestored = 0
        for (shelfRecord in payload.shelves) {
            val cleanName = shelfRecord.name.trim()
            if (cleanName.isEmpty()) continue
            val key = cleanName.lowercase(Locale.ROOT)
            if (!shelfNameToId.containsKey(key)) {
                val insertedId = shelfDao.insertShelf(
                    ShelfEntity(name = cleanName, createdAt = shelfRecord.createdAt)
                )
                if (insertedId > 0) {
                    shelfNameToId[key] = insertedId
                    shelvesRestored++
                }
            }
        }

        // Also ensure any shelf names referenced directly on book records exist
        for (bookRecord in payload.books) {
            for (shelfName in bookRecord.shelfNames) {
                val cleanName = shelfName.trim()
                if (cleanName.isEmpty()) continue
                val key = cleanName.lowercase(Locale.ROOT)
                if (!shelfNameToId.containsKey(key)) {
                    val insertedId = shelfDao.insertShelf(ShelfEntity(name = cleanName))
                    if (insertedId > 0) {
                        shelfNameToId[key] = insertedId
                        shelvesRestored++
                    }
                }
            }
        }

        // 2. Match Books by fileHash first, then fallback to normalized title + author
        val localBooks = bookDao.getAllBooksOnce()
        val localByHash = localBooks.associateBy { it.fileHash }
        val localByTitleAuthor = localBooks.associateBy { normalizeTitleAuthor(it.title, it.author) }

        // Map from backup bookHash -> matched local BookEntity (so bookmarks/highlights remap even if hash differed)
        val backupHashToMatchedLocalBook = mutableMapOf<String, BookEntity>()
        var matchedBooksCount = 0
        var archivedBooksCount = 0

        for (backupBook in payload.books) {
            val normKey = normalizeTitleAuthor(backupBook.title, backupBook.author)
            val matchedLocal = localByHash[backupBook.fileHash] ?: localByTitleAuthor[normKey]

            if (matchedLocal != null) {
                backupHashToMatchedLocalBook[backupBook.fileHash] = matchedLocal
                matchedBooksCount++

                val shouldApplyBackupProgress = when (mode) {
                    BackupImportMode.OVERWRITE -> true
                    BackupImportMode.SMART_MERGE -> {
                        val backupReadAt = backupBook.lastReadAt ?: 0L
                        val localReadAt = matchedLocal.lastReadAt ?: 0L
                        when {
                            backupBook.progressPercent > matchedLocal.progressPercent + 0.1f -> true
                            backupReadAt > localReadAt && backupBook.progressPercent > 0f -> true
                            else -> false
                        }
                    }
                }

                val updatedEntity = matchedLocal.copy(
                    seriesName = matchedLocal.seriesName?.takeIf { it.isNotBlank() } ?: backupBook.seriesName,
                    seriesIndex = matchedLocal.seriesIndex ?: backupBook.seriesIndex,
                    releaseDate = matchedLocal.releaseDate?.takeIf { it.isNotBlank() } ?: backupBook.releaseDate,
                    progressPercent = if (shouldApplyBackupProgress) backupBook.progressPercent else matchedLocal.progressPercent,
                    currentChapter = if (shouldApplyBackupProgress) backupBook.currentChapter else matchedLocal.currentChapter,
                    currentOffset = if (shouldApplyBackupProgress) backupBook.currentOffset else matchedLocal.currentOffset,
                    isFinished = if (shouldApplyBackupProgress) backupBook.isFinished else (matchedLocal.isFinished || backupBook.isFinished),
                    lastReadAt = if (shouldApplyBackupProgress) {
                        maxOf(backupBook.lastReadAt ?: 0L, matchedLocal.lastReadAt ?: 0L).takeIf { it > 0L }
                    } else {
                        matchedLocal.lastReadAt
                    }
                )
                bookDao.updateBook(updatedEntity)

                // Restore shelf assignments for this book
                val targetShelfIds = backupBook.shelfNames.mapNotNull { name ->
                    shelfNameToId[name.trim().lowercase(Locale.ROOT)]
                }.toSet()

                if (mode == BackupImportMode.OVERWRITE) {
                    shelfDao.setShelvesForBook(matchedLocal.id, targetShelfIds)
                } else {
                    for (shelfId in targetShelfIds) {
                        shelfDao.assignBookToShelf(
                            BookShelfCrossRef(bookId = matchedLocal.id, shelfId = shelfId)
                        )
                    }
                }
            } else {
                // Book is not currently in the active library: save into archived_progress so if the user
                // later adds/syncs this book file, its reading progress is automatically restored!
                bookDao.upsertArchivedProgress(
                    ArchivedProgressEntity(
                        fileHash = backupBook.fileHash,
                        normalizedTitleAuthor = normKey,
                        title = backupBook.title,
                        author = backupBook.author,
                        seriesName = backupBook.seriesName,
                        seriesIndex = backupBook.seriesIndex,
                        progressPercent = backupBook.progressPercent,
                        currentChapter = backupBook.currentChapter,
                        currentOffset = backupBook.currentOffset,
                        isFinished = backupBook.isFinished,
                        lastReadAt = backupBook.lastReadAt
                    )
                )
                archivedBooksCount++
            }
        }

        // Also restore explicit archivedProgress entries from the backup
        for (arch in payload.archivedProgress) {
            val existingLocal = localByHash[arch.fileHash] ?: localByTitleAuthor[arch.normalizedTitleAuthor]
            if (existingLocal == null) {
                bookDao.upsertArchivedProgress(
                    ArchivedProgressEntity(
                        fileHash = arch.fileHash,
                        normalizedTitleAuthor = arch.normalizedTitleAuthor,
                        title = arch.title,
                        author = arch.author,
                        seriesName = arch.seriesName,
                        seriesIndex = arch.seriesIndex,
                        progressPercent = arch.progressPercent,
                        currentChapter = arch.currentChapter,
                        currentOffset = arch.currentOffset,
                        isFinished = arch.isFinished,
                        lastReadAt = arch.lastReadAt,
                        updatedAt = arch.updatedAt
                    )
                )
            }
        }

        // 3. Restore Bookmarks (deduplicated)
        val existingBookmarks = readerDataDao.getAllBookmarksOnce()
        var bookmarksRestored = 0

        for (bm in payload.bookmarks) {
            val matchedLocal = backupHashToMatchedLocalBook[bm.bookHash]
                ?: localByHash[bm.bookHash]
                ?: localByTitleAuthor[normalizeTitleAuthor(bm.bookTitle, bm.bookAuthor)]

            val targetHash = matchedLocal?.fileHash ?: bm.bookHash
            val targetBookId = matchedLocal?.id ?: 0L

            val alreadyExists = existingBookmarks.any { existing ->
                existing.bookHash == targetHash &&
                    existing.chapterIndex == bm.chapterIndex &&
                    abs(existing.textOffset - bm.textOffset) <= 1
            }

            if (!alreadyExists) {
                readerDataDao.insertBookmark(
                    BookmarkEntity(
                        bookId = targetBookId,
                        bookHash = targetHash,
                        bookTitle = matchedLocal?.title ?: bm.bookTitle,
                        bookAuthor = matchedLocal?.author ?: bm.bookAuthor,
                        chapterIndex = bm.chapterIndex,
                        chapterTitle = bm.chapterTitle,
                        textOffset = bm.textOffset,
                        progressPercent = bm.progressPercent,
                        snippet = bm.snippet,
                        note = bm.note,
                        createdAt = bm.createdAt
                    )
                )
                bookmarksRestored++
            }
        }

        // 4. Restore Highlights (deduplicated)
        val existingHighlights = readerDataDao.getAllHighlightsOnce()
        var highlightsRestored = 0

        for (hl in payload.highlights) {
            val matchedLocal = backupHashToMatchedLocalBook[hl.bookHash]
                ?: localByHash[hl.bookHash]
                ?: localByTitleAuthor[normalizeTitleAuthor(hl.bookTitle, hl.bookAuthor)]

            val targetHash = matchedLocal?.fileHash ?: hl.bookHash
            val targetBookId = matchedLocal?.id ?: 0L

            val alreadyExists = existingHighlights.any { existing ->
                existing.bookHash == targetHash &&
                    existing.chapterIndex == hl.chapterIndex &&
                    existing.startOffset == hl.startOffset &&
                    existing.selectedText.equals(hl.selectedText, ignoreCase = true)
            }

            if (!alreadyExists) {
                readerDataDao.insertHighlight(
                    HighlightEntity(
                        bookId = targetBookId,
                        bookHash = targetHash,
                        bookTitle = matchedLocal?.title ?: hl.bookTitle,
                        bookAuthor = matchedLocal?.author ?: hl.bookAuthor,
                        chapterIndex = hl.chapterIndex,
                        startOffset = hl.startOffset,
                        endOffset = hl.endOffset,
                        selectedText = hl.selectedText,
                        note = hl.note,
                        colorHex = hl.colorHex,
                        createdAt = hl.createdAt
                    )
                )
                highlightsRestored++
            }
        }

        // 5. Restore Reading Statistics Buckets & Book Completions
        var statsBucketsRestored = 0
        var bookCompletionsRestored = 0

        if (mode == BackupImportMode.OVERWRITE) {
            readingStatsDao.clearAllStats()
            val toInsertBuckets = payload.readingStatsBuckets.map { b ->
                ReadingStatsBucketEntity(
                    dateIso = b.dateIso,
                    dateEpochDay = b.dateEpochDay,
                    hourOfDay = b.hourOfDay.coerceIn(0, 23),
                    bookHash = b.bookHash,
                    bookTitle = b.bookTitle,
                    bookAuthor = b.bookAuthor,
                    readingTimeMs = b.readingTimeMs.coerceAtLeast(0L),
                    pagesRead = b.pagesRead.coerceAtLeast(0),
                    wordsRead = b.wordsRead.coerceAtLeast(0),
                    wordsHighlighted = b.wordsHighlighted.coerceAtLeast(0),
                    updatedAt = b.updatedAt
                )
            }
            if (toInsertBuckets.isNotEmpty()) {
                readingStatsDao.upsertBuckets(toInsertBuckets)
                statsBucketsRestored = toInsertBuckets.size
            }
            val toInsertCompletions = payload.bookCompletions.map { c ->
                BookCompletionEntity(
                    bookHash = c.bookHash,
                    bookTitle = c.bookTitle,
                    bookAuthor = c.bookAuthor,
                    completedAt = c.completedAt,
                    completedDateIso = c.completedDateIso,
                    completedEpochDay = c.completedEpochDay,
                    completedHour = c.completedHour.coerceIn(0, 23),
                    totalReadingTimeMs = c.totalReadingTimeMs.coerceAtLeast(0L),
                    source = c.source,
                    updatedAt = c.updatedAt
                )
            }
            if (toInsertCompletions.isNotEmpty()) {
                readingStatsDao.insertCompletionsIfAbsent(toInsertCompletions)
                bookCompletionsRestored = toInsertCompletions.size
            }
        } else {
            // SMART_MERGE: take max(local, backup) per (dateIso, hourOfDay, bookHash) to avoid double-counting
            val existingByKey = readingStatsDao.getAllBucketsOnce().associateBy {
                Triple(it.dateIso, it.hourOfDay, it.bookHash)
            }
            val mergedBuckets = mergeStatsBucketsSmart(existingByKey, payload.readingStatsBuckets)
            if (mergedBuckets.isNotEmpty()) {
                readingStatsDao.upsertBuckets(mergedBuckets)
                statsBucketsRestored = mergedBuckets.size
            }
            for (c in payload.bookCompletions) {
                val insertedId = readingStatsDao.insertCompletionIfAbsent(
                    BookCompletionEntity(
                        bookHash = c.bookHash,
                        bookTitle = c.bookTitle,
                        bookAuthor = c.bookAuthor,
                        completedAt = c.completedAt,
                        completedDateIso = c.completedDateIso,
                        completedEpochDay = c.completedEpochDay,
                        completedHour = c.completedHour.coerceIn(0, 23),
                        totalReadingTimeMs = c.totalReadingTimeMs.coerceAtLeast(0L),
                        source = c.source,
                        updatedAt = c.updatedAt
                    )
                )
                if (insertedId > 0L) {
                    bookCompletionsRestored++
                }
            }
        }

        // 6. Optionally restore App & Reader Settings
        var settingsRestored = false
        val prefsRecord = payload.preferences
        if (restoreAppSettings && prefsRecord != null) {
            preferences.setDarkMode(prefsRecord.isDarkMode)
            runCatching { LibraryViewMode.valueOf(prefsRecord.viewModeName) }
                .getOrNull()?.let { preferences.setViewMode(it) }
            runCatching { SortField.valueOf(prefsRecord.sortFieldName) }
                .getOrNull()?.let { preferences.setSortField(it) }
            runCatching { SortOrder.valueOf(prefsRecord.sortOrderName) }
                .getOrNull()?.let { preferences.setSortOrder(it) }
            preferences.setGroupBySeries(prefsRecord.groupBySeries)
            preferences.setReopenLastBookOnStartup(prefsRecord.reopenLastBookOnStartup)
            preferences.updateReaderSettings { prefsRecord.readerSettings }
            settingsRestored = true
        }

        return BackupImportResult(
            matchedBooks = matchedBooksCount,
            archivedBooks = archivedBooksCount,
            shelvesRestored = shelvesRestored,
            bookmarksRestored = bookmarksRestored,
            highlightsRestored = highlightsRestored,
            settingsRestored = settingsRestored,
            statsBucketsRestored = statsBucketsRestored,
            bookCompletionsRestored = bookCompletionsRestored
        )
    }

    companion object {
        fun mergeStatsBucketsSmart(
            existingByKey: Map<Triple<String, Int, String>, ReadingStatsBucketEntity>,
            incoming: List<BackupReadingStatsBucket>
        ): List<ReadingStatsBucketEntity> {
            val result = mutableListOf<ReadingStatsBucketEntity>()
            for (b in incoming) {
                val hour = b.hourOfDay.coerceIn(0, 23)
                val key = Triple(b.dateIso, hour, b.bookHash)
                val existing = existingByKey[key]
                if (existing != null) {
                    val merged = existing.copy(
                        bookTitle = existing.bookTitle.ifBlank { b.bookTitle },
                        bookAuthor = existing.bookAuthor.ifBlank { b.bookAuthor },
                        readingTimeMs = maxOf(existing.readingTimeMs, b.readingTimeMs.coerceAtLeast(0L)),
                        pagesRead = maxOf(existing.pagesRead, b.pagesRead.coerceAtLeast(0)),
                        wordsRead = maxOf(existing.wordsRead, b.wordsRead.coerceAtLeast(0)),
                        wordsHighlighted = maxOf(existing.wordsHighlighted, b.wordsHighlighted.coerceAtLeast(0)),
                        updatedAt = maxOf(existing.updatedAt, b.updatedAt)
                    )
                    if (merged != existing) {
                        result.add(merged)
                    }
                } else {
                    result.add(
                        ReadingStatsBucketEntity(
                            dateIso = b.dateIso,
                            dateEpochDay = b.dateEpochDay,
                            hourOfDay = hour,
                            bookHash = b.bookHash,
                            bookTitle = b.bookTitle,
                            bookAuthor = b.bookAuthor,
                            readingTimeMs = b.readingTimeMs.coerceAtLeast(0L),
                            pagesRead = b.pagesRead.coerceAtLeast(0),
                            wordsRead = b.wordsRead.coerceAtLeast(0),
                            wordsHighlighted = b.wordsHighlighted.coerceAtLeast(0),
                            updatedAt = b.updatedAt
                        )
                    )
                }
            }
            return result
        }

        fun normalizeTitleAuthor(title: String, author: String): String {
            val cleanTitle = title.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
            val cleanAuthor = author.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
            return "$cleanTitle|$cleanAuthor"
        }

        fun defaultBackupFileName(isAutoBackup: Boolean): String {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            return if (isAutoBackup) {
                "librilux_auto_backup_$stamp.librilux.json"
            } else {
                "librilux_backup_$stamp.librilux.json"
            }
        }
    }
}

