package com.darkflix.tv.ui.components

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.DarkFlixLogoStyle
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Void
import kotlinx.coroutines.launch

/** Destinations of the top-level navigation, in display order. */
enum class TopLevelDestination(
    private val labelKey: TextKey,
    val icon: ImageVector,
    private val shortLabelKey: TextKey = labelKey,
) {
    HOME(Texts.nav_home, Icons.Filled.Home),
    ANIME(Texts.nav_anime, Icons.Filled.Face),
    MOVIES(Texts.nav_movies, Icons.Filled.Star),
    SERIES(Texts.nav_series, Icons.Filled.DateRange),
    LIBRARY(Texts.nav_library, Icons.Filled.Favorite),
    DOWNLOADS(Texts.nav_downloads, DownloadIcon, Texts.nav_downloads_short),
    SEARCH(Texts.nav_search, Icons.Filled.Search),
    SETTINGS(Texts.nav_settings, Icons.Filled.Settings),
    ;

    val label: String get() = AppStrings.get(labelKey)

    /** For the phone bottom bar, where each destination only has a sixth of the width. */
    val shortLabel: String get() = AppStrings.get(shortLabelKey)
}

/** Narrower than a TV screen (960 dp), the tabs use their short names. */
private const val FULL_TAB_LABELS_MIN_WIDTH_DP = 900

private val topBarTabs = listOf(
    TopLevelDestination.HOME,
    TopLevelDestination.ANIME,
    TopLevelDestination.MOVIES,
    TopLevelDestination.SERIES,
    TopLevelDestination.LIBRARY,
    TopLevelDestination.DOWNLOADS,
)

internal val LocalHomeTopBarContent = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** Scroll state of the Home page, owned by the scaffold so that Back can bring the top bar back. */
internal val LocalHomeListState = staticCompositionLocalOf<LazyListState?> { null }

