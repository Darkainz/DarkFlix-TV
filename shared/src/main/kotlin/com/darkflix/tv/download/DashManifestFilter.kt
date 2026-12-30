package com.darkflix.tv.download

import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.SourceRanking
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * The DASH counterpart of [HlsPlaylistFilter]: Media3 downloads every representation a manifest lists, so
 * the manifest stored with a download lists one video representation (of the chosen height) and the best
 * audio one of each audio set. Trick-play and thumbnail sets are left out, and so are the French audio
 * sets of a VOSTFR download when another audio exists. The offline player reads that manifest back, so
 * it only asks for what was downloaded.
 */
object DashManifestFilter {
    /** The manifest to store, or [bytes] as they are when they are not an MPD or cannot be read. */
    fun rewriteForDownload(bytes: ByteArray, targetHeight: Int?, language: String? = null): ByteArray = runCatching {
        val document = ManifestParsing.secureFactory().newDocumentBuilder()
            .parse(InputSource(ByteArrayInputStream(bytes)))
        val root = document.documentElement
        if (root == null || root.tag() != "MPD") return bytes
        val subtitled = SourceMetadataParser.canonicalLanguageTag(language) == SourceMetadataParser.VOSTFR
        root.children("Period").forEach { period -> filterPeriod(period, targetHeight, subtitled) }
        ByteArrayOutputStream().also { out ->
            TransformerFactory.newInstance().newTransformer().transform(DOMSource(document), StreamResult(out))
        }.toByteArray()
    }.getOrDefault(bytes)

    private class Video(val set: Element, val representation: Element, val height: Int, val bandwidth: Long)

    private fun filterPeriod(period: Element, targetHeight: Int?, subtitled: Boolean) {
        val videos = mutableListOf<Video>()
        val audios = mutableListOf<Element>()
        period.children("AdaptationSet").forEach { set ->
            val representations = set.children("Representation")
            val type = (
                listOf(set.getAttribute("contentType"), set.getAttribute("mimeType")) +
                    representations.map { it.getAttribute("mimeType") }
                ).firstOrNull { it.isNotBlank() }?.substringBefore('/')?.lowercase().orEmpty()
            when {
                type == "image" || set.isTrickPlay() -> period.removeChild(set)
                type == "audio" -> {
                    audios += set
                    representations.sortedByDescending { it.bandwidth() }.drop(1).forEach { set.removeChild(it) }
                }
                type == "video" || representations.any { it.pictureHeight(set) > 0 } -> representations.forEach {
                    videos += Video(set, it, it.pictureHeight(set), it.bandwidth())
                }
            }
        }
        // The player's default language is French: it would play the dub over the subtitled version.
        if (subtitled && audios.any { !it.isFrench() }) {
            audios.filter { it.isFrench() }.forEach { period.removeChild(it) }
        }
        val kept = HlsPlaylistFilter.chooseByHeight(videos, targetHeight, { it.height }, { it.bandwidth })
            ?: videos.maxByOrNull { it.bandwidth }
            ?: return
        videos.filter { it !== kept }.forEach { it.set.removeChild(it.representation) }
        videos.map { it.set }.distinct().filter { it !== kept.set }.forEach { period.removeChild(it) }
    }

    private fun Element.isFrench(): Boolean =
        PlaybackFormatting.normalizeLanguage(getAttribute("lang").ifBlank { getAttribute("xml:lang") }) == "fr"

    private fun Element.isTrickPlay(): Boolean = (children("EssentialProperty") + children("SupplementalProperty"))
        .any { it.getAttribute("schemeIdUri").contains("trickmode", ignoreCase = true) }

    private fun Element.number(name: String): Int = getAttribute(name).trim().toIntOrNull() ?: 0

    private fun Element.pictureHeight(set: Element): Int {
        val height = number("height").takeIf { it > 0 } ?: set.number("height")
        val width = number("width").takeIf { it > 0 } ?: set.number("width")
        return if (height > 0) SourceRanking.pictureHeight(width, height) else 0
    }

    private fun Element.bandwidth(): Long = getAttribute("bandwidth").trim().toLongOrNull() ?: 0L

    private fun Element.tag(): String = tagName.substringAfter(':')

    private fun Element.children(tag: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.filter { it.tag() == tag }
    }
}
