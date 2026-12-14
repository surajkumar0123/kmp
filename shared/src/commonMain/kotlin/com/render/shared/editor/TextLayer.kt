package com.render.shared.editor

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.render.shared.timeline.TextItem
import kotlin.math.roundToInt

private val EMOJIS = listOf("😀", "😂", "😍", "😎", "🥳", "😢", "🔥", "❤️", "👍", "🎉", "✨", "💯", "🎵", "📍")

/**
 * Draws a clip's text over the preview, sized the way the export draws it.
 * This box must be exactly the video frame.
 *
 * While [editable], dragging anywhere on the video moves the chosen text,
 * so the finger does not have to cover it.
 */
@Composable
internal fun TextLayer(
    texts: List<TextItem>,
    activeId: Int?,
    editable: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (id: Int, x: Float, y: Float) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val scale = minOf(width, height) / 720f
        val density = LocalDensity.current
        val items by rememberUpdatedState(texts)
        val active by rememberUpdatedState(activeId)
        val move by rememberUpdatedState(onMove)
        val select by rememberUpdatedState(onSelect)
        // The text being dragged and how far it has moved, in pixels.
        var drag by remember { mutableStateOf<Pair<Int, Offset>?>(null) }

        fun release() {
            val (id, offset) = drag ?: return
            drag = null
            val item = items.firstOrNull { it.id == id } ?: return
            move(id, (item.x + offset.x / width).coerceIn(0f, 1f), (item.y + offset.y / height).coerceIn(0f, 1f))
        }

        fun moveBy(id: Int, amount: Offset) {
            val soFar = drag?.takeIf { it.first == id }?.second ?: Offset.Zero
            drag = id to soFar + amount
        }

        if (editable) {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(width, height) {
                        detectTapGestures { tap -> active?.let { move(it, tap.x / width, tap.y / height) } }
                    }
                    .pointerInput(width, height) {
                        detectDragGestures(onDragEnd = { release() }, onDragCancel = { drag = null }) { change, amount ->
                            change.consume()
                            active?.let { moveBy(it, amount) }
                        }
                    },
            )
        }
        texts.forEach { item ->
            key(item.id) {
                Text(
                    text = item.text,
                    color = Color(item.color.argb),
                    fontSize = with(density) { (item.size.px * scale).toSp() },
                    softWrap = false,
                    modifier = Modifier
                        // Centred on its point, and free to be wider than the frame.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(Constraints())
                            val offset = drag?.takeIf { it.first == item.id }?.second ?: Offset.Zero
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(
                                    (item.x * width + offset.x - placeable.width / 2f).roundToInt(),
                                    (item.y * height + offset.y - placeable.height / 2f).roundToInt(),
                                )
                            }
                        }
                        .then(
                            if (editable && item.id == activeId) Modifier.border(1.dp, Color.White) else Modifier,
                        )
                        .pointerInput(item.id, width, height) {
                            detectDragGestures(
                                onDragStart = { select(item.id) },
                                onDragEnd = { release() },
                                onDragCancel = { drag = null },
                            ) { change, amount ->
                                change.consume()
                                moveBy(item.id, amount)
                            }
                        },
                )
            }
        }
    }
}

/**
 * Typing happens in a bar above the keyboard, so the video stays visible and shows
 * the text as it is typed. There is nothing to confirm: the text is applied by the
 * keyboard's done key, by closing the keyboard or by tapping the video.
 */
@Composable
internal fun TextInputBar(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    val done by rememberUpdatedState(onDone)
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var keyboardWasOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(keyboardOpen) {
        if (keyboardOpen) keyboardWasOpen = true else if (keyboardWasOpen) done()
    }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            EMOJIS.forEach { emoji ->
                TextButton(onClick = { onChange(value + emoji) }) { Text(emoji) }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            placeholder = { Text("Type your text") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}
