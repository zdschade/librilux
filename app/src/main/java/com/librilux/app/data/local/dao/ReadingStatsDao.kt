package com.librilux.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import kotlinx.coroutines.flow.Flow

data class ReadingSpeedTotals(
    val totalReadingTimeMs: Long,
    val totalWordsRead: Long,
    val totalPagesRead: Long
)

@Dao
interface ReadingStatsDao {

    @Query(
        """
        SELECT * FROM reading_stats_buckets
        WHERE dateIso = :dateIso AND hourOfDay = :hourOfDay AND bookHash = :bookHash
        LIMIT 1
        """
    )
    suspend fun getBucket(
        dateIso: String,
        hourOfDay: Int,
        bookHash: String
    ): ReadingStatsBucketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBucket(bucket: ReadingStatsBucketEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBuckets(buckets: List<ReadingStatsBucketEntity>)

    /**
     * Atomically increments an existing hourly bucket or creates a new one if absent.
     */
    @Transaction
    suspend fun incrementBucket(
        dateIso: String,
        dateEpochDay: Long,
        hourOfDay: Int,
        bookHash: String,
        bookTitle: String,
        bookAuthor: String,
        deltaReadingTimeMs: Long,
        deltaPagesRead: Int,
        deltaWordsRead: Int,
        deltaWordsHighlighted: Int,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        if (deltaReadingTimeMs <= 0L && deltaPagesRead <= 0 && deltaWordsRead <= 0 && deltaWordsHighlighted <= 0) {
            return
        }
        val existing = getBucket(dateIso, hourOfDay, bookHash)
        if (existing != null) {
            upsertBucket(
                existing.copy(
                    bookTitle = bookTitle.ifBlank { existing.bookTitle },
                    bookAuthor = bookAuthor.ifBlank { existing.bookAuthor },
                    readingTimeMs = existing.readingTimeMs + deltaReadingTimeMs.coerceAtLeast(0L),
                    pagesRead = existing.pagesRead + deltaPagesRead.coerceAtLeast(0),
                    wordsRead = existing.wordsRead + deltaWordsRead.coerceAtLeast(0),
                    wordsHighlighted = existing.wordsHighlighted + deltaWordsHighlighted.coerceAtLeast(0),
                    updatedAt = maxOf(existing.updatedAt, updatedAt),
                    syncedAt = null
                )
            )
        } else {
            upsertBucket(
                ReadingStatsBucketEntity(
                    dateIso = dateIso,
                    dateEpochDay = dateEpochDay,
                    hourOfDay = hourOfDay,
                    bookHash = bookHash,
                    bookTitle = bookTitle,
                    bookAuthor = bookAuthor,
                    readingTimeMs = deltaReadingTimeMs.coerceAtLeast(0L),
                    pagesRead = deltaPagesRead.coerceAtLeast(0),
                    wordsRead = deltaWordsRead.coerceAtLeast(0),
                    wordsHighlighted = deltaWordsHighlighted.coerceAtLeast(0),
                    updatedAt = updatedAt,
                    syncedAt = null
                )
            )
        }
    }

    @Query(
        """
        SELECT * FROM reading_stats_buckets
        WHERE dateEpochDay BETWEEN :startEpochDay AND :endEpochDay
        ORDER BY dateEpochDay ASC, hourOfDay ASC
        """
    )
    fun observeBucketsInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<ReadingStatsBucketEntity>>

    @Query("SELECT DISTINCT dateEpochDay FROM reading_stats_buckets WHERE readingTimeMs > 0 ORDER BY dateEpochDay ASC")
    fun observeActiveReadingEpochDays(): Flow<List<Long>>

    @Query("SELECT COALESCE(SUM(readingTimeMs), 0) FROM reading_stats_buckets WHERE bookHash = :bookHash")
    suspend fun getTotalReadingTimeForBook(bookHash: String): Long

    @Query(
        """
        SELECT
            COALESCE(SUM(readingTimeMs), 0) AS totalReadingTimeMs,
            COALESCE(SUM(wordsRead), 0) AS totalWordsRead,
            COALESCE(SUM(pagesRead), 0) AS totalPagesRead
        FROM reading_stats_buckets
        """
    )
    fun observeReadingSpeedTotals(): Flow<ReadingSpeedTotals>

    @Query("SELECT * FROM reading_stats_buckets ORDER BY dateEpochDay ASC, hourOfDay ASC")
    suspend fun getAllBucketsOnce(): List<ReadingStatsBucketEntity>

    @Query("SELECT * FROM reading_stats_buckets ORDER BY dateEpochDay ASC, hourOfDay ASC")
    fun observeAllBuckets(): Flow<List<ReadingStatsBucketEntity>>

    @Query("SELECT COUNT(*) FROM reading_stats_buckets")
    fun observeTotalBucketCount(): Flow<Int>

    @Query("DELETE FROM reading_stats_buckets")
    suspend fun deleteAllBuckets()

    @Query("SELECT * FROM reading_stats_buckets WHERE bookHash = :bookHash")
    suspend fun getBucketsForBookHash(bookHash: String): List<ReadingStatsBucketEntity>

    @Query("DELETE FROM reading_stats_buckets WHERE bookHash = :bookHash")
    suspend fun deleteBucketsForBookHash(bookHash: String)

    // --- Book Completions ---

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCompletionIfAbsent(event: BookCompletionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCompletionsIfAbsent(events: List<BookCompletionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompletion(event: BookCompletionEntity): Long

    @Query("SELECT * FROM book_completion_events WHERE bookHash = :bookHash AND completedDateIso = :completedDateIso LIMIT 1")
    suspend fun getCompletion(bookHash: String, completedDateIso: String): BookCompletionEntity?

    @Query("SELECT * FROM book_completion_events WHERE bookHash = :bookHash")
    suspend fun getCompletionsForBookHash(bookHash: String): List<BookCompletionEntity>

    @Query("DELETE FROM book_completion_events WHERE bookHash = :bookHash")
    suspend fun deleteCompletionsForBookHash(bookHash: String)

    @Query(
        """
        SELECT * FROM book_completion_events
        WHERE completedEpochDay BETWEEN :startEpochDay AND :endEpochDay
        ORDER BY completedAt DESC
        """
    )
    fun observeCompletionsInRange(
        startEpochDay: Long,
        endEpochDay: Long
    ): Flow<List<BookCompletionEntity>>

    @Query("SELECT * FROM book_completion_events ORDER BY completedAt DESC")
    suspend fun getAllCompletionsOnce(): List<BookCompletionEntity>

    @Query("SELECT * FROM book_completion_events ORDER BY completedAt DESC")
    fun observeAllCompletions(): Flow<List<BookCompletionEntity>>

    @Query("SELECT COUNT(*) FROM book_completion_events")
    fun observeTotalCompletionCount(): Flow<Int>

    @Query("DELETE FROM book_completion_events")
    suspend fun deleteAllCompletions()

    @Transaction
    suspend fun clearAllStats() {
        deleteAllBuckets()
        deleteAllCompletions()
    }

    /**
     * Remaps all reading stat buckets and book completions from [oldHash] to [newHash],
     * coalescing overlapping hourly buckets via max so no reading time/pages/words are double-counted.
     */
    @Transaction
    suspend fun remapBookHash(
        oldHash: String,
        newHash: String,
        bookTitle: String,
        bookAuthor: String
    ) {
        if (oldHash.isBlank() || newHash.isBlank() || oldHash == newHash) return

        val oldBuckets = getBucketsForBookHash(oldHash)
        if (oldBuckets.isNotEmpty()) {
            val existingNewBySlot = getBucketsForBookHash(newHash).associateBy { it.dateIso to it.hourOfDay }
            val merged = oldBuckets.map { old ->
                val target = existingNewBySlot[old.dateIso to old.hourOfDay]
                if (target != null) {
                    target.copy(
                        bookTitle = bookTitle.ifBlank { target.bookTitle.ifBlank { old.bookTitle } },
                        bookAuthor = bookAuthor.ifBlank { target.bookAuthor.ifBlank { old.bookAuthor } },
                        readingTimeMs = maxOf(target.readingTimeMs, old.readingTimeMs),
                        pagesRead = maxOf(target.pagesRead, old.pagesRead),
                        wordsRead = maxOf(target.wordsRead, old.wordsRead),
                        wordsHighlighted = maxOf(target.wordsHighlighted, old.wordsHighlighted),
                        updatedAt = maxOf(target.updatedAt, old.updatedAt)
                    )
                } else {
                    old.copy(
                        bookHash = newHash,
                        bookTitle = bookTitle.ifBlank { old.bookTitle },
                        bookAuthor = bookAuthor.ifBlank { old.bookAuthor }
                    )
                }
            }
            upsertBuckets(merged)
            deleteBucketsForBookHash(oldHash)
        }

        val oldCompletions = getCompletionsForBookHash(oldHash)
        if (oldCompletions.isNotEmpty()) {
            for (old in oldCompletions) {
                val existing = getCompletion(newHash, old.completedDateIso)
                if (existing != null) {
                    upsertCompletion(
                        existing.copy(
                            bookTitle = bookTitle.ifBlank { existing.bookTitle.ifBlank { old.bookTitle } },
                            bookAuthor = bookAuthor.ifBlank { existing.bookAuthor.ifBlank { old.bookAuthor } },
                            totalReadingTimeMs = maxOf(existing.totalReadingTimeMs, old.totalReadingTimeMs),
                            updatedAt = maxOf(existing.updatedAt, old.updatedAt)
                        )
                    )
                } else {
                    insertCompletionIfAbsent(
                        old.copy(
                            id = 0,
                            bookHash = newHash,
                            bookTitle = bookTitle.ifBlank { old.bookTitle },
                            bookAuthor = bookAuthor.ifBlank { old.bookAuthor }
                        )
                    )
                }
            }
            deleteCompletionsForBookHash(oldHash)
        }
    }
}
