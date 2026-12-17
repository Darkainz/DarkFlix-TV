package com.darkflix.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixPrimaryButtonStyle
import com.darkflix.tv.ui.theme.DarkFlixSettingsRowTitleStyle
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass10
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShapeOutline(
    outline: Outline,
    brush: Brush,
    style: DrawStyle = Fill,
) {
    when (outline) {
        is Outline.Rectangle -> drawRect(brush, topLeft = outline.rect.topLeft, size = outline.rect.size, style = style)
        is Outline.Rounded -> drawRoundRect(
            brush,
            topLeft = Offset(outline.roundRect.left, outline.roundRect.top),
            size = Size(outline.roundRect.width, outline.roundRect.height),
            cornerRadius = outline.roundRect.topLeftCornerRadius,
            style = style,
        )
        is Outline.Generic -> drawPath(outline.path, brush, style = style)
    }
}

private const val GLOW_LAYERS = 12
private const val GLOW_CLIPPED_LAYERS = 24
private val GLOW_SPREAD = 14.dp
private val GLOW_OFFSET_Y = 2.dp

/**
 * Soft halo without blur, drawn only outside the element so translucent surfaces are not tinted.
 * Corners grow with each layer, and the alphas are chosen so the stack fades quadratically from
 * [peakAlpha] at the edge to nothing at [GLOW_SPREAD].
 */
private fun DrawScope.drawFocusGlow(outline: Outline, peakAlpha: Float) {
    if (outline is Outline.Generic) return drawFocusGlowClipped(outline, peakAlpha)
    val corner = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius ?: CornerRadius.Zero
    val step = GLOW_SPREAD.toPx() / GLOW_LAYERS
    val offsetY = GLOW_OFFSET_Y.toPx()
    // One ring per layer: every pixel is painted once, and there is no clip to evaluate.
    for (layer in 1..GLOW_LAYERS) {
        val mid = step * layer - step / 2
        val remaining = 1f - (layer - 1f) / GLOW_LAYERS
        drawRoundRect(
            color = Ember.copy(alpha = peakAlpha * remaining * remaining),
            topLeft = Offset(-mid, -mid + offsetY),
            size = Size(size.width + mid * 2, size.height + mid * 2),
            cornerRadius = CornerRadius(corner.x + mid, corner.y + mid),
            style = Stroke(step),
        )
    }
}

/** Halo for shapes that are not a rounded rectangle: stacked fills outside a clip. */
private fun DrawScope.drawFocusGlowClipped(outline: Outline, peakAlpha: Float) {
    val corner = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius ?: CornerRadius.Zero
    val inside = Path().apply { addOutline(outline) }
    val spread = GLOW_SPREAD.toPx()
    val offsetY = GLOW_OFFSET_Y.toPx()
    clipPath(inside, ClipOp.Difference) {
        var outer = 0f
        for (layer in GLOW_CLIPPED_LAYERS downTo 1) {
            val grow = spread * layer / GLOW_CLIPPED_LAYERS
            val remaining = 1f - (layer - 1f) / GLOW_CLIPPED_LAYERS
            val target = peakAlpha * remaining * remaining
            drawRoundRect(
                color = Ember.copy(alpha = ((target - outer) / (1f - outer)).coerceIn(0f, 1f)),
                topLeft = Offset(-grow, -grow + offsetY),
                size = Size(size.width + grow * 2, size.height + grow * 2),
                cornerRadius = CornerRadius(corner.x + grow, corner.y + grow),
            )
            outer = target
        }
    }
}

