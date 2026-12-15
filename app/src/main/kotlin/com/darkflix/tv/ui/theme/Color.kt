package com.darkflix.tv.ui.theme

import androidx.compose.ui.graphics.Color

// DarkFlix "eclipse" palette (docs/superpowers/specs/2026-12-15-refonte-interface-design.md, section 3.1).
// OnEmber on Ember has a 6.8:1 contrast ratio.

/** Page background. */
val Void = Color(0xFF08070B)
/** Solid surfaces: panels and dialogs. */
val Umbra = Color(0xFF121018)
/** Resting button/row fills, tab bar and search field. */
val Glass08 = Color(0x14FFFFFF)
/** Resting secondary button fill. */
val Glass10 = Color(0x1AFFFFFF)
/** Focused settings row fill. */
val Glass15 = Color(0x26FFFFFF)
/** Main text and outer focus ring. */
val Bone = Color(0xFFF3EEE6)
/** Synopsis text. */
val BoneSoft = Color(0xFFE4DED5)
/** Secondary text, metadata and inactive tabs. */
val Mist = Color(0xFFA39CAD)
/** Primary action, focus, progress and eyebrows. */
val Ember = Color(0xFFFF6B3D)
/** Text on Ember. */
val OnEmber = Color(0xFF1A0A05)
/** Ratings and soft highlights. */
val Corona = Color(0xFFF2C879)
/** Secondary background glow; never used for text. */
val Dusk = Color(0xFF6B4BFF)
/** Semantic status colors. */
val Error = Color(0xFFE0787F)
val Success = Color(0xFF73B99A)

// Previous names remain aliases while screens migrate (removed at step 9).
val DarkFlixBackground = Void
val DarkFlixSurface = Umbra
val DarkFlixSurfaceElevated = Glass08
val DarkFlixSurfaceVariant = Glass15
val DarkFlixPrimary = Ember
val DarkFlixOnPrimary = OnEmber
val DarkFlixPrimaryContainer = Ember
val DarkFlixSecondary = Mist
val DarkFlixAccentOrange = Corona
val DarkFlixTextPrimary = Bone
val DarkFlixTextSecondary = BoneSoft
val DarkFlixTextMuted = Mist
val DarkFlixFocusBorder = Ember
val DarkFlixSubtleBorder = Glass15
val DarkFlixSuccess = Success
val DarkFlixError = Error
val DarkFlixScrim = Void.copy(alpha = 0.9f)
val DarkFlixProgressTrack = Bone.copy(alpha = 0.2f)
