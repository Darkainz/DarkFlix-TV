package com.darkflix.tv.data.local

import com.darkflix.tv.provider.PersistentCacheStore

/** Room-backed persistent level of [com.darkflix.tv.provider.TwoLevelProviderCache]. */
class RoomCacheStore(
    private val cacheDao: CacheDao,
) : PersistentCacheStore {
    override suspend fun read(key: String, now: Long): String? = cacheDao.cachedPayload(key, now)

    override suspend fun write(key: String, value: String, expiresAt: Long) =
        cacheDao.cachePayload(CacheEntryEntity(key = key, payload = value, expiresAt = expiresAt))

    override suspend fun delete(key: String) = cacheDao.deleteCachedPayload(key)

    override suspend fun deleteExpired(now: Long) = cacheDao.deleteExpiredCachedPayloads(now)

    override suspend fun deleteAll() = cacheDao.deleteAll()
}
