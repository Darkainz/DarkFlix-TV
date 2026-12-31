package com.darkflix.tv.ui.downloads

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.SourceMetadataParser

/** Filter categories of the Downloads tab, in the order their chips are shown. */
enum class DownloadCategory { FILMS, SERIES, ANIMES }

val DownloadTitle.category: DownloadCategory
    get() = when {
        type == MediaType.ANIME -> DownloadCategory.ANIMES
        isSeries -> DownloadCategory.SERIES
        else -> DownloadCategory.FILMS
    }

/** One row of the downloads list: the unfinished ([active]) or the finished downloads of a title. */
data class DownloadRow(val title: DownloadTitle, val active: Boolean) {
    /** A title can have a row in each section, so the section is part of the key. */
    val key: String get() = (if (active) "active:" else "done:") + title.mediaId
}

/** The rows shown for [category] (null: all of them), active ones first. */
fun downloadRows(
    activeTitles: List<DownloadTitle>,
    downloadedTitles: List<DownloadTitle>,
    category: DownloadCategory?,
): List<DownloadRow> {
    // Decided over both sections: the finished episodes and the queued ones of a title stay together.
    val categories = (activeTitles + downloadedTitles).groupBy { it.mediaId }.mapValues { (_, parts) ->
        parts.first().copy(
            type = parts.firstNotNullOfOrNull { it.type },
            items = parts.flatMap { it.items },
        ).category
    }
    val rows = activeTitles.map { DownloadRow(it, active = true) } +
        downloadedTitles.map { DownloadRow(it, active = false) }
    return if (category == null) rows else rows.filter { categories[it.title.mediaId] == category }
}

/**
 * The row of [after] that stands in for [lostKey], a row of [before] that left the list: the same title's
 * other row (a download that just finished), else the nearest row that stayed. Null when nothing is left.
 */
fun successorRow(before: List<DownloadRow>, after: List<DownloadRow>, lostKey: String): DownloadRow? {
    val mediaId = lostKey.substringAfter(':')
    after.firstOrNull { it.title.mediaId == mediaId }?.let { return it }
    val index = before.indexOfFirst { it.key == lostKey }
    if (index < 0) return after.firstOrNull()
    val stayed = after.associateBy { it.key }
    val neighbours = before.drop(index + 1) + before.take(index).asReversed()
    return neighbours.firstNotNullOfOrNull { stayed[it.key] } ?: after.firstOrNull()
}

/**
 * What a removal asked on [confirmed] may still delete, given the rows shown [now]: a download that
 * finished while the question was open is kept. Null when nothing of that row is left.
 */
fun stillRemovable(confirmed: DownloadRow, now: List<DownloadRow>): DownloadTitle? {
    val current = now.firstOrNull { it.key == confirmed.key }?.title ?: return null
    // "Cancel" covers whatever is unfinished now, queued since or not.
    if (confirmed.active) return current
    val asked = confirmed.title.items.map { it.id }.toSet()
    val items = current.items.filter { it.id in asked }
    return if (items.isEmpty()) null else current.copy(items = items)
}

/** Where the viewer is in the downloads of one title. */
data class WatchSummary(
    /** Position a film left midway resumes at, 0 otherwise. */
    val resumeMs: Long = 0L,
    /** Share of that film already played, 0 otherwise. */
    val fraction: Float = 0f,
    /** Every download of the title has been watched. */
    val allWatched: Boolean = false,
    /** Episodes still to watch when some but not all are watched, 0 otherwise. */
    val unwatchedCount: Int = 0,
)

/** The progress of a film: its own, else the latest one saved for the title. */
internal fun filmProgress(progress: List<WatchProgress>): WatchProgress? =
    progress.firstOrNull { it.episodeNumber == null } ?: progress.maxByOrNull { it.updatedAt }

/** What [progress], the saved progress of the title, says about the downloads of [title]. */
fun watchSummary(title: DownloadTitle, progress: List<WatchProgress>): WatchSummary {
    if (!title.isSeries) {
        val film = filmProgress(progress) ?: return WatchSummary()
        val resumeMs = film.resumePositionMs
        val fraction = if (resumeMs > 0 && film.durationMs > 0) {
            (resumeMs.toFloat() / film.durationMs).coerceIn(0f, 1f)
        } else {
            0f
        }
        return WatchSummary(resumeMs = resumeMs, fraction = fraction, allWatched = film.completed)
    }
    val watchedKeys = progress.filter { it.completed }.map { it.key }.toSet()
    val watched = title.items.count {
        LibraryRepository.progressKey(title.mediaId, it.seasonNumber, it.episodeNumber) in watchedKeys
    }
    val total = title.items.size
    return WatchSummary(
        allWatched = total > 0 && watched == total,
        unwatchedCount = if (watched in 1 until total) total - watched else 0,
    )
}

/** [label] as a resolution ("1080p"), or null when it names none ("Meilleure disponible"...). */
fun resolutionLabel(label: String?): String? = SourceMetadataParser.qualityInfo(label).height?.let { "${it}p" }

/** Bytes the downloads take on the device. */
fun usedBytes(items: List<DownloadItem>): Long = items.sumOf { item ->
    val written = item.bytesDownloaded.coerceAtLeast(0L)
    if (item.isCompleted) maxOf(written, item.totalBytes) else written
}
