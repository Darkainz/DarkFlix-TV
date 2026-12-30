package com.darkflix.tv.playback

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageUnframingDataSourceTest {
    private val chunk = ImageFramingRemover.CHUNK
    private val video = ByteArray(chunk * 2 + 500) { (it % 251).toByte() }

    private fun framed(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var start = 0
        while (start < data.size) {
            val count = minOf(chunk, data.size - start)
            out.write(data, start, count)
            if (count == chunk) {
                val marker = ByteArray(ImageFramingRemover.MARKER)
                marker[0] = 0xFF.toByte()
                marker[1] = 0xFE.toByte()
                marker[3] = 0xBA.toByte()
                out.write(marker)
            }
            start += count
        }
        return out.toByteArray()
    }

    private class Server(private val bytes: ByteArray) : DataSource {
        private var position = 0
        private var end = 0
        private var uri: Uri? = null
        var opens = 0

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            opens++
            uri = dataSpec.uri
            position = dataSpec.position.toInt()
            end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) bytes.size else minOf(bytes.size, position + dataSpec.length.toInt())
            return (end - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - position)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun getUri(): Uri? = uri

        override fun close() = Unit
    }

    private fun readAll(source: DataSource, spec: DataSpec): Pair<Long, ByteArray> {
        val length = source.open(spec)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        source.close()
        return length to out.toByteArray()
    }

    private fun spec(url: String, position: Long, length: Long = C.LENGTH_UNSET.toLong()) =
        DataSpec.Builder().setUri(Uri.parse(url)).setPosition(position).setLength(length).build()

    /** After a restart nothing remembers the segment: the cache only holds its first unframed bytes. */
    @Test
    fun `a segment resumed by a new process is read from the right place`() {
        val done = chunk + 1234
        val source = ImageUnframingDataSource(Server(framed(video)))

        val (length, bytes) = readAll(source, spec("https://a.example/restart.png", done.toLong()))

        assertArrayEquals(video.copyOfRange(done, video.size), bytes)
        assertEquals((video.size - done).toLong(), length)
    }

    @Test
    fun `a resume asking for part of the segment gets only that part`() {
        val source = ImageUnframingDataSource(Server(framed(video)))

        val (length, bytes) = readAll(source, spec("https://a.example/part.png", 1000L, 300L))

        assertArrayEquals(video.copyOfRange(1000, 1300), bytes)
        assertEquals(300L, length)
    }

    @Test
    fun `a byte range of a plain file is asked for as it is and checked once`() {
        val server = Server(video)
        val source = ImageUnframingDataSource(server)

        val (_, first) = readAll(source, spec("https://a.example/plain.ts", 1880L, 188L))
        val (_, second) = readAll(source, spec("https://a.example/plain.ts", 3760L, 188L))

        assertArrayEquals(video.copyOfRange(1880, 2068), first)
        assertArrayEquals(video.copyOfRange(3760, 3948), second)
        assertEquals("one look at the start, then one request per range", 3, server.opens)
    }
}
