package com.darkflix.tv.playback

import com.darkflix.tv.playback.ImageFramingRemover.Companion.CHUNK
import com.darkflix.tv.playback.ImageFramingRemover.Companion.MARKER
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class ImageFramingRemoverTest {

    private fun video(size: Int, seed: Int = 7) = ByteArray(size) { ((it * 31 + seed) % 251).toByte() }

    /** A JPEG comment block: FF FE, the length of what follows, then zeros. */
    private fun marker(following: Int): ByteArray = ByteArray(MARKER).also {
        it[0] = 0xFF.toByte()
        it[1] = 0xFE.toByte()
        val length = following + MARKER - 2
        it[2] = (length ushr 8).toByte()
        it[3] = length.toByte()
    }

    /** [data] stored the way image hosts store it: a marker block after every [CHUNK] bytes. */
    private fun framed(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var position = 0
        while (position < data.size) {
            val count = minOf(CHUNK, data.size - position)
            out.write(data, position, count)
            position += count
            if (position < data.size) out.write(marker(minOf(CHUNK, data.size - position)))
        }
        return out.toByteArray()
    }

    /** Everything the remover hands out for [input], read [chunk] bytes at a time from an upstream giving [served] at most. */
    private fun unframe(input: ByteArray, chunk: Int = 4096, served: Int = 1500, knownFramed: Boolean = false): ByteArray {
        var position = 0
        val remover = ImageFramingRemover(knownFramed = knownFramed, upstream = { target, offset, length ->
            if (position >= input.size) {
                -1
            } else {
                val count = minOf(length, served, input.size - position)
                System.arraycopy(input, position, target, offset, count)
                position += count
                count
            }
        })
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(chunk)
        while (true) {
            val read = remover.read(buffer, 0, buffer.size)
            if (read == ImageFramingRemover.END) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    @Test
    fun `marker blocks are left out of a segment stored in an image`() {
        val data = video(CHUNK * 3 + 12_345)

        assertArrayEquals(data, unframe(framed(data)))
        assertArrayEquals(data, unframe(framed(data), chunk = 65_536, served = 65_536))
        assertArrayEquals(data, unframe(framed(data), chunk = 7, served = 5))
    }

    @Test
    fun `the length handed out is known before reading`() {
        for (size in listOf(1, CHUNK - 1, CHUNK, CHUNK + 1, CHUNK * 2, CHUNK * 3 + 12_345)) {
            val raw = framed(video(size))
            org.junit.Assert.assertEquals(size.toLong(), ImageFramingRemover.unframedLength(raw.size.toLong()))
        }
    }

    @Test
    fun `a read resumed part way through gives the rest of the video`() {
        val data = video(CHUNK * 3 + 12_345)
        val raw = framed(data)
        for (done in listOf(1, 200_000, CHUNK - 1, CHUNK, CHUNK + 5, CHUNK * 3, CHUNK * 3 + 12_000)) {
            // Reopened at the start of the block holding byte [done]; the bytes before it in that block are skipped.
            val blockStart = ImageFramingRemover.framedOffset((done - done % CHUNK).toLong()).toInt()
            val rest = unframe(raw.copyOfRange(blockStart, raw.size), knownFramed = true)
            assertArrayEquals(data.copyOfRange(done, data.size), rest.copyOfRange(done % CHUNK, rest.size))
            org.junit.Assert.assertEquals(raw.size.toLong() - ImageFramingRemover.framedOffset(done.toLong()),
                (raw.size - blockStart - done % CHUNK).toLong())
        }
    }

    @Test
    fun `a segment that ends right at a marker block keeps all its data`() {
        val data = video(CHUNK * 2)

        assertArrayEquals(data, unframe(framed(data)))
    }

    @Test
    fun `MPEG-TS and responses without the layout pass through untouched`() {
        val ts = ByteArray(188 * 1000) { if (it % 188 == 0) 0x47 else (it % 97).toByte() }
        val plain = video(CHUNK * 2 + 500, seed = 3)
        val short = video(1_000)

        assertArrayEquals(ts, unframe(ts))
        assertArrayEquals(plain, unframe(plain))
        assertArrayEquals(short, unframe(short))
        assertArrayEquals(ByteArray(0), unframe(ByteArray(0)))
    }

    @Test
    fun `a block that only looks like a marker but holds data is not cut`() {
        val data = video(CHUNK * 2)
        data[CHUNK] = 0xFF.toByte()
        data[CHUNK + 1] = 0xFE.toByte()

        assertArrayEquals(data, unframe(data))
    }
}
