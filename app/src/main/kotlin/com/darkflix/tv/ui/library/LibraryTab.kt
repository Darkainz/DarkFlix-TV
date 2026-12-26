package com.darkflix.tv.ui.library

import androidx.annotation.StringRes
import com.darkflix.tv.R
import com.darkflix.tv.core.AppStrings

enum class LibraryTab(@param:StringRes private val labelRes: Int) {
    FAVORITES(R.string.library_tab_favorites),
    CONTINUE(R.string.library_tab_continue),
    HISTORY(R.string.library_tab_history),
    RECENT(R.string.library_tab_recent),
    ;

    val label: String get() = AppStrings.get(labelRes)
}
