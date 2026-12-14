package com.render.shared.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val WHEEL_STEP = 48.dp

/**
 * A mouse has no sideways swipe, so this turns the wheel, and dragging, into sideways
 * scrolling. [onScroll] gets the distance in pixels, positive towards the end.
 * Touch is left to the normal scrolling.
 */
@Composable
internal fun Modifier.mouseScroll(onScroll: (pixels: Float) -> Unit): Modifier {
    val scroll by rememberUpdatedState(onScroll)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            var travelled = 0f
            var dragging = false
            // Set when something inside, such as a trim handle, is using the drag.
            var taken = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.first()
                if (event.type == PointerEventType.Scroll) {
                    if (!change.isConsumed) {
                        val delta = change.scrollDelta
                        val amount = if (abs(delta.x) > abs(delta.y)) delta.x else delta.y
                        scroll(amount * WHEEL_STEP.toPx())
                        change.consume()
                    }
                } else if (change.type == PointerType.Mouse && change.pressed) {
                    if (change.isConsumed) taken = true
                    if (!taken) {
                        val moved = change.positionChange().x
                        travelled += moved
                        if (dragging) {
                            scroll(-moved)
                            change.consume()
                        } else if (abs(travelled) > viewConfiguration.touchSlop) {
                            dragging = true
                            scroll(-travelled)
                            change.consume()
                        }
                    }
                } else {
                    travelled = 0f
                    dragging = false
                    taken = false
                }
            }
        }
    }
}
