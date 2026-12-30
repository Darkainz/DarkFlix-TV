package com.darkflix.tv.ui.components

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Umbra
import kotlinx.coroutines.launch

/**
 * Base dialog: dark rounded panel, title, content. Back dismisses it unless [dismissOnBackPress]
 * is false; an outside press or Back only reaches [onDismiss] when the matching flag is true.
 */
@Composable
fun DarkFlixDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Column(
            modifier = modifier
                .width(640.dp)
                .clip(DarkFlixShapes.Dialog)
                .background(Umbra)
                .border(1.dp, Glass15, DarkFlixShapes.Dialog)
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.headlineSmall, color = Bone)
            content()
        }
    }
}

/** Yes/no confirmation. The focus starts on "Annuler" so a stray OK never destroys data. */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    DarkFlixDialog(title = title, onDismiss = onDismiss) {
        Text(text = message, style = MaterialTheme.typography.bodyLarge, color = BoneSoft)
        Row(horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap)) {
            DarkFlixButton(text = stringResource(R.string.cancel), onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus))
            DarkFlixButton(
                text = confirmLabel,
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                style = DarkFlixButtonStyle.Primary,
            )
        }
    }
    LaunchedEffect(Unit) { cancelFocus.requestFocusSafely() }
}

/**
 * Edits one text value (provider settings). Secret values are never pre-filled nor shown: the field
 * starts empty and "Effacer" removes the stored value.
 */
@Composable
fun TextInputDialog(
    title: String,
    initialValue: String,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
    hint: String = "",
    secret: Boolean = false,
) {
    var text by remember { mutableStateOf(if (secret) "" else initialValue) }
    val fieldFocus = remember { FocusRequester() }
    DarkFlixDialog(title = title, onDismiss = onDismiss) {
        if (hint.isNotBlank()) {
            Text(text = hint, style = MaterialTheme.typography.bodyMedium, color = BoneSoft)
        }
        DarkFlixTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = stringResource(if (secret) R.string.new_value else R.string.value),
            secret = secret,
            imeAction = ImeAction.Done,
            boxFocusRequester = fieldFocus,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap)) {
            DarkFlixButton(
                text = stringResource(R.string.save),
                style = DarkFlixButtonStyle.Primary,
                enabled = text.isNotBlank(),
                onClick = {
                    onConfirm(text.trim())
                    onDismiss()
                },
            )
            DarkFlixButton(
                text = stringResource(R.string.clear),
                onClick = {
                    onConfirm(null)
                    onDismiss()
                },
            )
            DarkFlixButton(text = stringResource(R.string.cancel), onClick = onDismiss)
        }
    }
    LaunchedEffect(Unit) { fieldFocus.requestFocusSafely() }
}

/**
 * Long text (full synopsis) that scrolls with the D-pad: the text block is focusable and Up/Down
 * scroll it; the close button stays reachable below.
 */
@Composable
fun LongTextDialog(title: String, text: String, onDismiss: () -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val textFocus = remember { FocusRequester() }
    var textFocused by remember { mutableStateOf(false) }
    DarkFlixDialog(title = title, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .heightIn(max = 360.dp)
                .clip(DarkFlixShapes.Card)
                .focusRequester(textFocus)
                .onFocusChanged { textFocused = it.isFocused }
                .darkFlixFocusTreatment(
                    shape = DarkFlixShapes.Card,
                    focused = textFocused,
                    glowAlpha = 0.25f,
                    ringAlpha = 0.5f,
                    baseRingWidth = 0.dp,
                )
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> scroll.canScrollForward.also { canScroll ->
                            if (canScroll) scope.launch { scroll.animateScrollBy(SCROLL_STEP_PX) }
                        }
                        Key.DirectionUp -> scroll.canScrollBackward.also { canScroll ->
                            if (canScroll) scope.launch { scroll.animateScrollBy(-SCROLL_STEP_PX) }
                        }
                        else -> false
                    }
                }
                .focusable()
                .verticalScroll(scroll)
                .padding(16.dp),
        ) {
            Text(text = text, style = MaterialTheme.typography.bodyLarge, color = Bone)
        }
        DarkFlixButton(text = stringResource(R.string.close), onClick = onDismiss)
    }
    LaunchedEffect(Unit) { textFocus.requestFocusSafely() }
}

private const val SCROLL_STEP_PX = 180f
