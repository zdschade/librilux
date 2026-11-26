package com.librilux.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * Bounded, API-ready hourly reading statistics bucket keyed by `(dateIso, hourOfDay, bookHash)`.
 *
 * Storage footprint stays strictly bounded (at most 24 rows/day per actively read book),
 * while retaining exact hourly granularity for any historical Day graph, daily granularity for
 * Week/Month/Heatmap graphs, monthly granularity for Year graphs, and per-book breakdowns
 * with `updatedAt` / `syncedAt` timestamps ready for future external tracker API sync.
 */
@Entity(
    tableName = "reading_stats_buckets",
    primaryKeys = ["dateIso", "hourOfDay", "bookHash"],
    indices = [
        Index(value = ["dateEpochDay"]),
        Index(value = ["bookHash"]),
        Index(value = ["updatedAt"])
    ]
)
data class ReadingStatsBucketEntity(
    /** Local calendar date in ISO-8601 format (`YYYY-MM-DD`). */
    val dateIso: String,
    /** `LocalDate.toEpochDay()` for fast integer range and streak queries. */
    val dateEpochDay: Long,
    /** Local hour of day (`0..23`). */
    val hourOfDay: Int,
    /** SHA-256 content hash identifying the book across local library, backups, and APIs. */
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val readingTimeMs: Long = 0L,
    val pagesRead: Int = 0,
    val wordsRead: Int = 0,
    val wordsHighlighted: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val syncedAt: Long? = null
)
