package com.darkflix.tv.ui.theme

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration

/** Kind of device the app runs on; the layouts adapt to it. */
enum class FormFactor { TV, TABLET, PHONE }

/** Smallest screen width, in dp, from which a non-TV device is treated as a tablet. */
const val TABLET_MIN_WIDTH_DP = 600

/**
 * TV is decided by Android's UI mode (a TV can report any width); anything else by the screen width.
 * [uiModeType] is `Configuration.uiMode and Configuration.UI_MODE_TYPE_MASK`.
 */
fun formFactorOf(uiModeType: Int, widthDp: Int): FormFactor = when {
    uiModeType == Configuration.UI_MODE_TYPE_TELEVISION -> FormFactor.TV
    widthDp >= TABLET_MIN_WIDTH_DP -> FormFactor.TABLET
    else -> FormFactor.PHONE
}

/** TV by default: the original behaviour, should a screen be shown outside [ProvideFormFactor]. */
val LocalFormFactor = staticCompositionLocalOf { FormFactor.TV }

@Composable
fun ProvideFormFactor(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val formFactor = formFactorOf(
        uiModeType = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK,
        widthDp = configuration.smallestScreenWidthDp,
    )
    CompositionLocalProvider(LocalFormFactor provides formFactor, content = content)
}

/** True on a television, where the remote and the D-pad drive the interface. */
val FormFactor.isTv: Boolean get() = this == FormFactor.TV
