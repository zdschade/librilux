package com.librilux.app.data.backup

import com.librilux.app.data.integrations.ShelfMarkRequestItem
import com.librilux.app.domain.model.ReaderSettings
import kotlinx.serialization.Serializable

const val CURRENT_BACKUP_SCHEMA_VERSION = 3

/**
 * Frequency options for scheduled automatic reading-data backups.
 */
@Serializable
enum class BackupFrequency(val label: String, val intervalHours: Int) {
    OFF("Off", 0),
    DAILY("Daily", 24),
    WEEKLY("Weekly", 168)
}

/**
 * Conflict resolution strategy when importing a `.librilux.json` backup file.
 */
@Serializable
enum class BackupImportMode(val label: String, val description: String) {
    SMART_MERGE(
        label = "Smart Merge",
        description = "Keeps the furthest/newest reading progress and merges shelves, bookmarks, and highlights without duplicates."
    ),
    OVERWRITE(
        label = "Overwrite",
        description = "Replaces reading progress, metadata, shelves, bookmarks, and highlights for books in the backup, and replaces all reading statistics."
    )
}

/**
 * Top-level `.librilux.json` backup payload containing all user reading data, shelves,
 * bookmarks, highlights, archived progress, and app/reader preferences.
 * Note: Book files themselves are never included in backups.
 */
@Serializable
data class LibriluxBackupPayload(
    val schemaVersion: Int = CURRENT_BACKUP_SCHEMA_VERSION,
    val appVersion: String = "1.0.0",
    val exportedAt: Long = System.currentTimeMillis(),
    val preferences: BackupPreferencesRecord? = null,
    val shelves: List<BackupShelfRecord> = emptyList(),
    val books: List<BackupBookRecord> = emptyList(),
    val archivedProgress: List<BackupArchivedProgressRecord> = emptyList(),
    val bookmarks: List<BackupBookmarkRecord> = emptyList(),
    val highlights: List<BackupHighlightRecord> = emptyList(),
    val readingStatsBuckets: List<BackupReadingStatsBucket> = emptyList(),
    val bookCompletions: List<BackupBookCompletionRecord> = emptyList(),
    val shelfMarkHistory: List<ShelfMarkRequestItem> = emptyList()
)

@Serializable
data class BackupReadingStatsBucket(
    val dateIso: String,
    val dateEpochDay: Long,
    val hourOfDay: Int,
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val readingTimeMs: Long = 0L,
    val pagesRead: Int = 0,
    val wordsRead: Int = 0,
    val wordsHighlighted: Int = 0,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupBookCompletionRecord(
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val completedAt: Long,
    val completedDateIso: String,
    val completedEpochDay: Long,
    val completedHour: Int,
    val totalReadingTimeMs: Long = 0L,
    val source: String = "AUTO_END",
    val updatedAt: Long = 0L
)

@Serializable
data class BackupPreferencesRecord(
    val isDarkMode: Boolean = true,
    val viewModeName: String = "GRID",
    val sortFieldName: String = "TITLE",
    val sortOrderName: String = "ASC",
    val groupBySeries: Boolean = false,
    val reopenLastBookOnStartup: Boolean = true,
    val readerSettings: ReaderSettings = ReaderSettings(),
    val statsChartTypeName: String? = null,
    val storyGraphEnabled: Boolean? = null,
    val goodreadsEnabled: Boolean? = null,
    val autoPromptTrackerSyncOnFinish: Boolean? = null
)

@Serializable
data class BackupShelfRecord(
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class BackupBookRecord(
    val fileHash: String,
    val title: String,
    val author: String,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val releaseDate: String? = null,
    val relativePath: String = "",
    val formatName: String = "EPUB",
    val progressPercent: Float = 0f,
    val currentChapter: Int = 0,
    val currentOffset: Int = 0,
    val totalLocations: Int = 0,
    val isFinished: Boolean = false,
    val addedAt: Long = 0L,
    val lastReadAt: Long? = null,
    val shelfNames: List<String> = emptyList(),
    val externalIdsJson: String? = null
)

@Serializable
data class BackupArchivedProgressRecord(
    val fileHash: String,
    val normalizedTitleAuthor: String,
    val title: String,
    val author: String,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val releaseDate: String? = null,
    val externalIdsJson: String? = null,
    val shelfNames: List<String> = emptyList(),
    val progressPercent: Float = 0f,
    val currentChapter: Int = 0,
    val currentOffset: Int = 0,
    val isFinished: Boolean = false,
    val lastReadAt: Long? = null,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupBookmarkRecord(
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val chapterIndex: Int,
    val chapterTitle: String? = null,
    val textOffset: Int,
    val progressPercent: Float,
    val snippet: String,
    val note: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class BackupHighlightRecord(
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val chapterIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val selectedText: String,
    val note: String? = null,
    val colorHex: String = "#FF4F00",
    val createdAt: Long = System.currentTimeMillis()
)

data class BackupExportResult(
    val fileName: String,
    val bookCount: Int,
    val shelfCount: Int,
    val bookmarkCount: Int,
    val highlightCount: Int,
    val statsBucketCount: Int = 0,
    val bookCompletionCount: Int = 0
)

data class BackupImportResult(
    val matchedBooks: Int,
    val archivedBooks: Int,
    val shelvesRestored: Int,
    val bookmarksRestored: Int,
    val highlightsRestored: Int,
    val settingsRestored: Boolean,
    val statsBucketsRestored: Int = 0,
    val bookCompletionsRestored: Int = 0
)

