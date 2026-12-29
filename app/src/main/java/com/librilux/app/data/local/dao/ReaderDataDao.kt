package com.librilux.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import kotlinx.coroutines.flow.Flow

/**
 * Groundwork DAO for Stage 2 (Reader bookmarks & highlights) and Stage 3 (Data Backup).
 */
@Dao
interface ReaderDataDao {

    @Query("SELECT * FROM bookmarks WHERE bookHash = :bookHash ORDER BY chapterIndex ASC, textOffset ASC")
    fun observeBookmarksForBook(bookHash: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM highlights WHERE bookHash = :bookHash ORDER BY chapterIndex ASC, startOffset ASC")
    fun observeHighlightsForBook(bookHash: String): Flow<List<HighlightEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlight(highlight: HighlightEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteBookmarkById(bookmarkId: Long)

    @Query("DELETE FROM highlights WHERE id = :highlightId")
    suspend fun deleteHighlightById(highlightId: Long)

    @Query("DELETE FROM bookmarks WHERE bookHash = :bookHash")
    suspend fun deleteBookmarksForBookHash(bookHash: String)

    @Query("DELETE FROM highlights WHERE bookHash = :bookHash")
    suspend fun deleteHighlightsForBookHash(bookHash: String)

    @Query("UPDATE bookmarks SET bookHash = :newHash, bookId = :newBookId WHERE bookHash = :oldHash")
    suspend fun remapBookHashForBookmarks(oldHash: String, newHash: String, newBookId: Long)

    @Query("UPDATE highlights SET bookHash = :newHash, bookId = :newBookId WHERE bookHash = :oldHash")
    suspend fun remapBookHashForHighlights(oldHash: String, newHash: String, newBookId: Long)

    @Query("SELECT * FROM bookmarks")
    suspend fun getAllBookmarksOnce(): List<BookmarkEntity>

    @Query("SELECT * FROM highlights")
    suspend fun getAllHighlightsOnce(): List<HighlightEntity>

    @Query("SELECT COUNT(*) FROM bookmarks")
    fun observeTotalBookmarkCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM highlights")
    fun observeTotalHighlightCount(): Flow<Int>
}

