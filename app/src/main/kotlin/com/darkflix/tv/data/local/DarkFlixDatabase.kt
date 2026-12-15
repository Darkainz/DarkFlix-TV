package com.darkflix.tv.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Generic expiring key/value cache (provider responses, search results, catalog rows). */
@Entity(tableName = "cache_entries")
data class CacheEntryEntity(
    @PrimaryKey val key: String,
    val payload: String,
    val expiresAt: Long,
)

/**
 * Last known state of a title (JSON of [com.darkflix.tv.domain.model.Media], seasons stripped).
 * Lets the library and restored navigation entries show a title without any network call.
 */
@Entity(tableName = "media_snapshots")
data class MediaSnapshotEntity(
    @PrimaryKey val mediaId: String,
    val payload: String,
    val updatedAt: Long,
)

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val mediaId: String,
    val savedAt: Long,
)

@Entity(tableName = "recently_viewed")
data class RecentlyViewedEntity(
    @PrimaryKey val mediaId: String,
    val viewedAt: Long,
)

/**
 * Playback position of a movie (no episode) or of one episode. [key] is `mediaId` for a movie and
 * `mediaId|S<season>|E<episode>` for an episode, so an episode keeps its progress whichever
 * provider played it.
 */
@Entity(tableName = "watch_progress", indices = [Index("mediaId"), Index("updatedAt")])
data class WatchProgressEntity(
    @PrimaryKey val key: String,
    val mediaId: String,
    val seasonId: String?,
    val episodeId: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val episodeTitle: String?,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAt: Long,
)

@Dao
interface CacheDao {
    @Query("SELECT payload FROM cache_entries WHERE `key` = :key AND expiresAt > :now LIMIT 1")
    suspend fun cachedPayload(key: String, now: Long): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cachePayload(item: CacheEntryEntity)

    @Query("DELETE FROM cache_entries WHERE `key` = :key")
    suspend fun deleteCachedPayload(key: String)

    @Query("DELETE FROM cache_entries WHERE expiresAt <= :now")
    suspend fun deleteExpiredCachedPayloads(now: Long)

    @Query("DELETE FROM cache_entries")
    suspend fun deleteAll()
}

@Dao
interface LibraryDao {
    // Snapshots
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshot(item: MediaSnapshotEntity)

    @Query("SELECT payload FROM media_snapshots WHERE mediaId = :mediaId LIMIT 1")
    suspend fun snapshot(mediaId: String): String?

    @Query("SELECT payload FROM media_snapshots WHERE mediaId IN (:mediaIds)")
    suspend fun snapshots(mediaIds: List<String>): List<String>

    // Favorites
    @Query(
        "SELECT s.payload FROM favorites f JOIN media_snapshots s ON s.mediaId = f.mediaId " +
            "ORDER BY f.savedAt DESC",
    )
    fun favoritePayloads(): Flow<List<String>>

    @Query("SELECT mediaId FROM favorites")
    fun favoriteIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setFavorite(item: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE mediaId = :mediaId")
    suspend fun removeFavorite(mediaId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE mediaId = :mediaId)")
    suspend fun isFavorite(mediaId: String): Boolean

    // Recently viewed
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markViewed(item: RecentlyViewedEntity)

    @Query(
        "SELECT s.payload FROM recently_viewed r JOIN media_snapshots s ON s.mediaId = r.mediaId " +
            "ORDER BY r.viewedAt DESC LIMIT :limit",
    )
    fun recentlyViewedPayloads(limit: Int): Flow<List<String>>

    @Query("DELETE FROM recently_viewed")
    suspend fun clearRecentlyViewed()

    // Watch progress
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(item: WatchProgressEntity)

    @Query("SELECT * FROM watch_progress WHERE `key` = :key LIMIT 1")
    suspend fun progress(key: String): WatchProgressEntity?

    @Query("SELECT * FROM watch_progress WHERE mediaId = :mediaId ORDER BY updatedAt DESC")
    fun progressForMedia(mediaId: String): Flow<List<WatchProgressEntity>>

    /** Latest progress row per title, newest first (history and "continue watching"). */
    @Query(
        "SELECT * FROM watch_progress w WHERE w.updatedAt = " +
            "(SELECT MAX(updatedAt) FROM watch_progress WHERE mediaId = w.mediaId) " +
            "ORDER BY w.updatedAt DESC LIMIT :limit",
    )
    fun latestProgressPerMedia(limit: Int): Flow<List<WatchProgressEntity>>

    @Query("DELETE FROM watch_progress WHERE mediaId = :mediaId")
    suspend fun clearProgressForMedia(mediaId: String)

    @Query("DELETE FROM watch_progress")
    suspend fun clearProgress()

    // Search history
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordSearch(item: SearchHistoryEntity)

    @Query("SELECT `query` FROM search_history ORDER BY searchedAt DESC LIMIT :limit")
    fun recentSearches(limit: Int): Flow<List<String>>

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()
}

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
