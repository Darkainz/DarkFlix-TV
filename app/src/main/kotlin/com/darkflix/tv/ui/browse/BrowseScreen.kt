package com.darkflix.tv.ui.browse

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FocusedMessage
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaPosterCard
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing

/** Grid of one catalogue section ("Films", "Séries", "Voir tout" of a home row). */
@Composable
fun BrowseScreen(
    title: String,
    viewModel: BrowseViewModel,
    onOpenDetails: (mediaId: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
    ) {
        TvScreenHeader(
            title = title,
            subtitle = (state as? UiState.Content)?.data?.size?.let { pluralStringResource(R.plurals.title_count, it, it) },
            modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        )
        when (val current = state) {
            UiState.Loading -> LoadingScreen(stringResource(R.string.browse_loading, title))
            is UiState.Error -> FocusedMessage(
                title = stringResource(R.string.browse_error_title),
                message = current.message,
                actionLabel = stringResource(R.string.retry),
                onAction = viewModel::retry,
            )
            UiState.Empty -> FocusedMessage(
                title = stringResource(R.string.browse_empty_title),
                message = stringResource(R.string.browse_empty_message),
                actionLabel = stringResource(R.string.open_settings),
                onAction = onOpenSettings,
            )
            is UiState.Content -> MediaGrid(current.data, rememberFocusMemory()) { media ->
                viewModel.open(media) { onOpenDetails(media.id) }
            }
        }
    }
}

@Composable
private fun MediaGrid(items: List<Media>, focus: FocusMemory, onOpen: (Media) -> Unit) {
    LaunchedEffect(Unit) { focus.restore() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(DarkFlixSizes.GridPosterMinWidth),
        contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixFocus.GridInset),
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
        verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(items, key = { _, media -> media.id }) { index, media ->
            MediaPosterCard(
                media = media,
                onClick = { onOpen(media) },
                width = null,
                modifier = Modifier.focusMemory(focus, media.id, isDefault = index == 0),
            )
        }
    }
}
