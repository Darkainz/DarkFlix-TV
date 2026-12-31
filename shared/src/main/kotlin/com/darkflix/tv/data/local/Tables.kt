package com.darkflix.tv.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

// Tables and queries only: each platform declares and opens its own database.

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

/**
 * One offline download. [payload] is the JSON of [com.darkflix.tv.download.DownloadPayload]: the
 * media, season, episode and resolved stream snapshot that let the title play without any network.
 */
@Entity(tableName = "downloads", indices = [Index("mediaId")])
data class DownloadEntity(
    @PrimaryKey val id: String,
    val mediaId: String,
    val seasonId: String?,
    val episodeId: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val title: String,
    val episodeTitle: String?,
    val posterUrl: String?,
    val qualityLabel: String?,
    val status: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    /** Progress reported by the engine (0-100), the only usable ratio when the total size is unknown (HLS). */
    val percentDownloaded: Int = 0,
    val errorMessage: String?,
    val payload: String,
    val createdAt: Long,
    val updatedAt: Long,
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

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC, COALESCE(seasonNumber, 0) ASC, COALESCE(episodeNumber, 0) ASC")
    fun downloads(): Flow<List<DownloadEntity>>

    @Query(
        "SELECT * FROM downloads WHERE mediaId = :mediaId " +
            "ORDER BY COALESCE(seasonNumber, 0) ASC, COALESCE(episodeNumber, 0) ASC",
    )
    fun downloadsForMedia(mediaId: String): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun download(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadEntity)

    @Query(
        "UPDATE downloads SET status = :status, bytesDownloaded = :bytesDownloaded, " +
            "totalBytes = :totalBytes, percentDownloaded = :percentDownloaded, " +
            "errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun updateStatus(
        id: String,
        status: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        percentDownloaded: Int,
        errorMessage: String?,
        updatedAt: Long,
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM downloads WHERE mediaId = :mediaId")
    suspend fun deleteForMedia(mediaId: String)
}
