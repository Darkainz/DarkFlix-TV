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
 * Sits between the cache writer and the network for HLS and DASH downloads. A manifest (recognised by its
 * first bytes, whatever its address) is fetched once and rewritten by [HlsPlaylistFilter] or
 * [DashManifestFilter] to the chosen height, so the shared cache holds a manifest naming only what was
 * downloaded. Every other request (segments, keys, subtitles) is streamed through from [upstream].
 */
@OptIn(UnstableApi::class)
internal class ManifestFilterDataSource(
    private val upstream: DataSource,
    private val targetHeight: Int?,
    private val dash: Boolean = false,
    private val language: String? = null,
) : DataSource {
    private var served: ByteArrayDataSource? = null

    /** The first bytes of a response that is not a manifest, read to find that out and handed back first. */
    private var head = ByteArray(0)
    private var headPosition = 0

    /** Where the manifest was served from, after redirects: its relative addresses start there. */
    private var servedFrom: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        head = ByteArray(0)
        headPosition = 0
        val length = upstream.open(dataSpec)
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) return length
        val manifest = try {
            head = readUpTo(if (dash) DASH_HEAD_BYTES else HLS_HEAD_BYTES)
            if (isManifest(head)) head + readUpTo(MAX_MANIFEST_BYTES) else null
        } catch (error: Exception) {
            upstream.close()
            throw error
        }
        // A "manifest" larger than any real one is not one: its bytes are kept as they are.
        if (manifest == null || manifest.size > MAX_MANIFEST_BYTES) {
            if (manifest != null) head = manifest
            return length
        }
        head = ByteArray(0)
        servedFrom = upstream.uri
        upstream.close()
        val source = ByteArrayDataSource(
            if (dash) {
                DashManifestFilter.rewriteForDownload(manifest, targetHeight, language)
            } else {
                HlsPlaylistFilter.rewriteForDownload(manifest, dataSpec.uri.toString(), targetHeight, language)
            },
        )
        served = source
        return source.open(dataSpec)
    }

    private fun isManifest(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        return if (dash) DASH_ROOT.containsMatchIn(text) else text.startsWith("#EXTM3U")
    }

    private fun readUpTo(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val read = upstream.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        // One byte past the limit tells a response that was cut from one that ends there.
        if (out.size() == limit && limit == MAX_MANIFEST_BYTES) {
            val read = upstream.read(buffer, 0, 1)
            if (read > 0) out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        served?.let { return it.read(buffer, offset, length) }
        if (headPosition < head.size && length > 0) {
            val count = minOf(length, head.size - headPosition)
            head.copyInto(buffer, offset, headPosition, headPosition + count)
            headPosition += count
            return count
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = if (served != null) servedFrom else upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        val current = served
        served = null
        head = ByteArray(0)
        if (current != null) current.close() else upstream.close()
    }

    private companion object {
        /** A byte order mark and `#EXTM3U`. */
        const val HLS_HEAD_BYTES = 10

        /** Room for the XML declaration and comments ahead of the MPD root. */
        const val DASH_HEAD_BYTES = 4 * 1024
        val DASH_ROOT = Regex("""<(?:[A-Za-z0-9_]+:)?MPD[\s>]""")

        /** Far above any real manifest (the biggest multivariant lists are a few hundred KB). */
        const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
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
