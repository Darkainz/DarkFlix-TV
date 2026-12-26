package com.darkflix.tv.ui.search

import com.darkflix.tv.R
import com.darkflix.tv.core.AppStrings

/** "Recherche sur 3 sources… (12 résultats)". */
internal fun searchingLabel(phase: SearchPhase.Searching, resultCount: Int): String {
    val sources = AppStrings.plural(R.plurals.search_source_count, phase.total, phase.total)
    val answered = phase.total - phase.pending
    val progress = if (answered > 0) {
        AppStrings.get(R.string.search_progress, answered, phase.total, resultCount(resultCount).lowercase())
    } else {
        ""
    }
    return AppStrings.get(R.string.search_searching, sources, progress)
}

internal fun resultCount(count: Int): String =
    if (count == 0) AppStrings.get(R.string.result_none) else AppStrings.plural(R.plurals.result_count, count, count)
