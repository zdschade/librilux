package com.librilux.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.ShelfEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ShelfDao {

    @Query("SELECT * FROM shelves ORDER BY name COLLATE NOCASE ASC")
    fun observeAllShelves(): Flow<List<ShelfEntity>>

    @Query("SELECT * FROM shelves ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllShelvesOnce(): List<ShelfEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertShelf(shelf: ShelfEntity): Long

    @Query("UPDATE shelves SET name = :newName WHERE id = :shelfId")
    suspend fun renameShelf(shelfId: Long, newName: String)

    @Query("DELETE FROM shelves WHERE id = :shelfId")
    suspend fun deleteShelf(shelfId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun assignBookToShelf(crossRef: BookShelfCrossRef)

    @Query("DELETE FROM book_shelf_cross_ref WHERE bookId = :bookId AND shelfId = :shelfId")
    suspend fun removeBookFromShelf(bookId: Long, shelfId: Long)

    @Query("DELETE FROM book_shelf_cross_ref WHERE bookId = :bookId")
    suspend fun clearShelvesForBook(bookId: Long)

    @Transaction
    suspend fun setShelvesForBook(bookId: Long, shelfIds: Set<Long>) {
        clearShelvesForBook(bookId)
        for (shelfId in shelfIds) {
            assignBookToShelf(BookShelfCrossRef(bookId = bookId, shelfId = shelfId))
        }
    }

    @Transaction
    suspend fun assignBooksToShelf(bookIds: List<Long>, shelfId: Long) {
        for (bookId in bookIds) {
            assignBookToShelf(BookShelfCrossRef(bookId = bookId, shelfId = shelfId))
        }
    }
}

