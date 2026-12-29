package com.librilux.app.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.Shelf

/**
 * Room Entity storing indexed book metadata and reading progress.
 * Note: The book file itself is stored in the user's designated Library Directory (`fileUri`),
 * never in app-private storage.
 */
@Entity(
    tableName = "books",
    indices = [
        Index(value = ["fileUri"], unique = true),
        Index(value = ["fileHash"]),
        Index(value = ["seriesName"]),
        Index(value = ["title"]),
        Index(value = ["author"])
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val author: String,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val releaseDate: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long? = null,
    val fileUri: String,
    val relativePath: String,
    val fileHash: String,
    val fileSize: Long,
    val formatName: String,
    val coverUri: String? = null,
    val progressPercent: Float = 0f,
    val currentChapter: Int = 0,
    val currentOffset: Int = 0,
    val totalLocations: Int = 0,
    val isFinished: Boolean = false,
    val isDrmProtected: Boolean = false,
    val externalIdsJson: String? = null // Stage 4: Goodreads/StoryGraph/ShelfMark IDs
)

/**
 * Custom user-defined shelf for grouping books or series.
 */
@Entity(
    tableName = "shelves",
    indices = [Index(value = ["name"], unique = true)]
)
data class ShelfEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Many-to-many join table linking Books and Shelves.
 */
@Entity(
    tableName = "book_shelf_cross_ref",
    primaryKeys = ["bookId", "shelfId"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ShelfEntity::class,
            parentColumns = ["id"],
            childColumns = ["shelfId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["bookId"]),
        Index(value = ["shelfId"])
    ]
)
data class BookShelfCrossRef(
    val bookId: Long,
    val shelfId: Long
)

/**
 * Relation projection combining a [BookEntity] with all its assigned [ShelfEntity] records.
 */
data class BookWithShelves(
    @Embedded val book: BookEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = BookShelfCrossRef::class,
            parentColumn = "bookId",
            entityColumn = "shelfId"
        )
    )
    val shelves: List<ShelfEntity>
) {
    fun toDomain(): BookItem {
        val format = runCatching { BookFormat.valueOf(book.formatName) }
            .getOrDefault(BookFormat.EPUB)
        return BookItem(
            id = book.id,
            title = book.title,
            author = book.author,
            seriesName = book.seriesName?.takeIf { it.isNotBlank() },
            seriesIndex = book.seriesIndex,
            releaseDate = book.releaseDate?.takeIf { it.isNotBlank() },
            addedAt = book.addedAt,
            lastReadAt = book.lastReadAt,
            fileUri = book.fileUri,
            relativePath = book.relativePath,
            fileHash = book.fileHash,
            fileSize = book.fileSize,
            format = format,
            coverUri = book.coverUri,
            progressPercent = book.progressPercent,
            currentChapter = book.currentChapter,
            currentOffset = book.currentOffset,
            totalLocations = book.totalLocations,
            isFinished = book.isFinished,
            isDrmProtected = book.isDrmProtected,
            shelves = shelves.map { Shelf(id = it.id, name = it.name, createdAt = it.createdAt) }
        )
    }
}

/**
 * Groundwork for Stage 2 & Stage 3: Bookmarks associated with a book (matched by fileHash so
 * bookmarks survive if a user removes and later re-imports a book or restores from backup).
 */
@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["bookHash"]), Index(value = ["bookId"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val bookId: Long,
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val chapterIndex: Int,
    val chapterTitle: String?,
    val textOffset: Int,
    val progressPercent: Float,
    val snippet: String,
    val note: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Groundwork for Stage 2 & Stage 3: Text highlights associated with a book.
 */
@Entity(
    tableName = "highlights",
    indices = [Index(value = ["bookHash"]), Index(value = ["bookId"])]
)
data class HighlightEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val bookId: Long,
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

/**
 * Preserves reading progress when a book is removed from the active library with
 * "Keep reading progress & highlights" enabled, and supports Stage 3 backup restoration.
 */
@Entity(
    tableName = "archived_progress",
    primaryKeys = ["fileHash"]
)
data class ArchivedProgressEntity(
    val fileHash: String,
    val normalizedTitleAuthor: String,
    val title: String,
    val author: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val releaseDate: String? = null,
    val externalIdsJson: String? = null,
    val shelfNamesJson: String? = null,
    val progressPercent: Float,
    val currentChapter: Int,
    val currentOffset: Int,
    val isFinished: Boolean,
    val lastReadAt: Long?,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Tracks files in the user's Library Directory that the user chose to remove from the
 * Librilux database WITHOUT deleting the underlying file on disk. Folder sync skips these
 * unless the user explicitly triggers "Include previously ignored files" or imports the file directly.
 */
@Entity(
    tableName = "ignored_files",
    primaryKeys = ["fileUri"]
)
data class IgnoredFileEntity(
    val fileUri: String,
    val relativePath: String,
    val ignoredAt: Long = System.currentTimeMillis()
)

