package com.liliwatch.tv.data.search

import com.liliwatch.tv.data.local.AnimeSamaCacheEntity
import com.liliwatch.tv.data.local.LibraryDao

class RoomAnimeSearchCache(
    private val libraryDao: LibraryDao,
) : AnimeSearchCache {
    override suspend fun get(key: String, now: Long): String? =
        libraryDao.cachedPayload(key, now)

    override suspend fun put(key: String, payload: String, expiresAt: Long) {
        libraryDao.deleteExpiredCachedPayloads(System.currentTimeMillis())
        libraryDao.cachePayload(
            AnimeSamaCacheEntity(
                key = key,
                payload = payload,
                expiresAt = expiresAt,
            ),
        )
    }

    override suspend fun remove(key: String) {
        libraryDao.deleteCachedPayload(key)
    }
}
