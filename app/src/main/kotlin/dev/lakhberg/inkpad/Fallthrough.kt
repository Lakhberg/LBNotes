package dev.lakhberg.inkpad

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize

// Pattern from the Android ink-app-builder skill: lets an overlay see pointer events and still
// pass them to sibling composables (InProgressStrokes) underneath.
internal fun Modifier.pointerInputWithSiblingFallthrough(handler: PointerInputEventHandler) =
    this then FallthroughElement(handler)

private class FallthroughNode(handler: PointerInputEventHandler) : PointerInputModifierNode, DelegatingNode() {
    var handler: PointerInputEventHandler
        get() = delegateNode.pointerInputEventHandler
        set(value) { delegateNode.pointerInputEventHandler = value }

    val delegateNode = delegate(SuspendingPointerInputModifierNode(handler))

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) =
        delegateNode.onPointerEvent(pointerEvent, pass, bounds)

    override fun onCancelPointerInput() = delegateNode.onCancelPointerInput()
    override fun sharePointerInputWithSiblings() = true
}

private data class FallthroughElement(val handler: PointerInputEventHandler) : ModifierNodeElement<FallthroughNode>() {
    override fun create() = FallthroughNode(handler)
    override fun update(node: FallthroughNode) { node.handler = handler }
    override fun InspectorInfo.inspectableProperties() { name = "pointerInputWithSiblingFallthrough" }
}
