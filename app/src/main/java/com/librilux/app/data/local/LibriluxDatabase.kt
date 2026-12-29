package com.librilux.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.librilux.app.data.local.dao.BookDao
import com.librilux.app.data.local.dao.ReaderDataDao
import com.librilux.app.data.local.dao.ReadingStatsDao
import com.librilux.app.data.local.dao.ShelfDao
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.BookEntity
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.local.entity.IgnoredFileEntity
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import com.librilux.app.data.local.entity.ShelfEntity

@Database(
    entities = [
        BookEntity::class,
        ShelfEntity::class,
        BookShelfCrossRef::class,
        BookmarkEntity::class,
        HighlightEntity::class,
        ArchivedProgressEntity::class,
        IgnoredFileEntity::class,
        ReadingStatsBucketEntity::class,
        BookCompletionEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class LibriluxDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun shelfDao(): ShelfDao
    abstract fun readerDataDao(): ReaderDataDao
    abstract fun readingStatsDao(): ReadingStatsDao

    companion object {
        @Volatile
        private var INSTANCE: LibriluxDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_stats_buckets` (
                        `dateIso` TEXT NOT NULL,
                        `dateEpochDay` INTEGER NOT NULL,
                        `hourOfDay` INTEGER NOT NULL,
                        `bookHash` TEXT NOT NULL,
                        `bookTitle` TEXT NOT NULL,
                        `bookAuthor` TEXT NOT NULL,
                        `readingTimeMs` INTEGER NOT NULL,
                        `pagesRead` INTEGER NOT NULL,
                        `wordsRead` INTEGER NOT NULL,
                        `wordsHighlighted` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `syncedAt` INTEGER,
                        PRIMARY KEY(`dateIso`, `hourOfDay`, `bookHash`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_stats_buckets_dateEpochDay` ON `reading_stats_buckets` (`dateEpochDay`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_stats_buckets_bookHash` ON `reading_stats_buckets` (`bookHash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_stats_buckets_updatedAt` ON `reading_stats_buckets` (`updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_completion_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `bookHash` TEXT NOT NULL,
                        `bookTitle` TEXT NOT NULL,
                        `bookAuthor` TEXT NOT NULL,
                        `completedAt` INTEGER NOT NULL,
                        `completedDateIso` TEXT NOT NULL,
                        `completedEpochDay` INTEGER NOT NULL,
                        `completedHour` INTEGER NOT NULL,
                        `totalReadingTimeMs` INTEGER NOT NULL,
                        `source` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `syncedAt` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_book_completion_events_bookHash_completedDateIso` ON `book_completion_events` (`bookHash`, `completedDateIso`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_completion_events_completedEpochDay` ON `book_completion_events` (`completedEpochDay`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_completion_events_bookHash` ON `book_completion_events` (`bookHash`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `archived_progress` ADD COLUMN `releaseDate` TEXT")
                db.execSQL("ALTER TABLE `archived_progress` ADD COLUMN `externalIdsJson` TEXT")
                db.execSQL("ALTER TABLE `archived_progress` ADD COLUMN `shelfNamesJson` TEXT")
            }
        }

        fun getInstance(context: Context): LibriluxDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LibriluxDatabase::class.java,
                    "librilux.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

