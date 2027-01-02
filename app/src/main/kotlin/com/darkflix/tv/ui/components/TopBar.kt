package com.darkflix.tv.ui.components

import androidx.compose.ui.platform.LocalConfiguration
import com.darkflix.tv.ui.theme.isTv
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.safeDrawing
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

/**
 * What the top bar shows in the room it has. Search and Settings always keep theirs: the tabs are shortened,
 * then tightened, then the app name goes, and past that the tabs scroll.
 */
internal enum class TopBarFit(val showName: Boolean, val fullLabels: Boolean, val gap: Dp, val tabPadding: Dp) {
    FULL(showName = true, fullLabels = true, gap = 24.dp, tabPadding = 12.dp),
    SHORT_LABELS(showName = true, fullLabels = false, gap = 24.dp, tabPadding = 12.dp),
    SHORT_LABELS_TIGHT(showName = true, fullLabels = false, gap = 12.dp, tabPadding = 10.dp),
    NO_NAME(showName = false, fullLabels = true, gap = 24.dp, tabPadding = 12.dp),
    NO_NAME_TIGHT(showName = false, fullLabels = true, gap = 12.dp, tabPadding = 10.dp),
    TIGHTEST(showName = false, fullLabels = false, gap = 12.dp, tabPadding = 10.dp),
}

/** The first [TopBarFit] that holds in [available], given the widths of the texts alone. */
internal fun topBarFit(available: Dp, name: Dp, fullLabels: Dp, shortLabels: Dp, tabCount: Int): TopBarFit =
    TopBarFit.entries.firstOrNull { fit ->
        val logo = LOGO_SIZE + if (fit.showName) LOGO_GAP + name else 0.dp
        val tabs = (if (fit.fullLabels) fullLabels else shortLabels) +
            fit.tabPadding * 2 * tabCount + TAB_GAP * (tabCount - 1) + TAB_GAP * 2
        logo + tabs + ACTION_SIZE * 2 + fit.gap * 3 <= available
    } ?: TopBarFit.TIGHTEST

private val LOGO_SIZE = 16.dp
private val LOGO_GAP = 8.dp
private val TAB_GAP = 4.dp
private val ACTION_SIZE = 32.dp

@Composable
private fun rememberTopBarFit(): TopBarFit {
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    // The screen width counts the camera cutout and a side navigation bar, which the page avoids.
    val available = LocalConfiguration.current.screenWidthDp.dp - DarkFlixSpacing.ScreenHorizontal * 2 -
        insets.calculateStartPadding(direction) - insets.calculateEndPadding(direction)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val tabStyle = MaterialTheme.typography.labelMedium
    val full = topBarTabs.map { it.label }
    val short = topBarTabs.map { it.shortLabel }
    return remember(available, density, tabStyle, full, short) {
        fun width(text: String, style: TextStyle): Dp =
            with(density) { measurer.measure(text, style, maxLines = 1, density = density).size.width.toDp() }
        topBarFit(
            available = available,
            name = width(APP_NAME, DarkFlixLogoStyle),
            fullLabels = full.fold(0.dp) { sum, label -> sum + width(label, tabStyle) },
            shortLabels = short.fold(0.dp) { sum, label -> sum + width(label, tabStyle) },
            tabCount = topBarTabs.size,
        )
    }
}

private const val APP_NAME = "DARKFLIX"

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
    val fit = rememberTopBarFit()
    val tabScroll = rememberScrollState()
    var selectedCenter by remember { mutableIntStateOf(0) }
    // Where the tabs do not all fit, the active one is brought into sight.
    LaunchedEffect(selected, tabScroll.maxValue) {
        if (tabScroll.maxValue in 1 until Int.MAX_VALUE) {
            tabScroll.scrollTo(selectedCenter - tabScroll.viewportSize / 2)
        }
    }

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
        horizontalArrangement = Arrangement.spacedBy(fit.gap),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Eclipse(Modifier.size(LOGO_SIZE))
            if (fit.showName) Text(text = APP_NAME, style = DarkFlixLogoStyle, color = Bone, maxLines = 1)
        }

        // Takes what the logo and the two actions leave, never more.
        Box(Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .clip(DarkFlixShapes.Pill)
                    .background(Glass08)
                    .horizontalScroll(tabScroll)
                    .padding(TAB_GAP),
                horizontalArrangement = Arrangement.spacedBy(TAB_GAP),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                topBarTabs.forEach { destination ->
                    TopBarTab(
                        label = if (fit.fullLabels) destination.label else destination.shortLabel,
                        horizontalPadding = fit.tabPadding,
                        selected = destination == selected,
                        onClick = { onSelect(destination) },
                        modifier = Modifier
                            .then(if (destination == focusTarget) Modifier.focusRequester(selectedFocus) else Modifier)
                            .then(
                                if (destination == selected) {
                                    Modifier.onPlaced {
                                        selectedCenter = (it.positionInParent().x + it.size.width / 2f).toInt()
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }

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
            Eclipse(Modifier.size(LOGO_SIZE))
            Text(text = APP_NAME, style = DarkFlixLogoStyle, color = Bone, maxLines = 1)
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
    label: String,
    horizontalPadding: Dp,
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
                .padding(horizontal = horizontalPadding)
                .drawBehind { if (underline) drawTabUnderline(size.width) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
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
            .size(ACTION_SIZE)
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
 * quitting. Entering the content group again restores the last focused item. A touch screen has no focus to
 * move: there Back goes straight to the previous screen, and on Home asks before quitting.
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
    val tv = LocalFormFactor.current.isTv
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
    BackHandler(enabled = isHome || (tv && contentHasFocus && !topBarHasFocus)) {
        if (!tv || (isHome && (topBarHasFocus || !contentHasFocus))) {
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
