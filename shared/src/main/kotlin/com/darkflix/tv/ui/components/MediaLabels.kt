package com.darkflix.tv.ui.components

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType

/** Short type label for badges ("Film", "Série", "Anime"...). */
val Media.badgeLabel: String get() = if (isFilm && type == MediaType.ANIME) AppStrings.get(Texts.animated_film) else type.label
