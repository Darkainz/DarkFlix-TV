package com.darkflix.tv.ui.setup

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixTextField
import com.darkflix.tv.ui.components.Eclipse
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Corona
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixLogoStyle
import com.darkflix.tv.ui.theme.Error
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Success
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void
import kotlinx.coroutines.delay

/**
 * First-launch screen: explains what a TMDB token brings and lets the user enter it or continue without.
 * [onFinished] opens Home; the caller replaces the back stack so Back never returns here.
 */
@Composable
fun TmdbSetupScreen(viewModel: TmdbSetupViewModel, onFinished: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val fieldFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { fieldFocus.requestFocusSafely() }
    LaunchedEffect(state.outcome) {
        when (state.outcome) {
            SetupOutcome.TOKEN_SAVED -> {
                delay(CONFIRMATION_MILLIS) // let the confirmation be read
                onFinished()
            }
            SetupOutcome.SKIPPED -> onFinished()
            null -> Unit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Void)
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixSpacing.ScreenVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                // Taller than a phone held in landscape; where it fits, it stays centred and still.
                .verticalScroll(rememberScrollState())
                .clip(DarkFlixShapes.Dialog)
                .background(Umbra)
                .border(1.dp, Glass15, DarkFlixShapes.Dialog)
                .padding(horizontal = 32.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Eclipse(Modifier.size(36.dp))
                Text("DARKFLIX", style = DarkFlixLogoStyle, color = Bone)
            }
            Text(stringResource(R.string.setup_tagline), style = MaterialTheme.typography.headlineSmall, color = Corona)
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall, color = Bone)
            Text(
                text = stringResource(R.string.setup_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = BoneSoft,
            )
            Text(
                text = stringResource(R.string.setup_privacy),
                style = MaterialTheme.typography.bodyMedium,
                color = Mist,
            )
            DarkFlixTextField(
                value = state.token,
                onValueChange = viewModel::onTokenChange,
                placeholder = stringResource(R.string.setup_placeholder),
                secret = true,
                imeAction = ImeAction.Done,
                boxFocusRequester = fieldFocus,
                modifier = Modifier.fillMaxWidth(),
            )
            state.message?.let { message ->
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isError) Error else Success,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DarkFlixButton(
                    text = stringResource(if (state.busy) R.string.saving else R.string.save),
                    onClick = viewModel::save,
                    style = DarkFlixButtonStyle.Primary,
                    enabled = state.canSave,
                )
                DarkFlixButton(
                    text = stringResource(R.string.setup_skip),
                    onClick = viewModel::skip,
                    enabled = !state.busy && state.outcome == null,
                )
            }
        }
    }
}

private const val CONFIRMATION_MILLIS = 1_200L