/** Draws the shared focus halo and ring used by interactive base components. */
@Composable
internal fun Modifier.darkFlixFocusTreatment(
    shape: Shape,
    focused: Boolean,
    glowAlpha: Float = 0.45f,
    ringWidth: Dp = 1.5.dp,
    ringAlpha: Float = 1f,
    baseRingWidth: Dp = 1.dp,
    doubleRing: Boolean = false,
): Modifier {
    val progress by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "darkflix-focus",
    )

    return drawBehind {
        if (progress > 0f) {
            drawFocusGlow(shape.createOutline(size, layoutDirection, this), glowAlpha * progress)
        }
    }.drawWithContent {
        drawContent()
        val outline = shape.createOutline(size, layoutDirection, this)
        if (progress > 0f) {
            if (doubleRing) {
                drawShapeOutline(outline, SolidColor(Void), style = Stroke(width = 2.dp.toPx()))
                // inset() throws when the element is narrower or shorter than twice the inset, which
                // happens for a focused control that has not been given a real size (phone layouts).
                val ringInset = 2.dp.toPx()
                if (size.width > ringInset * 2 && size.height > ringInset * 2) {
                    inset(ringInset, ringInset) {
                        val innerOutline = shape.createOutline(size, layoutDirection, this)
                        drawShapeOutline(
                            innerOutline,
                            SolidColor(Bone.copy(alpha = progress)),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }
            } else {
                drawShapeOutline(
                    outline,
                    SolidColor(Ember.copy(alpha = ringAlpha * progress)),
                    style = Stroke(width = ringWidth.toPx()),
                )
            }
        } else if (baseRingWidth > 0.dp) {
            drawShapeOutline(
                outline,
                SolidColor(Bone.copy(alpha = 0.1f)),
                style = Stroke(width = baseRingWidth.toPx()),
            )
        }
    }
}

/**
 * Focusable card: the shared card focus treatment used by posters, landscape cards, episodes and settings.
 */
@Composable
fun DarkFlixCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = DarkFlixShapes.Card,
    focusedScale: Float = DarkFlixFocus.CardScale,
    containerColor: Color = Umbra,
    focusedContainerColor: Color = Glass15,
    focusedGlowAlpha: Float = 0.45f,
    focusedRingAlpha: Float = 1f,
    baseRingWidth: Dp = 1.dp,
    focusOverride: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // Scaled here rather than by the Surface, so the ring and glow grow with the card.
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "darkflix-card-scale",
    )
    // A plain Box instead of the TV Surface: a row of cards is composed in one frame when the D-pad reaches
    // it, and the Surface's focus, scale, border and colour machinery was the largest part of that cost.
    Box(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .darkFlixFocusTreatment(
                shape = shape,
                focused = focused || focusOverride,
                glowAlpha = focusedGlowAlpha,
                ringAlpha = focusedRingAlpha,
                baseRingWidth = baseRingWidth,
            )
            .clip(shape)
            // Read in the draw phase only, so a focus change repaints the card without recomposing it.
            .drawBehind { drawRect(if (focused) focusedContainerColor else containerColor) }
            .cardPress(onClick, onLongClick),
    ) {
        CompositionLocalProvider(LocalContentColor provides Bone) { content() }
    }
}

/**
 * Makes the card focusable and clickable from the remote (a short press of OK/Enter clicks on release,
 * holding it fires the long click once and then no click) and from a touch screen (tap, long press).
 */
@Composable
private fun Modifier.cardPress(onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier {
    val currentClick by rememberUpdatedState(onClick)
    val currentLongClick by rememberUpdatedState(onLongClick)
    val longPressFired = remember { booleanArrayOf(false) }
    return this
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick { currentClick(); true }
            currentLongClick?.let { longClick -> onLongClick { longClick(); true } }
        }
        .onKeyEvent { event ->
            if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) {
                return@onKeyEvent false
            }
            when (event.type) {
                KeyEventType.KeyDown -> {
                    val longClick = currentLongClick
                    if (longClick != null && event.nativeKeyEvent.repeatCount == 1 && !longPressFired[0]) {
                        longPressFired[0] = true
                        longClick()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    if (!longPressFired[0]) currentClick()
                    longPressFired[0] = false
                    true
                }
                else -> false
            }
        }
        .focusable()
        // Touch: a tap clicks, a long press long-clicks. It does not move the D-pad focus or show the focus glow.
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { currentClick() },
                onLongPress = { currentLongClick?.invoke() },
            )
        }
}

/**
 * TV Material buttons and surfaces react to the remote only; this adds the tap of a touch screen.
 * It does not move the D-pad focus.
 */
@Composable
internal fun Modifier.touchTap(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val currentClick by rememberUpdatedState(onClick)
    return if (enabled) pointerInput(Unit) { detectTapGestures(onTap = { currentClick() }) } else this
}

/** Visual weight of a [DarkFlixButton]. */
enum class DarkFlixButtonStyle { Primary, Secondary }

