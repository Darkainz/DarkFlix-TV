package com.darkflix.tv.ui.components

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Error
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Umbra

/** Title of a horizontal row, aligned with the screen's safe margin. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
    ) {
        Text(text = title, style = MaterialTheme.typography.headlineSmall, color = Bone)
        if (trailing != null) {
            Text(text = trailing, style = MaterialTheme.typography.labelMedium, color = Mist)
        }
    }
}

/** Placeholder row shown while a row loads: same geometry as the real cards, no layout jump. */
@Composable
fun RowSkeleton(
    modifier: Modifier = Modifier,
    itemWidth: Dp = DarkFlixSizes.PosterWidth,
    itemHeight: Dp = DarkFlixSizes.PosterHeight,
    count: Int = 7,
) {
    Row(
        modifier = modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
    ) {
        repeat(count) {
            ArtworkLoadingPlaceholder(
                Modifier
                    .width(itemWidth)
                    .height(itemHeight),
            )
        }
    }
}

/**
 * Inline error for one block (a row, a season) with a focusable retry button, which goes below the message
 * where both do not fit on one line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineError(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal)
            .clip(DarkFlixShapes.Card)
            .background(Umbra)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = Error, modifier = Modifier.size(22.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = BoneSoft,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = 520.dp),
            )
        }
        DarkFlixButton(text = stringResource(R.string.retry), onClick = onRetry, icon = Icons.Filled.Refresh)
    }
}

/**
 * Centered full-screen message (empty or error state) with up to two actions. [primaryFocus] lets the
 * screen give the initial focus to the primary action.
 */
@Composable
fun FullScreenMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    primaryLabel: String? = null,
    onPrimary: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    primaryFocus: FocusRequester? = null,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = Bone,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = BoneSoft,
                textAlign = TextAlign.Center,
            )
            Row(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
            ) {
                if (primaryLabel != null && onPrimary != null) {
                    DarkFlixButton(
                        text = primaryLabel,
                        onClick = onPrimary,
                        style = DarkFlixButtonStyle.Primary,
                        modifier = if (primaryFocus != null) Modifier.focusRequester(primaryFocus) else Modifier,
                    )
                }
                if (secondaryLabel != null && onSecondary != null) {
                    DarkFlixButton(text = secondaryLabel, onClick = onSecondary)
                }
            }
        }
    }
}

/** Full-screen loading state. */
@Composable
fun LoadingScreen(label: String = stringResource(R.string.loading), modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        DarkFlixLoadingIndicator(label = label)
    }
}

/** Gap between vertical sections of a screen. */
@Composable
fun SectionSpacer(height: Dp = DarkFlixSpacing.RowGap) {
    Box(Modifier.height(height))
}

/**
 * [FullScreenMessage] with one or two actions, the primary one taking the focus when shown: used for
 * the error and empty states of whole screens, so the D-pad never lands on nothing.
 */
@Composable
fun FocusedMessage(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val actionFocus = androidx.compose.runtime.remember { FocusRequester() }
    FullScreenMessage(
        title = title,
        message = message,
        modifier = modifier,
        primaryLabel = actionLabel,
        onPrimary = onAction,
        secondaryLabel = secondaryLabel,
        onSecondary = onSecondary,
        primaryFocus = actionFocus,
    )
    androidx.compose.runtime.LaunchedEffect(Unit) { actionFocus.requestFocusSafely() }
}
