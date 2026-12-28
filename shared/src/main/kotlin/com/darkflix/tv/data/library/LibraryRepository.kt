package com.darkflix.tv.data.library

import com.darkflix.tv.data.local.FavoriteEntity
import com.darkflix.tv.data.local.LibraryDao
import com.darkflix.tv.data.local.MediaSnapshotEntity
import com.darkflix.tv.data.local.RecentlyViewedEntity
import com.darkflix.tv.data.local.SearchHistoryEntity
import com.darkflix.tv.data.local.WatchProgressEntity
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext

/** Saved playback position of a movie or an episode. */
data class WatchProgress(
    val key: String,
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
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val remainingMs: Long get() = (durationMs - positionMs).coerceAtLeast(0)

    /** Where playback should start: the saved position, or 0 when finished or barely started. */
    val resumePositionMs: Long get() = if (completed || positionMs < MIN_RESUME_MS) 0L else positionMs

    companion object {
        const val MIN_RESUME_MS = 30_000L
    }
}

/** A title with its latest progress, for "Continuer à regarder" and the history. */
data class ContinueWatchingItem(
    val media: Media,
    val progress: WatchProgress,
)

/**
 * The user's personal library: snapshots of known titles, favorites, recently viewed titles,
 * playback progress and recent searches. Everything works offline from Room.
 *
 * It is also the app-wide registry of titles: every title the user can open is first passed to
 * [remember], so a navigation entry can be restored by id after process death.
 */
