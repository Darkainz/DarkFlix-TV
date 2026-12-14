package com.darkflix.tv.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixError
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

// Player palette, derived from the DarkFlix theme tokens.
internal val DfxBackground = DarkFlixBackground
internal val DfxSurface = DarkFlixSurface
internal val DfxSurfaceContainer = DarkFlixSurfaceElevated
internal val DfxSurfaceHigh = DarkFlixSurfaceVariant
internal val DfxPrimary = DarkFlixPrimary
internal val DfxFocus = DarkFlixFocusBorder
internal val DfxOnSurface = DarkFlixTextPrimary
internal val DfxSecondaryText = DarkFlixTextSecondary
internal val DfxMuted = DarkFlixTextMuted
internal val DfxOutline = DarkFlixSubtleBorder
internal val DfxErrorText = DarkFlixError

/** "DARKFLIX" brand line shown at the top of the source picker and the player. */
@Composable
internal fun DarkFlixBrand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(DfxPrimary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Text(
            text = "DARKFLIX",
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
            color = DfxOnSurface,
        )
    }
}

/** Brand, title and "S1 · E3 · Titre" headline. */
@Composable
internal fun TitleBlock(title: String, headline: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DarkFlixBrand()
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
            color = DfxOnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (headline.isNotBlank()) {
            Text(headline, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), color = DfxSecondaryText, maxLines = 1)
        }
    }
}

/** Rounded text button with a visible focus ring. */
@Composable
internal fun DfxActionButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ButtonDefaults.shape(shape = shape),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) DfxPrimary else DfxSurfaceContainer,
            contentColor = Color.White,
            focusedContainerColor = if (primary) DfxPrimary else DfxSurfaceHigh,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = shape)),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** One action of a [PlayerDialog]. */
internal data class DialogAction(val label: String, val primary: Boolean = false, val onClick: () -> Unit)

/** Centered card with a title, a message and a row of actions (errors, end of playback). */
@Composable
internal fun PlayerDialog(
    title: String,
    message: String,
    actions: List<DialogAction>,
    modifier: Modifier = Modifier,
    firstActionModifier: Modifier = Modifier,
    busyLabel: String? = null,
) {
    Column(
        modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DfxSurface)
            .border(BorderStroke(1.dp, DfxOutline), RoundedCornerShape(16.dp))
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), color = DfxOnSurface)
        if (message.isNotBlank()) {
            Text(message, style = MaterialTheme.typography.bodyLarge, color = DfxSecondaryText, textAlign = TextAlign.Center)
        }
        if (busyLabel != null) {
            Text(busyLabel, style = MaterialTheme.typography.bodyMedium, color = DfxMuted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            actions.forEachIndexed { index, action ->
                DfxActionButton(
                    text = action.label,
                    primary = action.primary,
                    enabled = busyLabel == null,
                    modifier = if (index == 0) firstActionModifier else Modifier,
                    onClick = action.onClick,
                )
            }
        }
    }
}

@Composable
internal fun DfxSettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp, fontSize = 12.sp),
            color = DfxMuted,
        )
        content()
    }
}

@Composable
internal fun DfxSettingsOption(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Button(
        modifier = modifier.fillMaxWidth().height(46.dp),
        onClick = onClick,
        shape = ButtonDefaults.shape(shape = shape),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) DfxSurfaceHigh else DfxSurfaceContainer,
            contentColor = if (selected) DfxOnSurface else DfxSecondaryText,
            focusedContainerColor = DfxPrimary,
            focusedContentColor = Color.White,
        ),
        border = ButtonDefaults.border(focusedBorder = Border(border = BorderStroke(2.dp, DfxFocus), shape = shape)),
    ) {
        Text(
            text = if (selected) "✓  $text" else text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
