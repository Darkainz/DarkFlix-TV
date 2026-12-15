package com.darkflix.tv.ui.theme

import androidx.compose.ui.graphics.Color

// DarkFlix "eclipse" palette (docs/superpowers/specs/2026-12-15-refonte-interface-design.md, section 3.1).
// Text contrast on Void: Bone 17:1, BoneSoft 14:1, Mist 7.4:1; OnEmber on Ember 7.6:1.

/** Page background. */
val Void = Color(0xFF08070B)
/** Solid surfaces: panels, dialogs. */
val Umbra = Color(0xFF121018)
/** Translucent fills over Void: resting buttons, tab bar, search field, settings rows. */
val Glass08 = Color(0x14FFFFFF)
val Glass10 = Color(0x1AFFFFFF)
val Glass15 = Color(0x26FFFFFF)
/** Main text and the outer focus ring of buttons. */
val Bone = Color(0xFFF3EEE6)
/** Synopsis text. */
val BoneSoft = Color(0xFFE4DED5)
/** Secondary text, metadata, inactive tabs. */
val Mist = Color(0xFFA39CAD)
/** Accent: primary action, focus, progress, eyebrows. */
val Ember = Color(0xFFFF6B3D)
/** Text on Ember. */
val OnEmber = Color(0xFF1A0A05)
/** Ratings and soft highlights. */
val Corona = Color(0xFFF2C879)
/** Secondary glow of backgrounds; never used for text. */
val Dusk = Color(0xFF6B4BFF)

// Previous names, kept as aliases of the new tokens while the screens migrate (removed at step 9).
val DarkFlixBackground = Void
val DarkFlixSurface = Umbra
val DarkFlixSurfaceElevated = Color(0xFF1B1922)
val DarkFlixSurfaceVariant = Color(0xFF26232D)
val DarkFlixPrimary = Ember
val DarkFlixOnPrimary = OnEmber
val DarkFlixPrimaryContainer = Color(0xFF3A1A10)
val DarkFlixSecondary = Mist
val DarkFlixAccentOrange = Corona
val DarkFlixTextPrimary = Bone
val DarkFlixTextSecondary = BoneSoft
val DarkFlixTextMuted = Mist
/** Focus is ember everywhere (section 3.4). */
val DarkFlixFocusBorder = Ember
val DarkFlixSubtleBorder = Color(0xFF2E2A35)
val DarkFlixSuccess = Color(0xFF73B99A)
val DarkFlixError = Color(0xFFE0787F)

/** Translucent Void used for gradients over artwork (hero, details backdrop). */
val DarkFlixScrim = Color(0xE608070B)
/** Progress-bar track behind the ember progress fill. */
val DarkFlixProgressTrack = Color(0x33F3EEE6)
