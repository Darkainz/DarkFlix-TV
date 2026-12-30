package com.darkflix.tv.download

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache

/** True when a download failed on the device's storage (full or unwritable), which no new link can fix. */
@OptIn(UnstableApi::class)
internal fun isStorageFailure(error: Throwable?): Boolean =
    generateSequence(error) { it.cause }
        .take(8)
        .any { it is Cache.CacheException || it.message?.contains("ENOSPC") == true }
