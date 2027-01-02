package com.darkflix.tv.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.toSize

/**
 * For the first item of a vertical list: focus anywhere inside it asks for a whole viewport starting
 * [topInsetPx] above the item, instead of the focused element. The TV pivot scrolling would otherwise
 * cut off the top bar or the title.
 */
internal fun Modifier.alignToViewportTop(viewportHeightPx: Float, topInsetPx: Float = 0f): Modifier =
    then(AlignElement(viewportHeightPx, topInsetPx))

private data class AlignElement(val viewportHeightPx: Float, val topInsetPx: Float) :
    ModifierNodeElement<AlignNode>() {
    override fun create() = AlignNode(viewportHeightPx, topInsetPx)

    override fun update(node: AlignNode) {
        node.viewportHeightPx = viewportHeightPx
        node.topInsetPx = topInsetPx
    }
}

private class AlignNode(var viewportHeightPx: Float, var topInsetPx: Float) :
    Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        // One pixel short of the viewport, so rounding never makes it "larger than the container".
        bringIntoView { Rect(0f, -topInsetPx, 1f, viewportHeightPx - topInsetPx - 1f) }
    }
}

/** Focus anywhere inside brings the whole element into view: a card with the text below its artwork. */
internal fun Modifier.bringWholeIntoView(): Modifier = then(WholeElement)

private object WholeElement : ModifierNodeElement<WholeNode>() {
    override fun create() = WholeNode()
    override fun update(node: WholeNode) = Unit
    override fun hashCode() = "bringWholeIntoView".hashCode()
    override fun equals(other: Any?) = other === this
}

private class WholeNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView { if (isAttached) requireLayoutCoordinates().size.toSize().toRect() else null }
    }
}
