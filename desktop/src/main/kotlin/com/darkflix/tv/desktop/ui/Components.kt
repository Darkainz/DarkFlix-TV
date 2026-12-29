package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.badgeLabel
import com.darkflix.tv.ui.components.posterUrls
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Umbra
import kotlinx.coroutines.launch

/** Clickable by mouse and keyboard: hand pointer, and [active] is true while hovered or focused. */
@Composable
fun Pressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (active: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick),
    ) { content(hovered || focused) }
}

@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    selected: Boolean = false,
    icon: ImageVector? = null,
) {
    Pressable(onClick, modifier) { active ->
        val filled = primary || selected
        val color = if (filled) OnEmber else Bone
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (filled) Ember else if (active) Glass15 else Glass08)
                .border(1.dp, if (active) Bone else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
        }
    }
}

/** The first image of [urls] that loads; the next one is tried when one fails. */
@Composable
fun RemoteImage(urls: List<String>, description: String?, modifier: Modifier, fallback: String = "") {
    var index by remember(urls) { mutableStateOf(0) }
    Box(modifier.background(Umbra), contentAlignment = Alignment.Center) {
        if (fallback.isNotEmpty()) {
            Text(fallback, style = MaterialTheme.typography.bodySmall, color = Mist, textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp))
        }
        urls.getOrNull(index)?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = description,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { index++ },
            )
        }
    }
}

@Composable
fun PosterCard(media: Media, onClick: () -> Unit, modifier: Modifier = Modifier, progress: Float? = null, caption: String? = null) {
    Pressable(onClick, modifier) { active ->
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .border(2.dp, if (active) Ember else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                    .padding(3.dp)
                    .clip(RoundedCornerShape(8.dp)),
            ) {
                RemoteImage(posterUrls(media), media.title, Modifier.fillMaxSize(), fallback = media.title)
                Text(
                    media.badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Bone,
                    modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Umbra).padding(horizontal = 6.dp, vertical = 3.dp),
                )
                if (progress != null) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Glass15)) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(Ember))
                    }
                }
            }
            Text(media.title, style = MaterialTheme.typography.headlineSmall, color = Bone, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(caption ?: listOfNotNull(media.releaseYear?.toString(), media.type.label).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

val CARD_WIDTH: Dp = 160.dp

/** How far one arrow click moves a row: most of what is visible, so a card stays as a landmark. */
internal fun rowPageScroll(viewportWidth: Int): Float = viewportWidth * 0.8f

/**
 * How far Shift and the wheel move a row, forward when positive: the same distance per notch as the wheel
 * moves a page. The window may already have turned the wheel sideways, so [deltaX] comes first.
 */
internal fun shiftWheelScroll(deltaX: Float, deltaY: Float, viewportWidth: Int): Float =
    (if (deltaX != 0f) deltaX else deltaY) * viewportWidth * 0.15f

/** A row that scrolls with Shift and the wheel, the touchpad, its scrollbar or the arrows shown on hover. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun <T> ScrollingRow(items: List<T>, key: (T) -> Any, content: @Composable (T) -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    fun page(direction: Int) {
        scope.launch { state.animateScrollBy(direction * rowPageScroll(state.layoutInfo.viewportSize.width)) }
    }
    Column {
        Box(Modifier.hoverable(interaction)) {
            LazyRow(
                state = state,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                // Before the page around the row sees the wheel, so it does not scroll as well.
                modifier = Modifier.fillMaxWidth().onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
                    if (event.keyboardModifiers.isShiftPressed) {
                        event.changes.forEach {
                            state.dispatchRawDelta(shiftWheelScroll(it.scrollDelta.x, it.scrollDelta.y, state.layoutInfo.viewportSize.width))
                            it.consume()
                        }
                    }
                },
            ) {
                items(items, key = key, contentType = { "card" }) { content(it) }
            }
            if (hovered && state.canScrollBackward) {
                RowArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, AppStrings.get(Texts.pc_scroll_back), Modifier.align(Alignment.CenterStart)) { page(-1) }
            }
            if (hovered && state.canScrollForward) {
                RowArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, AppStrings.get(Texts.pc_scroll_forward), Modifier.align(Alignment.CenterEnd)) { page(1) }
            }
        }
        Spacer(Modifier.height(6.dp))
        HorizontalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxWidth())
    }
}

@Composable
private fun RowArrow(icon: ImageVector, description: String, modifier: Modifier, onClick: () -> Unit) {
    Pressable(onClick, modifier) { active ->
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (active) Ember else Umbra.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = description, tint = if (active) OnEmber else Bone, modifier = Modifier.size(28.dp))
        }
    }
}

/** Empty cards of the size of a [ScrollingRow] of posters, so nothing moves when the titles arrive. */
@Composable
fun RowPlaceholder() {
    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), userScrollEnabled = false) {
            items(8, contentType = { "placeholder" }) {
                Column(Modifier.width(CARD_WIDTH)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).padding(3.dp).clip(RoundedCornerShape(8.dp)).background(Umbra))
                    // Blank lines of the card's own styles, for its exact height.
                    Text(" ", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 6.dp))
                    Text(" ", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(6.dp + LocalScrollbarStyle.current.thickness))
    }
}

/** A long text cut after [collapsedLines]; when it does not fit, clicking it shows all of it, and back. */
@Composable
fun ExpandableText(text: String, style: TextStyle, color: Color, collapsedLines: Int, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    val toggleable = expanded || overflows
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    // Its own click area: inside a clickable row, it takes the click and nothing starts playing.
    val click = if (!toggleable) {
        Modifier
    } else {
        Modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interaction)
            .clickable(interaction, indication = null) { expanded = !expanded }
    }
    Column(modifier.then(click), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text,
            style = style,
            color = color,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            // Only the cut text can tell whether there is more to read.
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (toggleable) {
            Text(
                AppStrings.get(if (expanded) Texts.pc_read_less else Texts.pc_read_more),
                style = MaterialTheme.typography.labelMedium,
                color = if (hovered || focused) Bone else Ember,
            )
        }
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.headlineMedium, color = Bone, modifier = modifier.padding(top = 18.dp, bottom = 10.dp))
}

@Composable
fun Message(title: String, message: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = Bone, textAlign = TextAlign.Center)
        if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium, color = Mist, textAlign = TextAlign.Center, modifier = Modifier.width(520.dp))
        if (action != null) PillButton(action, onAction)
    }
}

@Composable
fun Loading(label: String? = null) {
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Ember, strokeWidth = 2.dp)
        if (label != null) Text(label, style = MaterialTheme.typography.bodyMedium, color = Mist)
    }
}

/** Loading, error (with retry) and empty, in one place; [content] gets the data. */
@Composable
fun <T> StateContent(
    state: UiState<T>,
    empty: String,
    onRetry: (() -> Unit)? = null,
    loading: @Composable () -> Unit = { Loading() },
    content: @Composable (T) -> Unit,
) {
    when (state) {
        UiState.Loading -> loading()
        UiState.Empty -> Text(empty, style = MaterialTheme.typography.bodyMedium, color = Mist, modifier = Modifier.padding(vertical = 8.dp))
        is UiState.Error -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = Mist, modifier = Modifier.weight(1f, fill = false))
            if (onRetry != null) PillButton(AppStrings.get(Texts.retry), onRetry)
        }
        is UiState.Content -> content(state.data)
    }
}
