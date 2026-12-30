package com.darkflix.tv.ui.downloads

import com.darkflix.tv.core.AppStrings
import java.util.Locale

/** Human-readable sizes and speeds for the downloads screens. */
object DownloadFormatting {
    /** Size in bytes as "1,4 Go" (French) or "1.4 GB" (English); null when unknown (negative). */
    fun formatBytes(bytes: Long, french: Boolean = AppStrings.locale().language == "fr"): String? {
        if (bytes < 0) return null
        val units = if (french) listOf("o", "Ko", "Mo", "Go", "To") else listOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        val locale = if (french) Locale.FRENCH else Locale.ENGLISH
        val text = if (unit == 0) value.toLong().toString() else String.format(locale, "%.1f", value)
        return "$text ${units[unit]}"
    }
}
