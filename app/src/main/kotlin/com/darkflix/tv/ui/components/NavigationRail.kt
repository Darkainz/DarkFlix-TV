package com.darkflix.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary

/** Destinations of the navigation rail, in display order. */
enum class TopLevelDestination(val label: String, val icon: ImageVector) {
    HOME("Accueil", Icons.Filled.Home),
    SEARCH("Recherche", Icons.Filled.Search),
    MOVIES("Films", Icons.Filled.Star),
    SERIES("Séries", Icons.Filled.DateRange),
    ANIME("Animes", Icons.Filled.Face),
    LIBRARY("Bibliothèque", Icons.Filled.Favorite),
    SETTINGS("Réglages", Icons.Filled.Settings),
}

/**
 * Left navigation rail: icons only while the user browses the content, expanded with labels as soon
 * as it receives the focus (it then floats over the content, which does not move). Entering the rail
 * focuses the current destination.
 */
@Composable
fun TvNavigationRail(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val width by animateDpAsState(
        targetValue = if (expanded) DarkFlixSpacing.RailExpanded else DarkFlixSpacing.RailCollapsed,
        label = "rail-width",
    )
    val selectedFocus = remember { FocusRequester() }
    val background = if (expanded) {
        Brush.horizontalGradient(
            0f to DarkFlixBackground,
            0.75f to DarkFlixBackground.copy(alpha = 0.97f),
            1f to DarkFlixBackground.copy(alpha = 0.85f),
        )
    } else {
        Brush.horizontalGradient(listOf(DarkFlixBackground.copy(alpha = 0.9f), DarkFlixBackground.copy(alpha = 0.6f)))
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(width)
            .background(background)
            .onFocusChanged { expanded = it.hasFocus }
            .padding(horizontal = 14.dp, vertical = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        RailLogo(expanded)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .focusRestorer(selectedFocus),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TopLevelDestination.entries.forEach { destination ->
                val isSelected = destination == selected
                RailItem(
                    destination = destination,
                    expanded = expanded,
                    selected = isSelected,
                    onClick = { onSelect(destination) },
                    modifier = if (isSelected) Modifier.focusRequester(selectedFocus) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun RailLogo(expanded: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(start = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(DarkFlixPrimary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "DarkFlix", tint = Color.White, modifier = Modifier.size(28.dp))
        }
        AnimatedVisibility(visible = expanded, enter = fadeIn(), exit = fadeOut()) {
            Text(
                text = "DarkFlix",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = DarkFlixTextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RailItem(
    destination: TopLevelDestination,
    expanded: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = DarkFlixShapes.Rail,
        focusedScale = DarkFlixFocus.ListItemScale,
        containerColor = if (selected) DarkFlixPrimaryContainer.copy(alpha = 0.55f) else Color.Transparent,
        focusedContainerColor = DarkFlixPrimaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = destination.icon,
                contentDescription = destination.label,
                tint = when {
                    focused -> DarkFlixTextPrimary
                    selected -> DarkFlixPrimary
                    else -> DarkFlixTextMuted
                },
                modifier = Modifier.size(24.dp),
            )
            if (expanded) {
                Text(
                    text = destination.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (focused || selected) DarkFlixTextPrimary else DarkFlixTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

/**
 * Layout of the top-level screens: content laid out after the collapsed rail, rail drawn on top so
 * its expansion overlays the content instead of reflowing it.
 */
@Composable
fun TopLevelScaffold(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = DarkFlixSpacing.RailCollapsed),
        ) {
            content()
        }
        TvNavigationRail(selected = selected, onSelect = onSelect, modifier = Modifier.align(Alignment.CenterStart))
    }
}
