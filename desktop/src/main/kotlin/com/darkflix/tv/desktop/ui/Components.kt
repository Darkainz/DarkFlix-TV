package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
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

/** A row that scrolls with the wheel (Shift), the touchpad or its scrollbar. */
@Composable
fun <T> ScrollingRow(items: List<T>, key: (T) -> Any, content: @Composable (T) -> Unit) {
    val state = rememberLazyListState()
    Column {
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = key) { content(it) }
        }
        Spacer(Modifier.height(6.dp))
        HorizontalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxWidth())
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
    content: @Composable (T) -> Unit,
) {
    when (state) {
        UiState.Loading -> Loading()
        UiState.Empty -> Text(empty, style = MaterialTheme.typography.bodyMedium, color = Mist, modifier = Modifier.padding(vertical = 8.dp))
        is UiState.Error -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = Mist, modifier = Modifier.weight(1f, fill = false))
            if (onRetry != null) PillButton(AppStrings.get(Texts.retry), onRetry)
        }
        is UiState.Content -> content(state.data)
    }
}