class LibraryRepository(
    private val dao: LibraryDao,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where the listed titles are decoded, off the collector's thread. Tests on virtual time pass an empty context. */
    private val decodeContext: CoroutineContext = Dispatchers.Default,
) {
    private val memoryLock = Mutex()
    private val memory = LinkedHashMap<String, Media>()

    // ------------------------------------------------------------ titles

    /** Registers [media] for this session and persists a light snapshot of it. */
    suspend fun remember(media: Media) {
        memoryLock.withLock {
            val known = memory.remove(media.id)
            // Never replace loaded seasons with an item that has none (search results are shallow).
            memory[media.id] = if (known != null && media.seasons.isEmpty() && known.seasons.isNotEmpty()) {
                media.copy(seasons = known.seasons)
            } else {
                media
            }
            while (memory.size > MAX_MEMORY_TITLES) memory.remove(memory.keys.first())
        }
        runCatching { encode(media) }.getOrNull()?.let { payload ->
            dao.upsertSnapshot(MediaSnapshotEntity(media.id, payload, clock()))
        }
    }

    suspend fun rememberAll(items: List<Media>) = items.forEach { remember(it) }

    /** The richest known version of a title: session memory first, then the persisted snapshot. */
    suspend fun media(mediaId: String): Media? =
        memoryLock.withLock { memory[mediaId] } ?: dao.snapshot(mediaId)?.let(::decode)

    // ------------------------------------------------------------ favorites

    val favorites: Flow<List<Media>> =
        dao.favoritePayloads().map { list -> list.mapNotNull(::decode) }.flowOn(decodeContext)

    val favoriteIds: Flow<Set<String>> = dao.favoriteIds().map { it.toSet() }

    fun isFavorite(mediaId: String): Flow<Boolean> = favoriteIds.map { mediaId in it }

    /** Adds or removes [media]; returns the new state. Reads the database, not a stale UI value. */
    suspend fun toggleFavorite(media: Media): Boolean {
        remember(media)
        return if (dao.isFavorite(media.id)) {
            dao.removeFavorite(media.id)
            false
        } else {
            dao.setFavorite(FavoriteEntity(media.id, clock()))
            true
        }
    }

    // ------------------------------------------------------------ recently viewed

    suspend fun markViewed(media: Media) {
        remember(media)
        dao.markViewed(RecentlyViewedEntity(media.id, clock()))
    }

    fun recentlyViewed(limit: Int = 30): Flow<List<Media>> =
        dao.recentlyViewedPayloads(limit).map { list -> list.mapNotNull(::decode) }.flowOn(decodeContext)

    suspend fun clearRecentlyViewed() = dao.clearRecentlyViewed()

    // ------------------------------------------------------------ progress

    suspend fun saveProgress(
        media: Media,
        season: Season?,
        episode: Episode?,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (durationMs <= 0 || positionMs < 0) return
        // The "credits" rule only applies to long content: a short clip is not finished at 0 s.
        val completed = positionMs >= durationMs * COMPLETED_FRACTION ||
            (durationMs >= LONG_CONTENT_MS && durationMs - positionMs < COMPLETED_REMAINING_MS)
        val seasonNumber = season?.number ?: episode?.seasonNumber
        remember(media)
        dao.upsertProgress(
            WatchProgressEntity(
                key = progressKey(media.id, seasonNumber, episode?.number),
                mediaId = media.id,
                seasonId = season?.id,
                episodeId = episode?.id,
                seasonNumber = seasonNumber,
                episodeNumber = episode?.number,
                episodeTitle = episode?.title,
                positionMs = positionMs,
                durationMs = durationMs,
                completed = completed,
                updatedAt = clock(),
            ),
        )
    }

    suspend fun progress(mediaId: String, seasonNumber: Int?, episodeNumber: Int?): WatchProgress? =
        dao.progress(progressKey(mediaId, seasonNumber, episodeNumber))?.toDomain()

    fun progressForMedia(mediaId: String): Flow<List<WatchProgress>> =
        dao.progressForMedia(mediaId).map { rows -> rows.map { it.toDomain() } }

    /** Titles with an unfinished movie or episode, newest first. */
    val continueWatching: Flow<List<ContinueWatchingItem>> =
        latestWithMedia().map { items -> items.filterNot { it.progress.completed } }

    /** Every title played, newest first, finished or not. */
    val history: Flow<List<ContinueWatchingItem>> = latestWithMedia()

    private fun latestWithMedia(): Flow<List<ContinueWatchingItem>> =
        dao.latestProgressPerMedia(HISTORY_LIMIT).map { rows ->
            rows.mapNotNull { row ->
                val media = media(row.mediaId) ?: return@mapNotNull null
                ContinueWatchingItem(media, row.toDomain())
            }
        }.flowOn(decodeContext)

    suspend fun clearHistory() = dao.clearProgress()

    suspend fun clearProgress(mediaId: String) = dao.clearProgressForMedia(mediaId)

    // ------------------------------------------------------------ searches

    suspend fun recordSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length >= 2) dao.recordSearch(SearchHistoryEntity(trimmed, clock()))
    }

    fun recentSearches(limit: Int = 10): Flow<List<String>> = dao.recentSearches(limit)

    suspend fun clearSearchHistory() = dao.clearSearchHistory()

    // ------------------------------------------------------------ helpers

    private fun encode(media: Media): String = json.encodeToString(
        Media.serializer(),
        media.copy(seasons = emptyList(), cast = media.cast.take(MAX_SNAPSHOT_CAST)),
    )

    private fun decode(payload: String): Media? =
        runCatching { json.decodeFromString(Media.serializer(), payload) }.getOrNull()

    private fun WatchProgressEntity.toDomain() = WatchProgress(
        key = key,
        mediaId = mediaId,
        seasonId = seasonId,
        episodeId = episodeId,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        positionMs = positionMs,
        durationMs = durationMs,
        completed = completed,
        updatedAt = updatedAt,
    )

    companion object {
        const val COMPLETED_FRACTION = 0.92
        const val COMPLETED_REMAINING_MS = 90_000L
        const val LONG_CONTENT_MS = 15 * 60_000L
        private const val MAX_MEMORY_TITLES = 300
        private const val MAX_SNAPSHOT_CAST = 12
        private const val HISTORY_LIMIT = 60

        fun progressKey(mediaId: String, seasonNumber: Int?, episodeNumber: Int?): String =
            if (episodeNumber == null) mediaId else "$mediaId|S${seasonNumber ?: 0}|E$episodeNumber"
    }
}
