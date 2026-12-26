package com.darkflix.tv.ui.search

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Plurals
import com.darkflix.tv.core.Texts

/** "Recherche sur 3 sources… (12 résultats)". */
internal fun searchingLabel(phase: SearchPhase.Searching, resultCount: Int): String {
    val sources = AppStrings.plural(Plurals.search_source_count, phase.total, phase.total)
    val answered = phase.total - phase.pending
    val progress = if (answered > 0) {
        AppStrings.get(Texts.search_progress, answered, phase.total, resultCount(resultCount).lowercase())
    } else {
        ""
    }
    return AppStrings.get(Texts.search_searching, sources, progress)
}

internal fun resultCount(count: Int): String =
    if (count == 0) AppStrings.get(Texts.result_none) else AppStrings.plural(Plurals.result_count, count, count)