/** TV button with a single shared focus ring and glow treatment. */
@Composable
fun DarkFlixButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: DarkFlixButtonStyle = DarkFlixButtonStyle.Secondary,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    val emberState = style == DarkFlixButtonStyle.Primary || focused
    val targetContainer = when {
        !enabled -> Glass15
        emberState -> Ember
        else -> Glass10
    }
    val targetContent = when {
        !enabled -> Mist
        emberState -> OnEmber
        else -> Bone
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "darkflix-button-container",
    )
    val contentColor by animateColorAsState(
        targetValue = targetContent,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "darkflix-button-content",
    )
    val shape = DarkFlixShapes.Pill
    val transparentBorder = Border(BorderStroke(0.dp, Color.Transparent), shape = shape)
    Button(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .darkFlixFocusTreatment(
                shape = shape,
                focused = focused,
                glowAlpha = 0.55f,
                doubleRing = true,
                baseRingWidth = 0.dp,
            )
            .touchTap(enabled, onClick),
        enabled = enabled,
        scale = ButtonDefaults.scale(focusedScale = 1f),
        shape = ButtonDefaults.shape(shape = shape),
        colors = ButtonDefaults.colors(
            containerColor = containerColor,
            contentColor = contentColor,
            focusedContainerColor = containerColor,
            focusedContentColor = contentColor,
            pressedContainerColor = containerColor,
            pressedContentColor = contentColor,
            disabledContainerColor = containerColor,
            disabledContentColor = contentColor,
        ),
        border = ButtonDefaults.border(
            border = transparentBorder,
            focusedBorder = transparentBorder,
            pressedBorder = transparentBorder,
        ),
        contentPadding = if (text.isBlank()) PaddingValues(12.dp) else PaddingValues(horizontal = 22.dp, vertical = 10.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = text.ifBlank { null }, modifier = Modifier.size(20.dp))
            if (text.isNotBlank()) Box(Modifier.width(DarkFlixSpacing.ButtonGap))
        }
        if (text.isNotBlank()) {
            Text(
                text = text,
                style = if (emberState) DarkFlixPrimaryButtonStyle else MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

/** Selectable chip used for filters and season choices. */
@Composable
fun DarkFlixChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val emberState = selected || focused
    val containerColor by animateColorAsState(
        targetValue = if (emberState) Ember else Glass08,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "darkflix-chip-container",
    )
    val contentColor by animateColorAsState(
        targetValue = if (emberState) OnEmber else Mist,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "darkflix-chip-content",
    )
    val shape = DarkFlixShapes.Pill
    val transparentBorder = Border(BorderStroke(0.dp, Color.Transparent), shape = shape)
    Surface(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .darkFlixFocusTreatment(shape = shape, focused = focused, baseRingWidth = 0.dp)
            .touchTap(onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            contentColor = contentColor,
            focusedContainerColor = containerColor,
            focusedContentColor = contentColor,
            pressedContainerColor = Ember,
            pressedContentColor = OnEmber,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(
            border = transparentBorder,
            focusedBorder = transparentBorder,
            pressedBorder = transparentBorder,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
        )
    }
}

/** Small non-focusable label (source name, "Vu", type). */
@Composable
fun DarkFlixBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Black.copy(alpha = 0.6f),
    contentColor: Color = Color.White,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(DarkFlixShapes.Badge)
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Thin playback progress bar (0..1). */
@Composable
fun WatchProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(4.dp)
            .clip(CircleShape)
            .background(Bone.copy(alpha = 0.2f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(4.dp)
                .background(Ember),
        )
    }
}

/** Focusable settings row with a title, optional description, and a trailing value or switch. */
@Composable
fun SettingsRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    value: String? = null,
    checked: Boolean? = null,
) {
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = DarkFlixShapes.SettingsRow,
        focusedScale = 1f,
        containerColor = Glass08,
        focusedContainerColor = Glass15,
        focusedGlowAlpha = 0.35f,
        baseRingWidth = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = DarkFlixSettingsRowTitleStyle, color = Bone)
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = Mist,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (value != null) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    color = BoneSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(DarkFlixShapes.Pill)
                        .background(Glass08)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (checked != null) SwitchIndicator(checked)
        }
    }
}

/** Visual switch (the row around it handles the click). */
@Composable
fun SwitchIndicator(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(46.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(if (checked) Ember else Glass15)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Bone),
        )
    }
}
