package com.darkflix.tv.download

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.offline.Downloader
import java.io.IOException

/**
 * [video], then its external subtitle files into the same cache, under the addresses the offline player
 * asks for. A subtitle that cannot be fetched does not fail the download: [onMissing] says so instead.
 */
@OptIn(UnstableApi::class)
internal class SubtitledDownloader(
    private val video: Downloader,
    private val subtitles: List<String>,
    private val cache: Cache,
    private val cacheFactory: CacheDataSource.Factory,
    private val onMissing: () -> Unit,
) : Downloader {
    @Volatile
    private var canceled = false

    @Volatile
    private var writer: CacheWriter? = null

    override fun download(progressListener: Downloader.ProgressListener?) {
        video.download(progressListener)
        var missing = false
        for (url in subtitles) {
            val current = CacheWriter(cacheFactory.createDataSourceForDownloading(), DataSpec(Uri.parse(url)), null, null)
            writer = current
            if (canceled) return
            try {
                current.cache()
            } catch (error: IOException) {
                if (canceled) throw error
                Log.w("DarkFlixDownload", "Subtitles left out: ${error.javaClass.simpleName}")
                cache.removeResource(url)
                missing = true
            }
        }
        if (missing) onMissing()
    }

    override fun cancel() {
        canceled = true
        writer?.cancel()
        video.cancel()
    }

    override fun remove() {
        video.remove()
        subtitles.forEach(cache::removeResource)
    }
}
