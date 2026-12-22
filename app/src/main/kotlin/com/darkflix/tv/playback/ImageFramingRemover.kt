package com.darkflix.tv.playback

/**
 * Some hosts store HLS segments inside image files: every [CHUNK] bytes of video, the file holds a
 * [MARKER]-byte JPEG comment block (FF FE, a length, then zeros). Browsers' players drop those blocks before
 * parsing; this does the same for Media3. A response that does not show that layout is passed through as it is.
 *
 * [upstream] reads like [java.io.InputStream.read]: bytes read, or -1 at the end.
 */
class ImageFramingRemover(
    private val upstream: (target: ByteArray, offset: Int, length: Int) -> Int,
    /** True when the response is already known to start at a block of the image layout (a resumed read). */
    knownFramed: Boolean = false,
) {
    private val block = ByteArray(CHUNK + MARKER)
    private var blockSize = 0
    private var blockPos = 0

    /** Bytes of [block] that are video; the rest of it is a marker block left out. */
    private var blockEnd = 0
    private var framed: Boolean? = if (knownFramed) true else null
    private var upstreamEnded = false

    /** Whether the response has the image layout; reads its first block if that is not known yet. */
    fun isFramed(): Boolean {
        if (framed == null) nextBlock()
        return framed == true
    }

    /** Like [java.io.InputStream.read]: bytes copied into [target], or -1 once the response ends. */
    fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (blockPos >= blockEnd) {
            if (framed == false && blockPos >= blockSize) return pull(target, offset, length)
            if (!nextBlock()) return END
        }
        val count = minOf(length, blockEnd - blockPos)
        System.arraycopy(block, blockPos, target, offset, count)
        blockPos += count
        return count
    }

    /** Reads the next block; false once nothing is left. */
    private fun nextBlock(): Boolean {
        if (upstreamEnded) {
            if (framed == null) framed = false
            return false
        }
        blockSize = 0
        while (blockSize < block.size) {
            val read = upstream(block, blockSize, block.size - blockSize)
            if (read <= 0) {
                upstreamEnded = true
                break
            }
            blockSize += read
        }
        blockPos = 0
        if (framed == null) framed = blockSize == block.size && isMarkerBlock()
        // Without the layout the whole block is data, and the rest of the response streams through.
        blockEnd = if (framed == true) minOf(blockSize, CHUNK) else blockSize
        return blockSize > 0
    }

    private fun isMarkerBlock(): Boolean {
        if (block[CHUNK].toInt() and 0xFF != 0xFF || block[CHUNK + 1].toInt() and 0xFF != 0xFE) return false
        return (CHUNK + 4 until CHUNK + MARKER).all { block[it].toInt() == 0 }
    }

    private fun pull(target: ByteArray, offset: Int, length: Int): Int {
        if (upstreamEnded) return END
        val read = upstream(target, offset, length)
        if (read <= 0) {
            upstreamEnded = true
            return END
        }
        return read
    }

    companion object {
        const val END = -1

        /** Bytes handed out for a framed response of [responseLength] bytes: every marker block is left out. */
        fun unframedLength(responseLength: Long): Long {
            if (responseLength <= 0) return responseLength
            val blocks = (responseLength + CHUNK + MARKER - 1) / (CHUNK + MARKER)
            val last = responseLength - (blocks - 1) * (CHUNK + MARKER)
            return (blocks - 1) * CHUNK + minOf(last, CHUNK.toLong())
        }

        /** Where the [unframed]-th byte handed out sits in the framed response. */
        fun framedOffset(unframed: Long): Long = unframed / CHUNK * (CHUNK + MARKER) + unframed % CHUNK

        /** Video bytes between two marker blocks: 347 MPEG-TS packets' worth. */
        const val CHUNK = 188 * 347
        const val MARKER = 188
    }
}
