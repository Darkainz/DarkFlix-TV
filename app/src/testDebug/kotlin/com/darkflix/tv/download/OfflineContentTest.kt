package com.darkflix.tv.download

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Downloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Answers each address with its file; an unknown one fails like a dead link. */
    private class Files(private val files: Map<String, String>, private val redirect: String? = null) : DataSource {
        private var bytes = ByteArray(0)
        private var position = 0
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            bytes = files[dataSpec.uri.toString()]?.toByteArray() ?: throw IOException("404")
            position = dataSpec.position.toInt()
            uri = redirect?.let(Uri::parse) ?: dataSpec.uri
            return (bytes.size - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= bytes.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, bytes.size - position)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun getUri(): Uri? = uri

        override fun close() = Unit
    }

    private fun read(source: DataSource, url: String): String {
        source.open(DataSpec(Uri.parse(url)))
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(7)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, count)
        }
        return out.toString()
    }

    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=5000,RESOLUTION=1920x1080
        high.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1000,RESOLUTION=854x480
        low.m3u8
    """.trimIndent()

    @Test
    fun `a playlist is filtered whatever its address and keeps where it was served from`() {
        val url = "https://a.example/api/manifest"
        val source = ManifestFilterDataSource(Files(mapOf(url to master), redirect = "https://cdn.example/v/x"), 480)

        val text = read(source, url)

        assertTrue("low.m3u8" in text)
        assertTrue("high.m3u8" !in text)
        assertEquals("https://cdn.example/v/x", source.uri.toString())
    }

    @Test
    fun `segments stream through untouched`() {
        val files = mapOf("https://a.example/seg" to "0123456789abcdefghij", "https://a.example/tiny" to "abc")
        for ((url, content) in files) {
            assertEquals(content, read(ManifestFilterDataSource(Files(files), 480), url))
            assertEquals(content, read(ManifestFilterDataSource(Files(files), 480, dash = true), url))
        }
    }

    private class Video : Downloader {
        var removed = false
        override fun download(progressListener: Downloader.ProgressListener?) = Unit
        override fun cancel() = Unit
        override fun remove() {
            removed = true
        }
    }

    @Test
    fun `subtitles are kept with the video, a dead one is reported, and removal takes them`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val cache = SimpleCache(folder.newFolder(), NoOpCacheEvictor(), StandaloneDatabaseProvider(context))
        try {
            val files = mapOf("https://a.example/fr.vtt" to "WEBVTT\n\nbonjour")
            val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory { Files(files) }
            val video = Video()
            var missing = 0
            val downloader = SubtitledDownloader(
                video,
                listOf("https://a.example/dead.vtt", "https://a.example/fr.vtt"),
                cache,
                factory,
            ) { missing++ }

            downloader.download(null)

            assertEquals(1, missing)
            val offline = CacheDataSource.Factory().setCache(cache).createDataSource()
            assertEquals("WEBVTT\n\nbonjour", read(offline, "https://a.example/fr.vtt"))

            downloader.remove()
            assertTrue(video.removed)
            assertEquals(emptySet<String>(), cache.keys)
        } finally {
            cache.release()
        }
    }
}
