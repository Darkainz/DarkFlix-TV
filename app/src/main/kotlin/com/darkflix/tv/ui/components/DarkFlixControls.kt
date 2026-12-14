package com.darkflix.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

/** Border drawn around every focused DarkFlix element. */
private fun focusBorder(shape: Shape) = Border(BorderStroke(DarkFlixFocus.BorderWidth, DarkFlixFocusBorder), shape = shape)

/**
 * Focusable card: the single place that defines how a focused card looks (bright border + scale-up).
 * Every card of the app (posters, landscape cards, episodes, settings rows) is built on it.
 */
@Composable
fun DarkFlixCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = DarkFlixShapes.Card,
    focusedScale: Float = DarkFlixFocus.CardScale,
    containerColor: Color = DarkFlixSurface,
    focusedContainerColor: Color = DarkFlixSurfaceVariant,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            contentColor = DarkFlixTextPrimary,
            focusedContainerColor = focusedContainerColor,
            focusedContentColor = DarkFlixTextPrimary,
            pressedContainerColor = focusedContainerColor,
            pressedContentColor = DarkFlixTextPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, DarkFlixSubtleBorder.copy(alpha = 0.5f)), shape = shape),
            focusedBorder = focusBorder(shape),
            pressedBorder = focusBorder(shape),
        ),
        content = content,
    )
}

/** Visual weight of a [DarkFlixButton]. */
enum class DarkFlixButtonStyle { Primary, Secondary }

/**
 * TV button with the DarkFlix focus treatment. Primary is the crimson call to action ("Lecture"),
 * Secondary the translucent one ("Détails", "Ma liste"). A focused secondary button turns light, so the
 * focus position is obvious even on a busy backdrop.
 */
@Composable
fun DarkFlixButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: DarkFlixButtonStyle = DarkFlixButtonStyle.Secondary,
    enabled: Boolean = true,
) {
    val colors = when (style) {
        DarkFlixButtonStyle.Primary -> ButtonDefaults.colors(
            containerColor = DarkFlixPrimary,
            contentColor = Color.White,
            focusedContainerColor = DarkFlixPrimary,
            focusedContentColor = Color.White,
            pressedContainerColor = DarkFlixPrimaryContainer,
            pressedContentColor = Color.White,
            disabledContainerColor = DarkFlixSurfaceVariant,
            disabledContentColor = DarkFlixTextMuted,
        )
        DarkFlixButtonStyle.Secondary -> ButtonDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.12f),
            contentColor = DarkFlixTextPrimary,
            focusedContainerColor = DarkFlixTextPrimary,
            focusedContentColor = DarkFlixBackground,
            pressedContainerColor = DarkFlixTextSecondary,
            pressedContentColor = DarkFlixBackground,
            disabledContainerColor = DarkFlixSurfaceVariant,
            disabledContentColor = DarkFlixTextMuted,
        )
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        scale = ButtonDefaults.scale(focusedScale = DarkFlixFocus.ButtonScale),
        shape = ButtonDefaults.shape(shape = DarkFlixShapes.Button),
        colors = colors,
        border = ButtonDefaults.border(focusedBorder = focusBorder(DarkFlixShapes.Button)),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Box(Modifier.width(8.dp))
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Selectable chip used for filters and tabs. Selected = crimson; focused = border + scale. */
@Composable
fun DarkFlixChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = DarkFlixShapes.Chip),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) DarkFlixPrimary else DarkFlixSurfaceElevated,
            contentColor = if (selected) Color.White else DarkFlixTextSecondary,
            focusedContainerColor = if (selected) DarkFlixPrimary else DarkFlixSurfaceVariant,
            focusedContentColor = Color.White,
            pressedContainerColor = DarkFlixPrimaryContainer,
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = DarkFlixFocus.ChipScale),
        border = ClickableSurfaceDefaults.border(focusedBorder = focusBorder(DarkFlixShapes.Chip)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
        )
    }
}

/** Small non-focusable label (source name, "Vu", type). */
@Composable
fun DarkFlixBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Black.copy(alpha = 0.6f),
    contentColor: Color = Color.White,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(DarkFlixShapes.Badge)
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Thin playback progress bar (0..1). */
@Composable
fun WatchProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(4.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.25f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .background(DarkFlixPrimary),
        )
    }
}

/**
 * Focusable settings row with a title, an optional description and a trailing value or switch.
 * The whole row is the click target, which is what a D-pad user expects.
 */
@Composable
fun SettingsRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    value: String? = null,
    checked: Boolean? = null,
) {
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        focusedScale = DarkFlixFocus.ListItemScale,
        containerColor = DarkFlixSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, color = DarkFlixTextPrimary)
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = DarkFlixTextSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    color = DarkFlixTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (checked != null) SwitchIndicator(checked)
        }
    }
}

/** Visual switch (the row around it handles the click). */
@Composable
fun SwitchIndicator(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(46.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(if (checked) DarkFlixPrimary else DarkFlixSurfaceVariant)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (checked) Color.White else DarkFlixTextMuted),
        )
    }
}
