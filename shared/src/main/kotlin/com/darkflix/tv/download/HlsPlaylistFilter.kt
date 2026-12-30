package com.darkflix.tv.download

/**
 * Rewrites an HLS multivariant (master) playlist so a download keeps only one quality: the variant
 * matching the chosen height (or the best one when [targetHeight] is null). I-frame playlists are
 * dropped too: they only feed seek previews and add hundreds of tiny segment requests.
 *
 * The rewritten playlist is what gets stored under the master URL in the shared cache, so the
 * offline player only sees — and plays — the variant that was actually downloaded.
 */
object HlsPlaylistFilter {
    private val RESOLUTION = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

    /**
     * Rewritten playlist, or null when [text] is not a multivariant playlist (a media playlist or
     * anything else), in which case it must be served untouched.
     */
    fun selectVariant(text: String, targetHeight: Int?): String? {
        if (!text.contains("#EXT-X-STREAM-INF")) return null
        val header = mutableListOf<String>()
        val variants = mutableListOf<Variant>()
        var pending: MutableList<String>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> Unit // dropped
                line.startsWith("#EXT-X-STREAM-INF") -> pending = mutableListOf(line)
                line.startsWith("#") -> {
                    val current = pending
                    if (current != null) current.add(line) else if (variants.isEmpty()) header.add(line)
                }
                else -> {
                    val current = pending
                    if (current != null) {
                        variants.add(Variant(current, line, heightOf(current.first())))
                        pending = null
                    }
                }
            }
        }
        if (variants.isEmpty()) return null
        val chosen = choose(variants, targetHeight)
        return buildString {
            appendLine("#EXTM3U")
            header.filter { !it.equals("#EXTM3U", ignoreCase = true) }.forEach { appendLine(it) }
            chosen.forEach { variant ->
                variant.tags.forEach { appendLine(it) }
                appendLine(variant.uri)
            }
        }
    }

    private fun choose(variants: List<Variant>, targetHeight: Int?): List<Variant> {
        val known = variants.filter { it.height > 0 }
        if (targetHeight == null || targetHeight <= 0) {
            // BEST: every variant of the highest known height (all of them when none is known).
            val best = known.maxOfOrNull { it.height } ?: return variants
            return variants.filter { it.height == best }
        }
        val exact = variants.filter { it.height == targetHeight }
        if (exact.isNotEmpty()) return exact
        val below = known.filter { it.height < targetHeight }.maxByOrNull { it.height }
        if (below != null) return variants.filter { it.height == below.height }
        val above = known.filter { it.height > targetHeight }.minByOrNull { it.height }
        if (above != null) return variants.filter { it.height == above.height }
        return variants
    }

    private fun heightOf(streamInf: String): Int =
        RESOLUTION.find(streamInf)?.groupValues?.get(2)?.toIntOrNull() ?: 0

    private data class Variant(val tags: List<String>, val uri: String, val height: Int)
}
