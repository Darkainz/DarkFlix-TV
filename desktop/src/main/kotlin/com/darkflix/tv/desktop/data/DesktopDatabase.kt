package com.darkflix.tv.desktop.data

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.darkflix.tv.data.local.CacheDao
import com.darkflix.tv.data.local.CacheEntryEntity
import com.darkflix.tv.data.local.FavoriteEntity
import com.darkflix.tv.data.local.LibraryDao
import com.darkflix.tv.data.local.MediaSnapshotEntity
import com.darkflix.tv.data.local.RecentlyViewedEntity
import com.darkflix.tv.data.local.SearchHistoryEntity
import com.darkflix.tv.data.local.WatchProgressEntity
import kotlinx.coroutines.Dispatchers
import java.io.File

/** Favorites, history and progress. Same tables as on Android, at its current version. */
@Database(
    entities = [
        MediaSnapshotEntity::class,
        FavoriteEntity::class,
        RecentlyViewedEntity::class,
        WatchProgressEntity::class,
        SearchHistoryEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
}

/** Answers of the sources, kept to show a screen again without asking them. */
@Database(entities = [CacheEntryEntity::class], version = 1, exportSchema = false)
abstract class CacheDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
}

inline fun <reified T : RoomDatabase> openDatabase(file: File): T =
    Room.databaseBuilder<T>(name = file.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        // Installing an older build over a newer one must not crash at launch.
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
        .build()
