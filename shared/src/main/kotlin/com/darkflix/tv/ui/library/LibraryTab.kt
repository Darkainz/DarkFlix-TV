package com.darkflix.tv.ui.library

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts

enum class LibraryTab(private val labelKey: TextKey) {
    FAVORITES(Texts.library_tab_favorites),
    CONTINUE(Texts.library_tab_continue),
    HISTORY(Texts.library_tab_history),
    RECENT(Texts.library_tab_recent),
    ;

    val label: String get() = AppStrings.get(labelKey)
}
