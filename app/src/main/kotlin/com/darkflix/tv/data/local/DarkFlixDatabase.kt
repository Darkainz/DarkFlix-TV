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
    ],
    version = 2,
    exportSchema = true,
)
abstract class DarkFlixDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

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
                    .addMigrations(MIGRATION_1_2)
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
