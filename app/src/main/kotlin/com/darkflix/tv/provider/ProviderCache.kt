package com.darkflix.tv.provider

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * String key/value cache with expiry, shared by the [ProviderManager] and the providers.
 * Keys must be namespaced (`search:v1:…`, `tmdb:…`) and versioned so a format change invalidates them.
 */
interface ProviderCache {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String, ttlMillis: Long)
    suspend fun remove(key: String)
    suspend fun clear()
}

/** Persistent cache storage (Room in the app, a map in tests). */
interface PersistentCacheStore {
    suspend fun read(key: String, now: Long): String?
    suspend fun write(key: String, value: String, expiresAt: Long)
    suspend fun delete(key: String)
    suspend fun deleteExpired(now: Long)
    suspend fun deleteAll()
}

/**
 * Two-level cache: a bounded in-memory LRU in front of a persistent store.
 * Memory hits avoid disk reads during scrolling; the persistent level survives restarts.
 */
class TwoLevelProviderCache(
    private val store: PersistentCacheStore?,
    private val maxMemoryEntries: Int = 200,
    private val clock: () -> Long = System::currentTimeMillis,
) : ProviderCache {
    private data class Entry(val value: String, val expiresAt: Long)

    private val mutex = Mutex()
    private val memory = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxMemoryEntries
    }
    private var writesSincePurge = 0

    override suspend fun get(key: String): String? {
        val now = clock()
        mutex.withLock {
            val entry = memory[key]
            if (entry != null) {
                if (entry.expiresAt > now) return entry.value
                memory.remove(key)
            }
        }
        val persisted = runCatching { store?.read(key, now) }.getOrNull() ?: return null
        mutex.withLock { memory[key] = Entry(persisted, now + MEMORY_REFILL_TTL) }
        return persisted
    }

    override suspend fun put(key: String, value: String, ttlMillis: Long) {
        val now = clock()
        val expiresAt = now + ttlMillis
        val purge = mutex.withLock {
            memory[key] = Entry(value, expiresAt)
            writesSincePurge++
            (writesSincePurge >= PURGE_EVERY_WRITES).also { if (it) writesSincePurge = 0 }
        }
        runCatching {
            store?.write(key, value, expiresAt)
            if (purge) store?.deleteExpired(now)
        }
    }

    override suspend fun remove(key: String) {
        mutex.withLock { memory.remove(key) }
        runCatching { store?.delete(key) }
    }

    override suspend fun clear() {
        mutex.withLock { memory.clear() }
        runCatching { store?.deleteAll() }
    }

    private companion object {
        /** A value reloaded from disk is kept in memory briefly; its real expiry stays on disk. */
        const val MEMORY_REFILL_TTL = 5 * 60_000L
        const val PURGE_EVERY_WRITES = 50
    }
}
