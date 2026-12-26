package com.darkflix.tv.ui.player

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp

/**
 * The list of the source picker. Groups arrive one provider at a time and are ranked, so a better one
 * can be inserted above those already shown; a lazy list keeps its first visible item in place, which
 * would leave that group out of sight. The list is therefore held at its top until the viewer goes into
 * it, by focus or by touch, and then never moves on its own again.
 *
 * The top is restored each time this function is recomposed: [content] must capture what it lists as
 * values, not read it from a state object inside the lambda.
 */
@Composable
internal fun SourceList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    val listState = rememberLazyListState()
    // Saved like the scroll position, so that coming back from the player does not jump to the top.
    var browsed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) browsed = true }
    }
    SideEffect { if (!browsed) listState.requestScrollToItem(0) }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 48.dp),
        modifier = modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) browsed = true },
        content = content,
    )
}
