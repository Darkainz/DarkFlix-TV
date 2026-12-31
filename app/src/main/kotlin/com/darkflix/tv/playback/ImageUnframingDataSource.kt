package com.darkflix.tv.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * [upstream] with image marker blocks left out (see [ImageFramingRemover]). The first block is read on
 * open, so the length reported is the one handed out: Media3 plans its byte ranges from it.
 *
 * Shared by the player and the offline downloader so a kept stream holds the unframed bytes Media3
 * can read back from the cache.
 */
@OptIn(UnstableApi::class)
internal class ImageUnframingDataSource(private val upstream: DataSource) : DataSource {
    private var remover: ImageFramingRemover? = null

    /** Bytes still to hand out when a resume asked for a set length. */
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri.toString()
        // Media3 resumes a segment cut short from where it got to, counted in the bytes handed out: that
        // place is moved back into the framed response, at the start of its block.
        remaining = C.LENGTH_UNSET.toLong()
        resumeOf(uri, dataSpec.position)?.let { range -> return openResumed(dataSpec, range) }
        // A segment partly in the cache after a restart was never opened here: its start tells.
        if (dataSpec.position > 0) framedFromStart(dataSpec)?.let { range -> return openResumed(dataSpec, range) }
        val length = upstream.open(dataSpec)
        val opened = ImageFramingRemover(upstream::read)
        remover = opened
        if (!opened.isFramed()) return length
        remember(FramedRange(uri, dataSpec.position, length))
        return if (length == C.LENGTH_UNSET.toLong()) length else ImageFramingRemover.unframedLength(length)
    }

    /** The framed file behind [dataSpec], read from its first block; null when it has no image layout. */
    private fun framedFromStart(dataSpec: DataSpec): FramedRange? {
        val uri = dataSpec.uri.toString()
        if (synchronized(ranges) { uri in plain }) return null
        val whole = dataSpec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build()
        val length = upstream.open(whole)
        val framed = try {
            ImageFramingRemover(upstream::read).isFramed()
        } finally {
            upstream.close()
        }
        if (framed) return FramedRange(uri, 0, length).also(::remember)
        rememberPlain(uri)
        return null
    }

    private fun openResumed(dataSpec: DataSpec, range: FramedRange): Long {
        val done = dataSpec.position - range.start
        val blockStart = ImageFramingRemover.framedOffset(done - done % ImageFramingRemover.CHUNK)
        val unset = C.LENGTH_UNSET.toLong()
        val rawLength = if (range.rawLength == unset) unset else range.rawLength - blockStart
        upstream.open(dataSpec.buildUpon().setPosition(range.start + blockStart).setLength(rawLength).build())
        val opened = ImageFramingRemover(upstream::read, knownFramed = true)
        remover = opened
        var skip = (done % ImageFramingRemover.CHUNK).toInt()
        val scratch = ByteArray(minOf(skip, 16_384).coerceAtLeast(1))
        while (skip > 0) {
            val read = opened.read(scratch, 0, minOf(skip, scratch.size))
            if (read == ImageFramingRemover.END) break
            skip -= read
        }
        val left = if (range.rawLength == unset) unset else ImageFramingRemover.unframedLength(range.rawLength) - done
        if (dataSpec.length == unset) return left
        remaining = if (left == unset) dataSpec.length else minOf(dataSpec.length, left)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0L && length > 0) return C.RESULT_END_OF_INPUT
        val asked = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), remaining).toInt()
        val read = checkNotNull(remover) { "Not opened" }.read(buffer, offset, asked)
        if (read == ImageFramingRemover.END) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= read
        return read
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        remover = null
        upstream.close()
    }

    /** A framed response already opened: [start] and [rawLength] as asked of the server. */
    private data class FramedRange(val uri: String, val start: Long, val rawLength: Long)

    private companion object {
        /** The last framed responses opened; a resume always follows its own segment closely. */
        private val ranges = ArrayDeque<FramedRange>()
        private const val KEPT_RANGES = 64

        /** Files found to have no image layout, so a byte-range playlist is checked once per file. */
        private val plain = LinkedHashSet<String>()

        fun rememberPlain(uri: String) = synchronized(ranges) {
            plain.add(uri)
            while (plain.size > KEPT_RANGES) plain.remove(plain.first())
        }

        fun remember(range: FramedRange) = synchronized(ranges) {
            ranges.remove(range)
            ranges.addLast(range)
            while (ranges.size > KEPT_RANGES) ranges.removeFirst()
        }

        /** The framed response [position] is a resume inside, counted in bytes handed out. */
        fun resumeOf(uri: String, position: Long): FramedRange? = synchronized(ranges) {
            ranges.lastOrNull { range ->
                range.uri == uri && position > range.start &&
                    (range.rawLength == C.LENGTH_UNSET.toLong() ||
                        position < range.start + ImageFramingRemover.unframedLength(range.rawLength))
            }
        }
    }
}
