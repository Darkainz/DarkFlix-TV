package com.darkflix.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.isTv

/**
 * Text field that behaves well with a remote and the on-screen keyboard.
 *
 * The visible box is a normal focusable card: moving through it with the D-pad does not pop up the
 * keyboard. Pressing OK starts editing (focus goes to the inner field and the keyboard opens); the
 * keyboard action (Rechercher / OK) ends editing and gives the focus back to the box, so the user can
 * continue with the D-pad. [startEditing] opens the keyboard immediately (used by dialogs).
 */
@Composable
fun DarkFlixTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    secret: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    boxFocusRequester: FocusRequester = remember { FocusRequester() },
    startEditing: Boolean = false,
    textStyle: TextStyle? = null,
    trailingLabel: String? = null,
    fieldHeight: Dp? = null,
    verticalPadding: Dp = 14.dp,
) {
    var editing by remember { mutableStateOf(startEditing) }
    val fieldFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val resolvedTextStyle = textStyle ?: MaterialTheme.typography.bodyLarge
    val isTv = LocalFormFactor.current.isTv

    fun finishEditing() {
        onImeAction()
        keyboard?.hide()
        boxFocusRequester.requestFocusSafely()
        editing = false
    }

    // On TV the keyboard is often closed with Back, which leaves the inner field focused, and a text
    // field consumes Up/Down: without this the user is trapped in the field. Up/Down leave editing and
    // move on with the D-pad; Back gives the focus back to the box instead of leaving the screen.
    fun leaveEditing(direction: FocusDirection?) {
        keyboard?.hide()
        val moved = direction != null && focusManager.moveFocus(direction)
        if (!moved) boxFocusRequester.requestFocusSafely()
        editing = false
    }

    LaunchedEffect(editing) {
        if (editing) {
            // Let the field become focusable (canFocus follows `editing`) before asking for the focus.
            withFrameNanos { }
            fieldFocus.requestFocusSafely()
            keyboard?.show()
        }
    }

    DarkFlixCard(
        onClick = { editing = true },
        modifier = modifier.focusRequester(boxFocusRequester),
        shape = DarkFlixShapes.SearchField,
        focusedScale = 1f,
        containerColor = Glass08,
        focusedContainerColor = Glass08,
        focusedGlowAlpha = 0.25f,
        focusedRingAlpha = 0.5f,
        baseRingWidth = 0.dp,
        focusOverride = editing,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fieldHeight == null) Modifier.heightIn(min = 54.dp) else Modifier.height(fieldHeight))
                .padding(horizontal = 18.dp, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, tint = Mist, modifier = Modifier.size(24.dp))
            }
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(text = placeholder, style = resolvedTextStyle, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = resolvedTextStyle.copy(color = Bone),
                    cursorBrush = SolidColor(Ember),
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        imeAction = imeAction,
                        keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(onAny = { finishEditing() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .onPreviewKeyEvent { event ->
                            if (!editing || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionDown -> { leaveEditing(FocusDirection.Down); true }
                                Key.DirectionUp -> { leaveEditing(FocusDirection.Up); true }
                                Key.Back, Key.Escape -> { leaveEditing(null); true }
                                else -> false
                            }
                        }
                        // On a touch device the field takes the focus (and the keyboard) from a tap itself.
                        .focusProperties { canFocus = editing || !isTv }
                        .onFocusChanged { state ->
                            if (state.isFocused && !isTv) editing = true
                            if (!state.isFocused && editing) editing = false
                        },
                )
            }
            if (!trailingLabel.isNullOrBlank()) {
                Text(
                    text = trailingLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = Mist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
