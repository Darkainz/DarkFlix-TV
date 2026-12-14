package com.darkflix.tv.ui.components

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
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary
import kotlinx.coroutines.launch

/** Base dialog: dark rounded panel, title, content. Back dismisses it. */
@Composable
fun DarkFlixDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = modifier
                .width(640.dp)
                .clip(DarkFlixShapes.Dialog)
                .background(DarkFlixSurface)
                .border(1.dp, DarkFlixSubtleBorder, DarkFlixShapes.Dialog)
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.headlineSmall, color = DarkFlixTextPrimary)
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
        Text(text = message, style = MaterialTheme.typography.bodyLarge, color = DarkFlixTextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            DarkFlixButton(text = "Annuler", onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus))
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
            Text(text = hint, style = MaterialTheme.typography.bodyMedium, color = DarkFlixTextSecondary)
        }
        DarkFlixTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = if (secret) "Nouvelle valeur" else "Valeur",
            secret = secret,
            imeAction = ImeAction.Done,
            boxFocusRequester = fieldFocus,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            DarkFlixButton(
                text = "Enregistrer",
                style = DarkFlixButtonStyle.Primary,
                enabled = text.isNotBlank(),
                onClick = {
                    onConfirm(text.trim())
                    onDismiss()
                },
            )
            DarkFlixButton(
                text = "Effacer",
                onClick = {
                    onConfirm(null)
                    onDismiss()
                },
            )
            DarkFlixButton(text = "Annuler", onClick = onDismiss)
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
                .border(
                    width = 2.dp,
                    color = if (textFocused) DarkFlixFocusBorder.copy(alpha = 0.6f) else DarkFlixSubtleBorder,
                    shape = DarkFlixShapes.Card,
                )
                .focusRequester(textFocus)
                .onFocusChanged { textFocused = it.isFocused }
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
            Text(text = text, style = MaterialTheme.typography.bodyLarge, color = DarkFlixTextPrimary)
        }
        DarkFlixButton(text = "Fermer", onClick = onDismiss)
    }
    LaunchedEffect(Unit) { textFocus.requestFocusSafely() }
}

private const val SCROLL_STEP_PX = 180f
