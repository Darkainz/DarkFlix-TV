package com.darkflix.tv.download

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayOutputStream

/**
 * Sits between the cache writer and the network for HLS downloads. When the requested URL is a
 * multivariant playlist (.m3u8 read from its first byte), it is fetched once, rewritten by
 * [HlsPlaylistFilter] to the chosen height without I-frame playlists, and those bytes are served —
 * so the shared cache holds a master playlist pointing only at the variant that was downloaded.
 * Every other request (media playlists, segments, keys) is passed straight through to [upstream].
 */
@OptIn(UnstableApi::class)
internal class HlsMasterFilterDataSource(
    private val upstream: DataSource,
    private val targetHeight: Int?,
) : DataSource {
    private var served: ByteArrayDataSource? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        if (!isPlaylist(dataSpec)) return upstream.open(dataSpec)
        val full = dataSpec.buildUpon().setPosition(0L).setLength(C.LENGTH_UNSET.toLong()).build()
        val rawLength = upstream.open(full)
        val bytes = try {
            readAll(rawLength)
        } catch (error: Exception) {
            upstream.close()
            throw error
        }
        upstream.close()
        val text = String(bytes, Charsets.UTF_8)
        // Signed Vidzy /hls/ links: keep s and e on every variant, segment and key URL.
        val signedText = VidzyHls.rewritePlaylist(text, dataSpec.uri.toString())
        val rewritten = HlsPlaylistFilter.selectVariant(signedText, targetHeight) ?: signedText
        val source = ByteArrayDataSource(rewritten.toByteArray(Charsets.UTF_8))
        served = source
        return source.open(dataSpec)
    }

    private fun isPlaylist(dataSpec: DataSpec): Boolean {
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) return false
        val path = dataSpec.uri.path.orEmpty().lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u") ||
            (dataSpec.uri.host?.contains("vidzy") == true && path.startsWith("/hls/"))
    }

    private fun readAll(knownLength: Long): ByteArray {
        val out = if (knownLength in 1..MAX_PLAYLIST_BYTES) ByteArrayOutputStream(knownLength.toInt()) else ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = upstream.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            total += read
            // A "playlist" larger than any real manifest is not one: keep its bytes as they are.
            if (total > MAX_PLAYLIST_BYTES) {
                out.write(buffer, 0, read)
                while (true) {
                    val more = upstream.read(buffer, 0, buffer.size)
                    if (more == C.RESULT_END_OF_INPUT) break
                    out.write(buffer, 0, more)
                }
                break
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        served?.read(buffer, offset, length) ?: upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = served?.uri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        val current = served
        served = null
        if (current != null) current.close() else upstream.close()
    }

    private companion object {
        /** Far above any real HLS playlist (the biggest multivariant lists are a few hundred KB). */
        const val MAX_PLAYLIST_BYTES = 4L * 1024 * 1024
    }
}

/** Serves an in-memory playlist response with DataSpec position/length support. */
@OptIn(UnstableApi::class)
private class ByteArrayDataSource(private val bytes: ByteArray) : DataSource {
    private var dataSpec: DataSpec? = null
    private var position = 0

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        position = dataSpec.position.toInt().coerceIn(0, bytes.size)
        val available = (bytes.size - position).toLong()
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(dataSpec.length, available)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val spec = dataSpec ?: return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        var remaining = bytes.size - position
        if (spec.length != C.LENGTH_UNSET.toLong()) {
            val consumed = position - spec.position
            remaining = minOf(remaining.toLong(), spec.length - consumed).toInt()
        }
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val count = minOf(length, remaining)
        System.arraycopy(bytes, position, buffer, offset, count)
        position += count
        return count
    }

    override fun getUri(): Uri? = dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun close() {
        dataSpec = null
    }
}
