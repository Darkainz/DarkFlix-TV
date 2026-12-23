package com.darkflix.tv.ui.components

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.compose.ui.graphics.Color
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.ui.theme.Ember

// Presentation-only facts derived from a Media. They used to live in the domain model (a Compose Color
// in the domain); keeping them here leaves the domain serializable and UI-free.

private val ACCENTS = listOf(
    Ember,
    Color(0xFF6366F1),
    Color(0xFF14B8A6),
    Color(0xFFF59E0B),
    Color(0xFFA855F7),
    Color(0xFF0EA5E9),
)

/** Stable per-title accent used by placeholder artwork and genre pills. */
val Media.accentColor: Color get() = ACCENTS[id.hashCode().ushr(1) % ACCENTS.size]

val Media.secondaryColor: Color get() = accentColor.copy(alpha = 0.65f)

/** Short type label for badges ("Film", "Série", "Anime"...). */
val Media.badgeLabel: String get() = if (isFilm && type == MediaType.ANIME) AppStrings.get(R.string.animated_film) else type.label
