package com.librilux.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.librilux.app.data.local.dao.BookDao
import com.librilux.app.data.local.dao.ReaderDataDao
import com.librilux.app.data.local.dao.ShelfDao
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.local.entity.IgnoredFileEntity
import com.librilux.app.data.local.entity.ShelfEntity

@Database(
    entities = [
        BookEntity::class,
        ShelfEntity::class,
        BookShelfCrossRef::class,
        BookmarkEntity::class,
        HighlightEntity::class,
        ArchivedProgressEntity::class,
        IgnoredFileEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class LibriluxDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun shelfDao(): ShelfDao
    abstract fun readerDataDao(): ReaderDataDao

    companion object {
        @Volatile
        private var INSTANCE: LibriluxDatabase? = null

        fun getInstance(context: Context): LibriluxDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LibriluxDatabase::class.java,
                    "librilux.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

