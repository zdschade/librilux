package com.librilux.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.BookWithShelves
import com.librilux.app.data.local.entity.IgnoredFileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {

    @Transaction
    @Query("SELECT * FROM books")
    fun observeAllBooksWithShelves(): Flow<List<BookWithShelves>>

    @Transaction
    @Query("SELECT * FROM books")
    suspend fun getAllBooksWithShelvesOnce(): List<BookWithShelves>

    @Transaction
    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    suspend fun getBookWithShelvesById(bookId: Long): BookWithShelves?

    @Query("SELECT * FROM books WHERE fileUri = :fileUri LIMIT 1")
    suspend fun getBookByUri(fileUri: String): BookEntity?

    @Query("SELECT * FROM books WHERE fileHash = :fileHash LIMIT 1")
    suspend fun getBookByHash(fileHash: String): BookEntity?

    @Query("SELECT * FROM books")
    suspend fun getAllBooksOnce(): List<BookEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: BookEntity): Long

    @Update
    suspend fun updateBook(book: BookEntity)

    @Query(
        """
        UPDATE books 
        SET title = :title,
            author = :author,
            seriesName = :seriesName,
            seriesIndex = :seriesIndex,
            releaseDate = :releaseDate
        WHERE id = :bookId
        """
    )
    suspend fun updateBookMetadata(
        bookId: Long,
        title: String,
        author: String,
        seriesName: String?,
        seriesIndex: Double?,
        releaseDate: String?
    )

    @Query(
        """
        UPDATE books
        SET progressPercent = :progressPercent,
            currentChapter = :currentChapter,
            currentOffset = :currentOffset,
            isFinished = :isFinished,
            lastReadAt = :lastReadAt
        WHERE id = :bookId
        """
    )
    suspend fun updateReadingProgress(
        bookId: Long,
        progressPercent: Float,
        currentChapter: Int,
        currentOffset: Int,
        isFinished: Boolean,
        lastReadAt: Long
    )

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBookById(bookId: Long)

    // Archived progress & ignored files
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArchivedProgress(archived: ArchivedProgressEntity)

    @Query("SELECT * FROM archived_progress WHERE fileHash = :fileHash OR normalizedTitleAuthor = :normalizedTitleAuthor LIMIT 1")
    suspend fun findArchivedProgress(fileHash: String, normalizedTitleAuthor: String): ArchivedProgressEntity?

    @Query("SELECT * FROM archived_progress WHERE fileHash = :fileHash LIMIT 1")
    suspend fun findArchivedProgressByHash(fileHash: String): ArchivedProgressEntity?

    @Query("SELECT * FROM archived_progress")
    suspend fun getAllArchivedProgressOnce(): List<ArchivedProgressEntity>

    @Query("DELETE FROM archived_progress WHERE fileHash = :fileHash")
    suspend fun deleteArchivedProgress(fileHash: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIgnoredFile(ignoredFile: IgnoredFileEntity)

    @Query("DELETE FROM ignored_files WHERE fileUri = :fileUri")
    suspend fun removeIgnoredFile(fileUri: String)

    @Query("DELETE FROM ignored_files")
    suspend fun clearAllIgnoredFiles()

    @Query("SELECT fileUri FROM ignored_files")
    suspend fun getAllIgnoredUris(): List<String>

    @Query("SELECT COUNT(*) FROM ignored_files")
    fun observeIgnoredFileCount(): Flow<Int>
}

