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

    // --- Book Completions ---

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCompletionIfAbsent(event: BookCompletionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCompletionsIfAbsent(events: List<BookCompletionEntity>)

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
}
