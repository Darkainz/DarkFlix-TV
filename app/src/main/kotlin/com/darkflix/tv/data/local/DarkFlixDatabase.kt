package com.darkflix.tv.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MediaSnapshotEntity::class,
        FavoriteEntity::class,
        RecentlyViewedEntity::class,
        WatchProgressEntity::class,
        SearchHistoryEntity::class,
        DownloadEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class DarkFlixDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var instance: DarkFlixDatabase? = null

        fun create(context: Context): DarkFlixDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DarkFlixDatabase::class.java,
                    "darkflix-library",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    // Installing an older build over a newer one must not crash at launch.
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP TABLE IF EXISTS cache_entries")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (" +
                        "`id` TEXT NOT NULL, `mediaId` TEXT NOT NULL, `seasonId` TEXT, `episodeId` TEXT, " +
                        "`seasonNumber` INTEGER, `episodeNumber` INTEGER, `title` TEXT NOT NULL, " +
                        "`episodeTitle` TEXT, `posterUrl` TEXT, `qualityLabel` TEXT, `status` TEXT NOT NULL, " +
                        "`bytesDownloaded` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                        "`errorMessage` TEXT, `payload` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_mediaId` ON `downloads` (`mediaId`)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Engine progress ratio: HLS streams report a percentage without a total byte size.
                database.execSQL(
                    "ALTER TABLE `downloads` ADD COLUMN `percentDownloaded` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }
    }
}

@Database(
    entities = [CacheEntryEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class DarkFlixCacheDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao

    companion object {
        @Volatile
        private var instance: DarkFlixCacheDatabase? = null

        fun create(context: Context): DarkFlixCacheDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DarkFlixCacheDatabase::class.java,
                    "darkflix-cache",
                )
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
    }
}
