package com.darkflix.tv.download

import com.darkflix.tv.data.local.DownloadDao
import com.darkflix.tv.data.local.DownloadEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory [DownloadDao] with the same ordering rules as the Room queries. */
class FakeDownloadDao : DownloadDao {
    private val state = MutableStateFlow<Map<String, DownloadEntity>>(emptyMap())
    val rows: List<DownloadEntity> get() = state.value.values.toList()

    override fun downloads(): Flow<List<DownloadEntity>> = state.map { rows ->
        rows.values.sortedWith(
            compareByDescending<DownloadEntity> { it.createdAt }
                .thenBy { it.seasonNumber ?: 0 }
                .thenBy { it.episodeNumber ?: 0 },
        )
    }

    override fun downloadsForMedia(mediaId: String): Flow<List<DownloadEntity>> = state.map { rows ->
        rows.values.filter { it.mediaId == mediaId }
            .sortedWith(compareBy<DownloadEntity> { it.seasonNumber ?: 0 }.thenBy { it.episodeNumber ?: 0 })
    }

    override suspend fun download(id: String): DownloadEntity? = state.value[id]

    override suspend fun all(): List<DownloadEntity> = state.value.values.toList()

    override suspend fun upsert(item: DownloadEntity) {
        state.value = state.value + (item.id to item)
    }

    override suspend fun updateStatus(
        id: String,
        status: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        percentDownloaded: Int,
        errorMessage: String?,
        updatedAt: Long,
    ) {
        val current = state.value[id] ?: return
        state.value = state.value + (
            id to current.copy(
                status = status,
                bytesDownloaded = bytesDownloaded,
                totalBytes = totalBytes,
                percentDownloaded = percentDownloaded,
                errorMessage = errorMessage,
                updatedAt = updatedAt,
            )
        )
    }

    override suspend fun delete(id: String) {
        state.value = state.value - id
    }

    override suspend fun deleteForMedia(mediaId: String) {
        state.value = state.value.filterValues { it.mediaId != mediaId }
    }
}

/** Records what the repository hands to the platform engine. */
class FakeDownloadEngine : DownloadEngine {
    val enqueued = mutableListOf<DownloadTask>()
    val removed = mutableListOf<String>()
    val paused = mutableListOf<String>()
    val resumed = mutableListOf<String>()
    val discarded = mutableListOf<String>()
    var freeBytes = Long.MAX_VALUE

    override fun availableBytes(): Long = freeBytes

    override fun discardContent(id: String) {
        discarded += id
    }

    override fun enqueue(task: DownloadTask) {
        enqueued += task
    }

    override fun remove(id: String) {
        removed += id
    }

    override fun pause(id: String) {
        paused += id
    }

    override fun resume(id: String) {
        resumed += id
    }
}
