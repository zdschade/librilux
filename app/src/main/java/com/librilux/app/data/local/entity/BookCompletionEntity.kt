package com.librilux.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Append-only record of each book completion event.
 *
 * The unique index on `(bookHash, completedDateIso)` prevents accidental same-day duplicate
 * triggers while allowing future rereads on different dates to record cleanly without ever
 * overwriting or wiping earlier completions.
 */
@Entity(
    tableName = "book_completion_events",
    indices = [
        Index(value = ["bookHash", "completedDateIso"], unique = true),
        Index(value = ["completedEpochDay"]),
        Index(value = ["bookHash"])
    ]
)
data class BookCompletionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    /** UTC epoch millis when the book was finished. */
    val completedAt: Long = System.currentTimeMillis(),
    /** Local calendar date in ISO-8601 format (`YYYY-MM-DD`). */
    val completedDateIso: String,
    /** `LocalDate.toEpochDay()` for fast range queries. */
    val completedEpochDay: Long,
    /** Local hour of day (`0..23`). */
    val completedHour: Int,
    /** Snapshot of cumulative reading time spent in this book at completion time. */
    val totalReadingTimeMs: Long = 0L,
    /** `"AUTO_END"` when reached sequentially in Reader, or `"MANUAL"` when marked in Library. */
    val source: String = "AUTO_END",
    val updatedAt: Long = System.currentTimeMillis(),
    val syncedAt: Long? = null
)