@Composable
private fun TopBar(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    selectedFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val focusTarget = selected ?: TopLevelDestination.HOME

    Row(
        modifier = modifier
            // Entering the bar with the D-pad always lands on the active destination.
            .focusProperties {
                onEnter = {
                    if (requestedFocusDirection != FocusDirection.Enter) selectedFocus.requestFocus()
                }
            }
            .onFocusChanged { onFocusChanged(it.hasFocus) }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Eclipse(Modifier.size(16.dp))
            Text(text = "DARKFLIX", style = DarkFlixLogoStyle, color = Bone, maxLines = 1)
        }

        Row(
            modifier = Modifier
                .clip(DarkFlixShapes.Pill)
                .background(Glass08)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            topBarTabs.forEach { destination ->
                TopBarTab(
                    destination = destination,
                    selected = destination == selected,
                    onClick = { onSelect(destination) },
                    modifier = if (destination == focusTarget) Modifier.focusRequester(selectedFocus) else Modifier,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        TopBarAction(
            destination = TopLevelDestination.SEARCH,
            selected = selected == TopLevelDestination.SEARCH,
            onClick = { onSelect(TopLevelDestination.SEARCH) },
            modifier = if (focusTarget == TopLevelDestination.SEARCH) Modifier.focusRequester(selectedFocus) else Modifier,
        )
        TopBarAction(
            destination = TopLevelDestination.SETTINGS,
            selected = selected == TopLevelDestination.SETTINGS,
            onClick = { onSelect(TopLevelDestination.SETTINGS) },
            modifier = if (focusTarget == TopLevelDestination.SETTINGS) Modifier.focusRequester(selectedFocus) else Modifier,
        )
    }
}

/** Phone header: the logo and the two actions that do not fit in the bottom bar. */
@Composable
private fun PhoneTopBar(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Eclipse(Modifier.size(16.dp))
            Text(text = "DARKFLIX", style = DarkFlixLogoStyle, color = Bone, maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        TopBarAction(
            destination = TopLevelDestination.SEARCH,
            selected = selected == TopLevelDestination.SEARCH,
            onClick = { onSelect(TopLevelDestination.SEARCH) },
        )
        TopBarAction(
            destination = TopLevelDestination.SETTINGS,
            selected = selected == TopLevelDestination.SETTINGS,
            onClick = { onSelect(TopLevelDestination.SETTINGS) },
        )
    }
}

/** Phone bottom navigation: the five main destinations, icon above label. */
@Composable
private fun PhoneBottomBar(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Void)
            .drawBehind {
                drawRect(
                    color = Glass08,
                    size = Size(size.width, 1.dp.toPx()),
                )
            }
            .height(DarkFlixSpacing.BottomBarHeight),
    ) {
        topBarTabs.forEach { destination ->
            val active = destination == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable { onSelect(destination) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = destination.icon,
                    contentDescription = null,
                    tint = if (active) Ember else Mist,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = destination.shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Ember else Mist,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TopBarTab(
    destination: TopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val underline = selected && !focused
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier
            .height(28.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = DarkFlixShapes.Pill,
        focusedScale = 1f,
        containerColor = Color.Transparent,
        focusedContainerColor = Bone,
        focusedGlowAlpha = 0f,
        focusedRingAlpha = 0f,
        baseRingWidth = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp)
                .drawBehind { if (underline) drawTabUnderline(size.width) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                // A tablet held upright has no room for the long names next to the actions.
                text = if (LocalConfiguration.current.screenWidthDp < FULL_TAB_LABELS_MIN_WIDTH_DP) {
                    destination.shortLabel
                } else {
                    destination.label
                },
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    focused -> Void
                    selected -> Bone
                    else -> Mist
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TopBarAction(
    destination: TopLevelDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val underline = selected && !focused
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier
            .size(32.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = CircleShape,
        focusedScale = 1f,
        containerColor = if (selected) Color.Transparent else Glass08,
        focusedContainerColor = Bone,
        focusedGlowAlpha = 0f,
        focusedRingAlpha = 0f,
        baseRingWidth = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind { if (underline) drawTabUnderline(14.dp.toPx()) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = destination.icon,
                contentDescription = destination.label,
                tint = when {
                    focused -> Void
                    selected -> Bone
                    else -> Mist
                },
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** The 2 dp Ember underline of the active, unfocused destination. */
private fun DrawScope.drawTabUnderline(width: Float) {
    val thickness = 2.dp.toPx()
    drawRect(
        color = Ember,
        topLeft = Offset((size.width - width) / 2, size.height - thickness * 2),
        size = Size(width, thickness),
    )
}

/**
 * Top-level layout and Back order of the top-level screens: from the content, Back moves the focus up to
 * the active destination; from the bar it returns to the previous screen, and on Home it asks before
 * quitting. Entering the content group again restores the last focused item.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TopLevelScaffold(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    content: @Composable () -> Unit,
) {
    var topBarHasFocus by remember { mutableStateOf(false) }
    var contentHasFocus by remember { mutableStateOf(false) }
    var confirmQuit by remember { mutableStateOf(false) }
    val isHome = selected == TopLevelDestination.HOME
    val selectedFocus = remember { FocusRequester() }
    val homeListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val homeTopBar: @Composable () -> Unit = {
        renderTopBar(
            selected = selected,
            onSelect = onSelect,
            onFocusChanged = { topBarHasFocus = it },
            selectedFocus = selectedFocus,
            modifier = Modifier,
        )
    }

    // Declared before the content so that dialogs and panels of the screen keep priority.
    BackHandler(enabled = isHome || (contentHasFocus && !topBarHasFocus)) {
        if (isHome && (topBarHasFocus || !contentHasFocus)) {
            confirmQuit = true
        } else {
            scope.launch {
                if (isHome) homeListState.scrollToItem(0)
                repeat(FocusMemory.RETRY_FRAMES) {
                    if (selectedFocus.requestFocusSafely()) return@launch
                    withFrameNanos { }
                }
            }
        }
    }

    val phone = LocalFormFactor.current == FormFactor.PHONE
    Column(Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = if (isHome) 0.dp else DarkFlixSpacing.TopBarTop + DarkFlixSpacing.TopBarHeight)
                .onFocusChanged { contentHasFocus = it.hasFocus }
                .focusRestorer()
                .focusGroup(),
        ) {
            if (isHome) {
                CompositionLocalProvider(
                    LocalHomeTopBarContent provides homeTopBar,
                    LocalHomeListState provides homeListState,
                ) {
                    content()
                }
            } else {
                content()
            }
        }

        if (!isHome) {
            renderTopBar(
                selected = selected,
                onSelect = onSelect,
                onFocusChanged = { topBarHasFocus = it },
                selectedFocus = selectedFocus,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
    if (phone && !WindowInsets.isImeVisible) PhoneBottomBar(selected = selected, onSelect = onSelect)
    }

    if (confirmQuit) {
        ConfirmDialog(
            title = stringResource(R.string.quit_title),
            message = stringResource(R.string.quit_message),
            confirmLabel = stringResource(R.string.quit),
            onConfirm = { activity?.finish() },
            onDismiss = { confirmQuit = false },
        )
    }
}

@Composable
private fun renderTopBar(
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    selectedFocus: FocusRequester,
    modifier: Modifier,
) {
    val bar = modifier
        .fillMaxWidth()
        .padding(horizontal = DarkFlixSpacing.ScreenHorizontal)
        .padding(top = DarkFlixSpacing.TopBarTop)
        .height(DarkFlixSpacing.TopBarHeight)
    if (LocalFormFactor.current == FormFactor.PHONE) {
        PhoneTopBar(selected = selected, onSelect = onSelect, modifier = bar)
    } else {
        TopBar(
            selected = selected,
            onSelect = onSelect,
            onFocusChanged = onFocusChanged,
            selectedFocus = selectedFocus,
            modifier = bar,
        )
    }
}
