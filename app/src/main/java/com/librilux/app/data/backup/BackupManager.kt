package com.librilux.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import com.librilux.app.BuildConfig
import com.librilux.app.data.integrations.BookTrackerMetadata
import com.librilux.app.data.integrations.ShelfMarkAndTrackersManager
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
import com.librilux.app.domain.stats.StatsChartType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class ValidatedBackupPayload(
    val payload: LibriluxBackupPayload,
    val hasStatsSection: Boolean
)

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
     * reading statistics, ShelfMark request history, and portable app/reader settings into a
     * [LibriluxBackupPayload]. Server URLs & credentials stay strictly device-local.
     */
    suspend fun buildBackupPayload(): LibriluxBackupPayload = withContext(Dispatchers.IO) {
        val booksWithShelves = bookDao.getAllBooksWithShelvesOnce()
        val allShelves = shelfDao.getAllShelvesOnce()
        val allBookmarks = readerDataDao.getAllBookmarksOnce()
        val allHighlights = readerDataDao.getAllHighlightsOnce()
        val allArchived = bookDao.getAllArchivedProgressOnce()
        val allStatsBuckets = readingStatsDao.getAllBucketsOnce()
        val allBookCompletions = readingStatsDao.getAllCompletionsOnce()
        val shelfMarkHistory = ShelfMarkAndTrackersManager(context, database, preferences)
            .loadShelfMarkRequestHistory()

        val prefsRecord = BackupPreferencesRecord(
            isDarkMode = preferences.isDarkMode.value,
            viewModeName = preferences.viewMode.value.name,
            sortFieldName = preferences.sortField.value.name,
            sortOrderName = preferences.sortOrder.value.name,
            groupBySeries = preferences.groupBySeries.value,
            reopenLastBookOnStartup = preferences.reopenLastBookOnStartup.value,
            readerSettings = preferences.readerSettings.value.sanitized(),
            statsChartTypeName = preferences.statsChartType.value.name,
            storyGraphEnabled = preferences.storyGraphEnabled.value,
            goodreadsEnabled = preferences.goodreadsEnabled.value,
            autoPromptTrackerSyncOnFinish = preferences.autoPromptTrackerSyncOnFinish.value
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
                shelfNames = bws.shelves.map { it.name },
                externalIdsJson = b.externalIdsJson
            )
        }

        val archivedRecords = allArchived.map { arch ->
            val decodedShelves = arch.shelfNamesJson?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
            }.orEmpty()
            BackupArchivedProgressRecord(
                fileHash = arch.fileHash,
                normalizedTitleAuthor = arch.normalizedTitleAuthor,
                title = arch.title,
                author = arch.author,
                seriesName = arch.seriesName,
                seriesIndex = arch.seriesIndex,
                releaseDate = arch.releaseDate,
                externalIdsJson = arch.externalIdsJson,
                shelfNames = decodedShelves,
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
            schemaVersion = CURRENT_BACKUP_SCHEMA_VERSION,
            appVersion = BuildConfig.VERSION_NAME,
            exportedAt = System.currentTimeMillis(),
            preferences = prefsRecord,
            shelves = shelfRecords,
            books = bookRecords,
            archivedProgress = archivedRecords,
            bookmarks = bookmarkRecords,
            highlights = highlightRecords,
            readingStatsBuckets = statsBucketRecords,
            bookCompletions = completionRecords,
            shelfMarkHistory = shelfMarkHistory
        )
    }

    /**
     * Exports a `.librilux.json` backup file directly to the given document [targetUri].
     */
    suspend fun exportBackupToUri(targetUri: Uri): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        backupIoMutex.withLock {
            runCatching {
                val payload = buildBackupPayload()
                val encoded = json.encodeToString(payload)

                openWritableOutputStream(targetUri).use { out ->
                    out.write(encoded.toByteArray(Charsets.UTF_8))
                    out.flush()
                }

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
                    summary = "Exported ${result.bookCount} books, ${result.bookmarkCount} bookmarks, ${result.highlightCount} highlights, ${result.statsBucketCount} stat buckets",
                    isAutoBackup = false
                )
                result
            }.onFailure { err ->
                preferences.recordBackupFailure(err.message ?: "Export failed.")
            }
        }
    }

    /**
     * Writes a timestamped `.librilux.json` backup file into a SAF directory [directoryTreeUri]
     * and, for scheduled auto-backups, prunes older auto-backup files beyond [maxRetainedFiles].
     */
    suspend fun exportBackupToDirectory(
        directoryTreeUri: Uri,
        isScheduledAutoBackup: Boolean,
        maxRetainedFiles: Int = preferences.backupMaxRetainedFiles.value
    ): Result<BackupExportResult> = withContext(Dispatchers.IO) {
        backupIoMutex.withLock {
            runCatching {
                val rootDir = DocumentFile.fromTreeUri(context, directoryTreeUri)
                    ?: error("Cannot access selected backup folder.")
                if (!rootDir.exists() || !rootDir.canWrite()) {
                    error("Selected backup folder is missing or not writable.")
                }

                val payload = buildBackupPayload()
                val encoded = json.encodeToString(payload)
                val fileName = defaultBackupFileName(isAutoBackup = isScheduledAutoBackup)

                val createdFile = rootDir.createFile("application/json", fileName)
                    ?: error("Failed to create $fileName in backup folder.")

                try {
                    openWritableOutputStream(createdFile.uri).use { out ->
                        out.write(encoded.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                } catch (writeErr: Throwable) {
                    runCatching { createdFile.delete() }
                    throw writeErr
                }

                // Only prune automatic backups so user's manual backups in the same folder are never deleted
                if (isScheduledAutoBackup) {
                    pruneOldBackupsInDirectory(rootDir, maxRetainedFiles.coerceAtLeast(1))
                }

                val actualName = createdFile.name ?: fileName
                val prefix = if (isScheduledAutoBackup) "Auto-backup saved" else "Folder backup saved"
                preferences.recordBackupSuccess(
                    timestampMs = payload.exportedAt,
                    summary = "$prefix: $actualName (${payload.books.size} books, ${payload.readingStatsBuckets.size} stat buckets)",
                    isAutoBackup = isScheduledAutoBackup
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
            }.onFailure { err ->
                preferences.recordBackupFailure(err.message ?: "Folder backup failed.")
            }
        }
    }

    private fun openWritableOutputStream(targetUri: Uri): OutputStream {
        return runCatching {
            context.contentResolver.openOutputStream(targetUri, "wt")
        }.getOrNull()
            ?: context.contentResolver.openOutputStream(targetUri, "w")
            ?: error("Unable to open output stream for backup file.")
    }

    private fun pruneOldBackupsInDirectory(rootDir: DocumentFile, maxRetained: Int) {
        runCatching {
            val autoBackupFiles = rootDir.listFiles()
                .filter { file ->
                    file.isFile && isAutoBackupFileName(file.name.orEmpty())
                }
                .sortedWith(
                    compareByDescending<DocumentFile> { extractBackupTimestampFromFileName(it.name.orEmpty()) ?: Long.MIN_VALUE }
                        .thenByDescending { it.lastModified() }
                )

            if (autoBackupFiles.size > maxRetained) {
                autoBackupFiles.drop(maxRetained).forEach { oldFile ->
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
                    file.isFile && isLibriluxBackupFileName(file.name.orEmpty())
                }
                .maxWithOrNull(
                    compareBy<DocumentFile> { extractBackupTimestampFromFileName(it.name.orEmpty()) ?: Long.MIN_VALUE }
                        .thenBy { it.lastModified() }
                )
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
        backupIoMutex.withLock {
            runCatching {
                val rawJson = readBoundedUtf8(sourceUri, MAX_BACKUP_FILE_BYTES)
                val validated = parseAndValidateBackupJson(rawJson)
                applyBackupPayload(
                    payload = validated.payload,
                    mode = mode,
                    restoreAppSettings = restoreAppSettings,
                    hasStatsSection = validated.hasStatsSection
                )
            }
        }
    }

    private fun readBoundedUtf8(sourceUri: Uri, maxBytes: Int): String {
        val stream = context.contentResolver.openInputStream(sourceUri)
            ?: error("Unable to read selected backup file.")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    error("Selected file exceeds maximum backup size (${maxBytes / (1024 * 1024)} MB). Make sure you picked a .librilux.json backup.")
                }
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    internal suspend fun applyBackupPayload(
        payload: LibriluxBackupPayload,
        mode: BackupImportMode,
        restoreAppSettings: Boolean,
        hasStatsSection: Boolean = payload.schemaVersion >= 2 ||
            payload.readingStatsBuckets.isNotEmpty() ||
            payload.bookCompletions.isNotEmpty()
    ): BackupImportResult {
        val result = database.withTransaction {
            // 1. Restore Custom Shelves & build normalized name -> shelfId lookup map
            val existingShelves = shelfDao.getAllShelvesOnce()
            val shelfNameToId = existingShelves.associateBy(
                keySelector = { it.name.trim().lowercase(Locale.ROOT) },
                valueTransform = { it.id }
            ).toMutableMap()

            var shelvesRestored = 0
            suspend fun ensureShelfId(rawName: String, createdAt: Long = System.currentTimeMillis()): Long? {
                val cleanName = rawName.trim()
                if (cleanName.isEmpty()) return null
                val key = cleanName.lowercase(Locale.ROOT)
                shelfNameToId[key]?.let { return it }
                val insertedId = shelfDao.insertShelf(ShelfEntity(name = cleanName, createdAt = createdAt))
                return if (insertedId > 0L) {
                    shelfNameToId[key] = insertedId
                    shelvesRestored++
                    insertedId
                } else {
                    shelfDao.getAllShelvesOnce()
                        .firstOrNull { it.name.trim().lowercase(Locale.ROOT) == key }
                        ?.id
                        ?.also { shelfNameToId[key] = it }
                }
            }

            for (shelfRecord in payload.shelves) {
                ensureShelfId(shelfRecord.name, shelfRecord.createdAt)
            }
            for (bookRecord in payload.books) {
                for (shelfName in bookRecord.shelfNames) {
                    ensureShelfId(shelfName)
                }
            }
            for (archRecord in payload.archivedProgress) {
                for (shelfName in archRecord.shelfNames) {
                    ensureShelfId(shelfName)
                }
            }

            // 2. Match Books by fileHash first, then fallback to normalized title + author (preferring matching format)
            val localBooks = bookDao.getAllBooksOnce()
            val localByHash = localBooks.associateBy { it.fileHash }
            val localByTitleAuthor = localBooks.groupBy { normalizeTitleAuthor(it.title, it.author) }

            fun findLocalBook(fileHash: String, title: String, author: String, formatName: String? = null): BookEntity? {
                localByHash[fileHash]?.let { return it }
                val candidates = localByTitleAuthor[normalizeTitleAuthor(title, author)] ?: return null
                if (candidates.size == 1 || formatName.isNullOrBlank()) return candidates.firstOrNull()
                return candidates.firstOrNull { it.formatName.equals(formatName, ignoreCase = true) }
                    ?: candidates.firstOrNull()
            }

            // Map from backup bookHash -> matched local BookEntity so bookmarks, highlights, and stats remap cleanly
            val backupHashToMatchedLocalBook = mutableMapOf<String, BookEntity>()
            val backupBookHashesPresent = mutableSetOf<String>()
            var matchedBooksCount = 0
            var archivedBooksCount = 0

            for (backupBook in payload.books) {
                val normKey = normalizeTitleAuthor(backupBook.title, backupBook.author)
                val matchedLocal = findLocalBook(
                    fileHash = backupBook.fileHash,
                    title = backupBook.title,
                    author = backupBook.author,
                    formatName = backupBook.formatName
                )

                if (matchedLocal != null) {
                    backupHashToMatchedLocalBook[backupBook.fileHash] = matchedLocal
                    backupBookHashesPresent.add(matchedLocal.fileHash)
                    matchedBooksCount++

                    val applyProgress = shouldApplyBackupProgress(
                        mode = mode,
                        backupProgressPercent = backupBook.progressPercent,
                        backupLastReadAt = backupBook.lastReadAt,
                        localProgressPercent = matchedLocal.progressPercent,
                        localLastReadAt = matchedLocal.lastReadAt
                    )

                    val mergedExternalIds = mergeExternalIdsJson(
                        localJson = matchedLocal.externalIdsJson,
                        backupJson = backupBook.externalIdsJson,
                        overwrite = mode == BackupImportMode.OVERWRITE
                    )

                    val updatedEntity = if (mode == BackupImportMode.OVERWRITE) {
                        matchedLocal.copy(
                            title = backupBook.title.takeIf { it.isNotBlank() } ?: matchedLocal.title,
                            author = backupBook.author.takeIf { it.isNotBlank() } ?: matchedLocal.author,
                            seriesName = backupBook.seriesName?.takeIf { it.isNotBlank() },
                            seriesIndex = backupBook.seriesIndex,
                            releaseDate = backupBook.releaseDate?.takeIf { it.isNotBlank() },
                            progressPercent = backupBook.progressPercent.coerceIn(0f, 100f),
                            currentChapter = backupBook.currentChapter.coerceAtLeast(0),
                            currentOffset = backupBook.currentOffset.coerceAtLeast(0),
                            totalLocations = backupBook.totalLocations.takeIf { it > 0 } ?: matchedLocal.totalLocations,
                            isFinished = backupBook.isFinished,
                            lastReadAt = backupBook.lastReadAt,
                            externalIdsJson = mergedExternalIds
                        )
                    } else {
                        matchedLocal.copy(
                            seriesName = matchedLocal.seriesName?.takeIf { it.isNotBlank() } ?: backupBook.seriesName,
                            seriesIndex = matchedLocal.seriesIndex ?: backupBook.seriesIndex,
                            releaseDate = matchedLocal.releaseDate?.takeIf { it.isNotBlank() } ?: backupBook.releaseDate,
                            progressPercent = if (applyProgress) backupBook.progressPercent.coerceIn(0f, 100f) else matchedLocal.progressPercent,
                            currentChapter = if (applyProgress) backupBook.currentChapter.coerceAtLeast(0) else matchedLocal.currentChapter,
                            currentOffset = if (applyProgress) backupBook.currentOffset.coerceAtLeast(0) else matchedLocal.currentOffset,
                            isFinished = if (applyProgress) backupBook.isFinished else (matchedLocal.isFinished || backupBook.isFinished),
                            lastReadAt = if (applyProgress) {
                                backupBook.lastReadAt ?: matchedLocal.lastReadAt
                            } else {
                                matchedLocal.lastReadAt
                            },
                            externalIdsJson = mergedExternalIds
                        )
                    }
                    bookDao.updateBook(updatedEntity)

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
                    backupBookHashesPresent.add(backupBook.fileHash)
                    val existingArchived = bookDao.findArchivedProgressByHash(backupBook.fileHash)
                    val shouldUpsertArchived = existingArchived == null || shouldApplyBackupProgress(
                        mode = mode,
                        backupProgressPercent = backupBook.progressPercent,
                        backupLastReadAt = backupBook.lastReadAt,
                        localProgressPercent = existingArchived.progressPercent,
                        localLastReadAt = existingArchived.lastReadAt
                    )
                    if (shouldUpsertArchived) {
                        val mergedShelves = if (mode == BackupImportMode.OVERWRITE || existingArchived?.shelfNamesJson.isNullOrBlank()) {
                            backupBook.shelfNames
                        } else {
                            val localShelves = runCatching {
                                json.decodeFromString<List<String>>(existingArchived!!.shelfNamesJson!!)
                            }.getOrDefault(emptyList())
                            (localShelves + backupBook.shelfNames).distinctBy { it.trim().lowercase(Locale.ROOT) }
                        }
                        bookDao.upsertArchivedProgress(
                            ArchivedProgressEntity(
                                fileHash = backupBook.fileHash,
                                normalizedTitleAuthor = normKey,
                                title = backupBook.title,
                                author = backupBook.author,
                                seriesName = backupBook.seriesName ?: existingArchived?.seriesName,
                                seriesIndex = backupBook.seriesIndex ?: existingArchived?.seriesIndex,
                                releaseDate = backupBook.releaseDate ?: existingArchived?.releaseDate,
                                externalIdsJson = mergeExternalIdsJson(
                                    localJson = existingArchived?.externalIdsJson,
                                    backupJson = backupBook.externalIdsJson,
                                    overwrite = mode == BackupImportMode.OVERWRITE
                                ),
                                shelfNamesJson = mergedShelves.takeIf { it.isNotEmpty() }?.let { json.encodeToString(it) },
                                progressPercent = backupBook.progressPercent.coerceIn(0f, 100f),
                                currentChapter = backupBook.currentChapter.coerceAtLeast(0),
                                currentOffset = backupBook.currentOffset.coerceAtLeast(0),
                                isFinished = backupBook.isFinished,
                                lastReadAt = backupBook.lastReadAt
                            )
                        )
                    }
                    archivedBooksCount++
                }
            }

            // Also process explicit archivedProgress entries from the backup
            for (arch in payload.archivedProgress) {
                val existingLocal = findLocalBook(
                    fileHash = arch.fileHash,
                    title = arch.title,
                    author = arch.author
                )
                if (existingLocal != null) {
                    backupHashToMatchedLocalBook.putIfAbsent(arch.fileHash, existingLocal)
                    // Only apply archived entry to a local book if it wasn't already covered by payload.books
                    if (!backupBookHashesPresent.contains(existingLocal.fileHash)) {
                        val applyArchived = shouldApplyBackupProgress(
                            mode = mode,
                            backupProgressPercent = arch.progressPercent,
                            backupLastReadAt = arch.lastReadAt,
                            localProgressPercent = existingLocal.progressPercent,
                            localLastReadAt = existingLocal.lastReadAt
                        )
                        val mergedExt = mergeExternalIdsJson(
                            localJson = existingLocal.externalIdsJson,
                            backupJson = arch.externalIdsJson,
                            overwrite = mode == BackupImportMode.OVERWRITE
                        )
                        if (applyArchived || mergedExt != existingLocal.externalIdsJson) {
                            bookDao.updateBook(
                                existingLocal.copy(
                                    seriesName = existingLocal.seriesName?.takeIf { it.isNotBlank() } ?: arch.seriesName,
                                    seriesIndex = existingLocal.seriesIndex ?: arch.seriesIndex,
                                    releaseDate = existingLocal.releaseDate?.takeIf { it.isNotBlank() } ?: arch.releaseDate,
                                    progressPercent = if (applyArchived) arch.progressPercent.coerceIn(0f, 100f) else existingLocal.progressPercent,
                                    currentChapter = if (applyArchived) arch.currentChapter.coerceAtLeast(0) else existingLocal.currentChapter,
                                    currentOffset = if (applyArchived) arch.currentOffset.coerceAtLeast(0) else existingLocal.currentOffset,
                                    isFinished = if (applyArchived) arch.isFinished else (existingLocal.isFinished || arch.isFinished),
                                    lastReadAt = if (applyArchived) (arch.lastReadAt ?: existingLocal.lastReadAt) else existingLocal.lastReadAt,
                                    externalIdsJson = mergedExt
                                )
                            )
                        }
                        for (shelfName in arch.shelfNames) {
                            shelfNameToId[shelfName.trim().lowercase(Locale.ROOT)]?.let { shelfId ->
                                shelfDao.assignBookToShelf(BookShelfCrossRef(bookId = existingLocal.id, shelfId = shelfId))
                            }
                        }
                    }
                } else {
                    val existingArchived = bookDao.findArchivedProgressByHash(arch.fileHash)
                    val shouldUpsert = existingArchived == null || shouldApplyBackupProgress(
                        mode = mode,
                        backupProgressPercent = arch.progressPercent,
                        backupLastReadAt = arch.lastReadAt,
                        localProgressPercent = existingArchived.progressPercent,
                        localLastReadAt = existingArchived.lastReadAt
                    )
                    if (shouldUpsert) {
                        bookDao.upsertArchivedProgress(
                            ArchivedProgressEntity(
                                fileHash = arch.fileHash,
                                normalizedTitleAuthor = arch.normalizedTitleAuthor,
                                title = arch.title,
                                author = arch.author,
                                seriesName = arch.seriesName,
                                seriesIndex = arch.seriesIndex,
                                releaseDate = arch.releaseDate ?: existingArchived?.releaseDate,
                                externalIdsJson = mergeExternalIdsJson(
                                    localJson = existingArchived?.externalIdsJson,
                                    backupJson = arch.externalIdsJson,
                                    overwrite = mode == BackupImportMode.OVERWRITE
                                ),
                                shelfNamesJson = arch.shelfNames.takeIf { it.isNotEmpty() }?.let { json.encodeToString(it) }
                                    ?: existingArchived?.shelfNamesJson,
                                progressPercent = arch.progressPercent.coerceIn(0f, 100f),
                                currentChapter = arch.currentChapter.coerceAtLeast(0),
                                currentOffset = arch.currentOffset.coerceAtLeast(0),
                                isFinished = arch.isFinished,
                                lastReadAt = arch.lastReadAt,
                                updatedAt = arch.updatedAt
                            )
                        )
                    }
                }
            }

            // Collect all target book hashes represented in this backup (for scoped Overwrite of bookmarks & highlights)
            fun resolveMatchedLocal(bookHash: String, bookTitle: String, bookAuthor: String): BookEntity? {
                return backupHashToMatchedLocalBook[bookHash]
                    ?: findLocalBook(fileHash = bookHash, title = bookTitle, author = bookAuthor)
            }

            if (mode == BackupImportMode.OVERWRITE) {
                val targetHashesToOverwrite = mutableSetOf<String>()
                targetHashesToOverwrite.addAll(backupBookHashesPresent)
                for (bm in payload.bookmarks) {
                    val matched = resolveMatchedLocal(bm.bookHash, bm.bookTitle, bm.bookAuthor)
                    targetHashesToOverwrite.add(matched?.fileHash ?: bm.bookHash)
                }
                for (hl in payload.highlights) {
                    val matched = resolveMatchedLocal(hl.bookHash, hl.bookTitle, hl.bookAuthor)
                    targetHashesToOverwrite.add(matched?.fileHash ?: hl.bookHash)
                }
                for (hash in targetHashesToOverwrite) {
                    readerDataDao.deleteBookmarksForBookHash(hash)
                    readerDataDao.deleteHighlightsForBookHash(hash)
                }
            }

            // 3. Restore Bookmarks (deduplicated & updated when notes change)
            val liveBookmarks = readerDataDao.getAllBookmarksOnce().toMutableList()
            var bookmarksRestored = 0

            for (bm in payload.bookmarks) {
                val matchedLocal = resolveMatchedLocal(bm.bookHash, bm.bookTitle, bm.bookAuthor)
                val targetHash = matchedLocal?.fileHash ?: bm.bookHash
                val targetBookId = matchedLocal?.id ?: 0L

                val existingIdx = liveBookmarks.indexOfFirst { existing ->
                    existing.bookHash == targetHash &&
                        existing.chapterIndex == bm.chapterIndex &&
                        existing.textOffset == bm.textOffset
                }

                if (existingIdx < 0) {
                    val toInsert = BookmarkEntity(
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
                    val insertedId = readerDataDao.insertBookmark(toInsert)
                    liveBookmarks.add(toInsert.copy(id = insertedId))
                    bookmarksRestored++
                } else {
                    val existing = liveBookmarks[existingIdx]
                    val incomingNote = bm.note?.trim()?.takeIf { it.isNotEmpty() }
                    val shouldUpdateNote = incomingNote != null &&
                        incomingNote != existing.note &&
                        (existing.note.isNullOrBlank() || bm.createdAt > existing.createdAt)
                    if (shouldUpdateNote) {
                        val updated = existing.copy(note = incomingNote)
                        readerDataDao.insertBookmark(updated)
                        liveBookmarks[existingIdx] = updated
                        bookmarksRestored++
                    }
                }
            }

            // 4. Restore Highlights (deduplicated & updated when note/color change)
            val liveHighlights = readerDataDao.getAllHighlightsOnce().toMutableList()
            var highlightsRestored = 0

            for (hl in payload.highlights) {
                val matchedLocal = resolveMatchedLocal(hl.bookHash, hl.bookTitle, hl.bookAuthor)
                val targetHash = matchedLocal?.fileHash ?: hl.bookHash
                val targetBookId = matchedLocal?.id ?: 0L

                val existingIdx = liveHighlights.indexOfFirst { existing ->
                    existing.bookHash == targetHash &&
                        existing.chapterIndex == hl.chapterIndex &&
                        existing.startOffset == hl.startOffset &&
                        existing.endOffset == hl.endOffset &&
                        existing.selectedText.equals(hl.selectedText, ignoreCase = true)
                }

                if (existingIdx < 0) {
                    val toInsert = HighlightEntity(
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
                    val insertedId = readerDataDao.insertHighlight(toInsert)
                    liveHighlights.add(toInsert.copy(id = insertedId))
                    highlightsRestored++
                } else {
                    val existing = liveHighlights[existingIdx]
                    val incomingNote = hl.note?.trim()?.takeIf { it.isNotEmpty() }
                    val shouldUpdateNote = incomingNote != null &&
                        incomingNote != existing.note &&
                        (existing.note.isNullOrBlank() || hl.createdAt > existing.createdAt)
                    val shouldUpdateColor = hl.colorHex.isNotBlank() &&
                        !hl.colorHex.equals(existing.colorHex, ignoreCase = true) &&
                        hl.createdAt > existing.createdAt
                    if (shouldUpdateNote || shouldUpdateColor) {
                        val updated = existing.copy(
                            note = if (shouldUpdateNote) incomingNote else existing.note,
                            colorHex = if (shouldUpdateColor) hl.colorHex else existing.colorHex
                        )
                        readerDataDao.insertHighlight(updated)
                        liveHighlights[existingIdx] = updated
                        highlightsRestored++
                    }
                }
            }

            // 5. Restore Reading Statistics Buckets & Book Completions (with bookHash remapping)
            var statsBucketsRestored = 0
            var bookCompletionsRestored = 0

            val remappedIncomingBuckets = payload.readingStatsBuckets.map { b ->
                val matchedLocal = resolveMatchedLocal(b.bookHash, b.bookTitle, b.bookAuthor)
                if (matchedLocal != null && matchedLocal.fileHash != b.bookHash) {
                    b.copy(
                        bookHash = matchedLocal.fileHash,
                        bookTitle = matchedLocal.title.ifBlank { b.bookTitle },
                        bookAuthor = matchedLocal.author.ifBlank { b.bookAuthor }
                    )
                } else {
                    b
                }
            }

            val remappedIncomingCompletions = payload.bookCompletions.map { c ->
                val matchedLocal = resolveMatchedLocal(c.bookHash, c.bookTitle, c.bookAuthor)
                if (matchedLocal != null && matchedLocal.fileHash != c.bookHash) {
                    c.copy(
                        bookHash = matchedLocal.fileHash,
                        bookTitle = matchedLocal.title.ifBlank { c.bookTitle },
                        bookAuthor = matchedLocal.author.ifBlank { c.bookAuthor }
                    )
                } else {
                    c
                }
            }

            if (mode == BackupImportMode.OVERWRITE) {
                // Never wipe local reading stats when importing an older v1 backup that had no stats section
                if (hasStatsSection) {
                    readingStatsDao.clearAllStats()
                    val coalescedBuckets = mergeStatsBucketsSmart(
                        existingByKey = emptyMap(),
                        incoming = remappedIncomingBuckets
                    )
                    if (coalescedBuckets.isNotEmpty()) {
                        readingStatsDao.upsertBuckets(coalescedBuckets)
                        statsBucketsRestored = coalescedBuckets.size
                    }

                    val coalescedCompletions = coalesceCompletions(remappedIncomingCompletions)
                    if (coalescedCompletions.isNotEmpty()) {
                        readingStatsDao.insertCompletionsIfAbsent(coalescedCompletions)
                        bookCompletionsRestored = coalescedCompletions.size
                    }
                }
            } else {
                // SMART_MERGE: take max(local, backup) per (dateIso, hourOfDay, targetBookHash) to avoid double-counting
                val existingByKey = readingStatsDao.getAllBucketsOnce().associateBy {
                    Triple(it.dateIso, it.hourOfDay, it.bookHash)
                }
                val mergedBuckets = mergeStatsBucketsSmart(existingByKey, remappedIncomingBuckets)
                if (mergedBuckets.isNotEmpty()) {
                    readingStatsDao.upsertBuckets(mergedBuckets)
                    statsBucketsRestored = mergedBuckets.size
                }

                for (c in coalesceCompletions(remappedIncomingCompletions)) {
                    val existing = readingStatsDao.getCompletion(c.bookHash, c.completedDateIso)
                    if (existing != null) {
                        val mergedTime = maxOf(existing.totalReadingTimeMs, c.totalReadingTimeMs)
                        if (mergedTime > existing.totalReadingTimeMs) {
                            readingStatsDao.upsertCompletion(
                                existing.copy(
                                    totalReadingTimeMs = mergedTime,
                                    updatedAt = maxOf(existing.updatedAt, c.updatedAt)
                                )
                            )
                            bookCompletionsRestored++
                        }
                    } else {
                        val insertedId = readingStatsDao.insertCompletionIfAbsent(c)
                        if (insertedId > 0L) {
                            bookCompletionsRestored++
                        }
                    }
                }
            }

            BackupImportResult(
                matchedBooks = matchedBooksCount,
                archivedBooks = archivedBooksCount,
                shelvesRestored = shelvesRestored,
                bookmarksRestored = bookmarksRestored,
                highlightsRestored = highlightsRestored,
                settingsRestored = false,
                statsBucketsRestored = statsBucketsRestored,
                bookCompletionsRestored = bookCompletionsRestored
            )
        }

        // 6. Apply SharedPreferences, ShelfMark history, and invalidate caches AFTER DB transaction commits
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
            if (!prefsRecord.reopenLastBookOnStartup) {
                preferences.setLastOpenBookId(null)
            }
            preferences.updateReaderSettings { prefsRecord.readerSettings.sanitized() }
            prefsRecord.statsChartTypeName?.let { name ->
                runCatching { StatsChartType.valueOf(name) }.getOrNull()?.let { preferences.setStatsChartType(it) }
            }
            prefsRecord.storyGraphEnabled?.let { preferences.setStoryGraphEnabled(it) }
            prefsRecord.goodreadsEnabled?.let { preferences.setGoodreadsEnabled(it) }
            prefsRecord.autoPromptTrackerSyncOnFinish?.let { preferences.setAutoPromptTrackerSyncOnFinish(it) }
            settingsRestored = true
        }

        if (payload.shelfMarkHistory.isNotEmpty() || (mode == BackupImportMode.OVERWRITE && payload.schemaVersion >= 3)) {
            ShelfMarkAndTrackersManager(context, database, preferences)
                .restoreShelfMarkRequestHistory(
                    incoming = payload.shelfMarkHistory,
                    overwrite = mode == BackupImportMode.OVERWRITE
                )
        }

        preferences.notifyBackupRestored()

        return result.copy(settingsRestored = settingsRestored)
    }

    private fun mergeExternalIdsJson(
        localJson: String?,
        backupJson: String?,
        overwrite: Boolean
    ): String? {
        if (overwrite) return backupJson?.takeIf { it.isNotBlank() }
        if (backupJson.isNullOrBlank()) return localJson
        if (localJson.isNullOrBlank()) return backupJson

        val localMeta = runCatching { json.decodeFromString<BookTrackerMetadata>(localJson) }.getOrNull()
        val backupMeta = runCatching { json.decodeFromString<BookTrackerMetadata>(backupJson) }.getOrNull()
        if (localMeta == null) return backupJson
        if (backupMeta == null) return localJson

        val backupIsNewer = (backupMeta.lastSyncedAt ?: 0L) > (localMeta.lastSyncedAt ?: 0L)
        val merged = BookTrackerMetadata(
            isbn = (if (backupIsNewer) backupMeta.isbn ?: localMeta.isbn else localMeta.isbn ?: backupMeta.isbn),
            goodreadsBookId = (if (backupIsNewer) backupMeta.goodreadsBookId ?: localMeta.goodreadsBookId else localMeta.goodreadsBookId ?: backupMeta.goodreadsBookId),
            storyGraphUid = (if (backupIsNewer) backupMeta.storyGraphUid ?: localMeta.storyGraphUid else localMeta.storyGraphUid ?: backupMeta.storyGraphUid),
            readingStatus = (if (backupIsNewer) backupMeta.readingStatus ?: localMeta.readingStatus else localMeta.readingStatus ?: backupMeta.readingStatus),
            starRating = (if (backupIsNewer) backupMeta.starRating ?: localMeta.starRating else localMeta.starRating ?: backupMeta.starRating),
            reviewText = (if (backupIsNewer) backupMeta.reviewText ?: localMeta.reviewText else localMeta.reviewText ?: backupMeta.reviewText),
            lastSyncedAt = maxOf(localMeta.lastSyncedAt ?: 0L, backupMeta.lastSyncedAt ?: 0L).takeIf { it > 0L }
        )
        return json.encodeToString(merged)
    }

    private fun coalesceCompletions(incoming: List<BackupBookCompletionRecord>): List<BookCompletionEntity> {
        val byKey = LinkedHashMap<Pair<String, String>, BookCompletionEntity>()
        for (c in incoming) {
            if (c.bookHash.isBlank() || c.completedDateIso.isBlank()) continue
            val key = c.bookHash to c.completedDateIso
            val candidate = BookCompletionEntity(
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
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = candidate
            } else {
                byKey[key] = existing.copy(
                    bookTitle = existing.bookTitle.ifBlank { candidate.bookTitle },
                    bookAuthor = existing.bookAuthor.ifBlank { candidate.bookAuthor },
                    totalReadingTimeMs = maxOf(existing.totalReadingTimeMs, candidate.totalReadingTimeMs),
                    updatedAt = maxOf(existing.updatedAt, candidate.updatedAt)
                )
            }
        }
        return byKey.values.toList()
    }

    companion object {
        private val backupIoMutex = Mutex()
        private const val MAX_BACKUP_FILE_BYTES = 50 * 1024 * 1024 // 50 MB

        private val validationJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val knownTopLevelSectionKeys = setOf(
            "books",
            "shelves",
            "bookmarks",
            "highlights",
            "archivedProgress",
            "preferences",
            "readingStatsBuckets",
            "bookCompletions",
            "shelfMarkHistory"
        )

        private val filenameTimestampRegex = Regex("""(\d{8}_\d{6})""")

        /**
         * Validates and parses a raw `.librilux.json` string, rejecting unrelated JSON files
         * (e.g. `{}` or `package.json`) and unsupported future schema versions.
         */
        internal fun parseAndValidateBackupJson(rawJson: String): ValidatedBackupPayload {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) {
                error("Selected backup file is empty.")
            }

            val element = runCatching { validationJson.parseToJsonElement(trimmed) }.getOrElse {
                error("Selected file is not valid JSON.")
            }
            val obj = element as? JsonObject
                ?: error("Selected file is not a valid Librilux backup object.")

            val schemaVersion = obj["schemaVersion"]?.jsonPrimitive?.intOrNull
                ?: error("Not a Librilux backup file (missing schemaVersion).")
            if (schemaVersion < 1) {
                error("Invalid Librilux backup schema version ($schemaVersion).")
            }
            if (schemaVersion > CURRENT_BACKUP_SCHEMA_VERSION) {
                error("This backup uses schema v$schemaVersion, which is newer than this version of Librilux. Please update the app to import it.")
            }

            val exportedAt = obj["exportedAt"]?.jsonPrimitive?.longOrNull
            if (exportedAt == null || exportedAt <= 0L) {
                error("Not a valid Librilux backup file (missing exportedAt timestamp).")
            }

            val hasKnownSection = knownTopLevelSectionKeys.any { obj.containsKey(it) }
            if (!hasKnownSection) {
                error("Not a valid Librilux backup file (no Librilux data sections found).")
            }

            val payload = validationJson.decodeFromString<LibriluxBackupPayload>(trimmed)
            val hasStatsSection = schemaVersion >= 2 ||
                obj.containsKey("readingStatsBuckets") ||
                obj.containsKey("bookCompletions")

            return ValidatedBackupPayload(
                payload = payload,
                hasStatsSection = hasStatsSection
            )
        }

        /**
         * Determines whether a backup book's reading position should replace the local position.
         * In Smart Merge, when both sides have valid `lastReadAt` timestamps, the newer timestamp
         * wins so an active re-read is never clobbered by an older 100% backup.
         */
        internal fun shouldApplyBackupProgress(
            mode: BackupImportMode,
            backupProgressPercent: Float,
            backupLastReadAt: Long?,
            localProgressPercent: Float,
            localLastReadAt: Long?
        ): Boolean {
            if (mode == BackupImportMode.OVERWRITE) return true

            val backupReadAt = backupLastReadAt ?: 0L
            val localReadAt = localLastReadAt ?: 0L

            if (backupReadAt > 0L && localReadAt > 0L) {
                return when {
                    backupReadAt > localReadAt -> true
                    localReadAt > backupReadAt -> false
                    else -> backupProgressPercent > localProgressPercent + 0.1f
                }
            }

            return when {
                backupReadAt > localReadAt && backupProgressPercent > 0f -> true
                backupProgressPercent > localProgressPercent + 0.1f -> true
                else -> false
            }
        }

        fun mergeStatsBucketsSmart(
            existingByKey: Map<Triple<String, Int, String>, ReadingStatsBucketEntity>,
            incoming: List<BackupReadingStatsBucket>
        ): List<ReadingStatsBucketEntity> {
            val workingByKey = existingByKey.toMutableMap()
            val changedKeys = LinkedHashSet<Triple<String, Int, String>>()

            for (b in incoming) {
                if (b.dateIso.isBlank() || b.bookHash.isBlank()) continue
                val hour = b.hourOfDay.coerceIn(0, 23)
                val key = Triple(b.dateIso, hour, b.bookHash)
                val existing = workingByKey[key]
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
                        workingByKey[key] = merged
                        changedKeys.add(key)
                    }
                } else {
                    val created = ReadingStatsBucketEntity(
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
                    workingByKey[key] = created
                    changedKeys.add(key)
                }
            }
            return changedKeys.mapNotNull { workingByKey[it] }
        }

        internal fun isAutoBackupFileName(name: String): Boolean {
            val lower = name.trim().lowercase(Locale.ROOT)
            return lower.startsWith("librilux_auto_backup_") && lower.contains(".json")
        }

        internal fun isLibriluxBackupFileName(name: String): Boolean {
            val lower = name.trim().lowercase(Locale.ROOT)
            return lower.contains("librilux") && lower.contains(".json")
        }

        internal fun extractBackupTimestampFromFileName(name: String): Long? {
            val match = filenameTimestampRegex.find(name) ?: return null
            val stamp = match.groupValues[1]
            return runCatching {
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
                    isLenient = false
                }.parse(stamp)?.time
            }.getOrNull()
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
