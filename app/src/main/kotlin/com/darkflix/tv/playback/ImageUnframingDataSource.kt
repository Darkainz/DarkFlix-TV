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

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri.toString()
        // Media3 resumes a segment cut short from where it got to, counted in the bytes handed out: that
        // place is moved back into the framed response, at the start of its block.
        resumeOf(uri, dataSpec.position)?.let { range -> return openResumed(dataSpec, range) }
        val length = upstream.open(dataSpec)
        val opened = ImageFramingRemover(upstream::read)
        remover = opened
        if (!opened.isFramed()) return length
        remember(FramedRange(uri, dataSpec.position, length))
        return if (length == C.LENGTH_UNSET.toLong()) length else ImageFramingRemover.unframedLength(length)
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
        return if (range.rawLength == unset) unset else ImageFramingRemover.unframedLength(range.rawLength) - done
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = checkNotNull(remover) { "Not opened" }.read(buffer, offset, length)
        return if (read == ImageFramingRemover.END) C.RESULT_END_OF_INPUT else read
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
