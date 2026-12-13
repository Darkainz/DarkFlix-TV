package com.darkflix.tv.data.search

import com.darkflix.tv.data.local.CacheDao
import com.darkflix.tv.data.local.CacheEntryEntity

class RoomAnimeSearchCache(
    private val cacheDao: CacheDao,
) : AnimeSearchCache {
    override suspend fun get(key: String, now: Long): String? =
        cacheDao.cachedPayload(key, now)

    override suspend fun put(key: String, payload: String, expiresAt: Long) {
        cacheDao.deleteExpiredCachedPayloads(System.currentTimeMillis())
        cacheDao.cachePayload(
            CacheEntryEntity(
                key = key,
                payload = payload,
                expiresAt = expiresAt,
            ),
        )
    }

    override suspend fun remove(key: String) {
        cacheDao.deleteCachedPayload(key)
    }
}
