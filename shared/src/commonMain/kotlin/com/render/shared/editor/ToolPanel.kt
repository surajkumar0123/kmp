package com.render.shared.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.render.shared.audio.VoiceEffect
import com.render.shared.timeline.Clip
import com.render.shared.timeline.CropRatio
import com.render.shared.timeline.TextColor
import com.render.shared.timeline.TextItem
import com.render.shared.timeline.TextSize
import com.render.shared.timeline.VideoFilter

private val STICKERS = listOf(
    "😀", "😂", "🥰", "😎", "🤩", "😭", "😡", "🤯", "🔥", "❤️", "💔", "👍", "👏", "🙏",
    "🎉", "🎂", "✨", "⭐", "💯", "🎵", "📍", "✅", "❌", "➡️", "⬇️", "👀", "🐶", "🌈",
)
private val SPEEDS = listOf(0.5f, 1f, 1.5f, 2f, 3f)
private val CLIP_VOLUMES = listOf(0f to "Mute", 0.5f to "50%", 1f to "100%", 1.5f to "150%", 2f to "200%")

/** A panel of options opened from the bottom bar. */
internal enum class Tool(val title: String) {
    CANVAS("Canvas shape"),
    STICKER("Stickers"),
    TEXT("Text"),
    FILTER("Filters"),
    ADJUST("Adjust picture"),
    FADE("Fade"),
    CUT("Cut parts"),
    SPEED("Speed"),
    VOLUME("Volume"),
    VOICE("Voice effect"),
    CROP("Crop"),
}

/** Parts of the current clip marked with Cut parts. [start] is waiting for its end. */
internal data class CutMarks(val start: Long? = null, val ranges: List<LongRange> = emptyList())

/** Options of the open tool. Clip settings apply to every selected clip. */
@Composable
internal fun ToolPanel(
    tool: Tool,
    clip: Clip,
    positionMs: Long,
    store: EditorStore,
    canvas: CropRatio,
    cuts: CutMarks,
    onCutsChange: (CutMarks) -> Unit,
    activeText: TextItem?,
    onSelectText: (Int) -> Unit,
    onNewText: () -> Unit,
    onEditText: (TextItem) -> Unit,
    onClose: () -> Unit,
) {
    /** For settings where one tap is the whole job: apply it and get out of the way. */
    fun choose(change: () -> Unit) {
        change()
        onClose()
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tool.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Close,
                contentDescription = "Close",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onClose).padding(4.dp).size(18.dp),
            )
        }
        when (tool) {
            Tool.FADE -> ScrollRow {
                Option("Fade in", clip.fadeIn) {
                    val fade = !clip.fadeIn
                    store.editClips { it.copy(fadeIn = fade) }
                }
                Option("Fade out", clip.fadeOut) {
                    val fade = !clip.fadeOut
                    store.editClips { it.copy(fadeOut = fade) }
                }
            }
            Tool.CANVAS -> ScrollRow {
                CropRatio.entries.forEach { ratio ->
                    Option(ratio.label, canvas == ratio) { choose { store.setCanvas(ratio) } }
                }
            }
            Tool.STICKER -> ScrollRow {
                STICKERS.forEach { sticker ->
                    Text(
                        sticker,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.clickable { store.addText(sticker, TextSize.HUGE, y = 0.5f) }
                            .padding(6.dp),
                    )
                }
            }
            Tool.ADJUST -> {
                Adjustment("Brightness", clip.brightness) { value -> store.editClips { it.copy(brightness = value) } }
                Adjustment("Contrast", clip.contrast) { value -> store.editClips { it.copy(contrast = value) } }
                Adjustment("Colour", clip.saturation) { value -> store.editClips { it.copy(saturation = value) } }
            }
            Tool.SPEED -> ScrollRow {
                SPEEDS.forEach { speed ->
                    Option("${speed}x", clip.speed == speed) { choose { store.editClips { it.copy(speed = speed) } } }
                }
            }
            Tool.VOLUME -> ScrollRow {
                CLIP_VOLUMES.forEach { (volume, label) ->
                    Option(label, clip.volume == volume) { choose { store.editClips { it.copy(volume = volume) } } }
                }
            }
            Tool.VOICE -> ScrollRow {
                VoiceEffect.entries.forEach { voice ->
                    Option(voice.label, clip.voice == voice) { choose { store.editClips { it.copy(voice = voice) } } }
                }
            }
            Tool.FILTER -> ScrollRow {
                VideoFilter.entries.forEach { filter ->
                    Option(filter.label, clip.filter == filter) { choose { store.editClips { it.copy(filter = filter) } } }
                }
            }
            Tool.CROP -> ScrollRow {
                CropRatio.entries.forEach { crop ->
                    Option(crop.label, clip.crop == crop) { choose { store.editClips { it.copy(crop = crop) } } }
                }
                Option("Rotate", selected = false) {
                    store.editClips { it.copy(rotation = (it.rotation + 90) % 360) }
                }
            }
            Tool.TEXT -> TextOptions(clip, store, activeText, onSelectText, onNewText, onEditText)
            Tool.CUT -> CutOptions(positionMs, cuts, onCutsChange, store)
        }
    }
}

@Composable
private fun TextOptions(
    clip: Clip,
    store: EditorStore,
    active: TextItem?,
    onSelect: (Int) -> Unit,
    onNew: () -> Unit,
    onEdit: (TextItem) -> Unit,
) {
    ScrollRow {
        Button(onClick = onNew) { Text("Add text") }
        clip.texts.forEach { item ->
            Option(item.text.shortened(), item.id == active?.id) { onSelect(item.id) }
        }
    }
    if (active == null) return

    ScrollRow {
        TextSize.entries.forEach { size ->
            Option(size.label, active.size == size) { store.editText(active.id) { it.copy(size = size) } }
        }
        TextColor.entries.forEach { color ->
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(color.argb))
                    .border(
                        width = if (active.color == color) 3.dp else 1.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = CircleShape,
                    )
                    .clickable { store.editText(active.id) { it.copy(color = color) } },
            )
        }
        TextButton(onClick = { onEdit(active) }) { Text("Edit") }
        TextButton(onClick = { store.removeText(active.id) }) { Text("Delete") }
    }
    Text("Drag anywhere on the video to place the text", style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun CutOptions(positionMs: Long, cuts: CutMarks, onChange: (CutMarks) -> Unit, store: EditorStore) {
    Text(
        if (cuts.start == null) "Scroll to where a part begins, then mark it."
        else "Now scroll to where the part ends.",
        style = MaterialTheme.typography.labelSmall,
    )
    ScrollRow {
        val start = cuts.start
        if (start == null) {
            Button(onClick = { onChange(cuts.copy(start = positionMs)) }) { Text("Mark start") }
        } else {
            Button(
                onClick = {
                    val range = minOf(start, positionMs)..maxOf(start, positionMs)
                    onChange(CutMarks(ranges = cuts.ranges + listOf(range)))
                },
            ) { Text("Mark end") }
        }
        cuts.ranges.forEachIndexed { index, range ->
            Option("${formatTime(range.first)}–${formatTime(range.last)} ✕", selected = true) {
                onChange(cuts.copy(ranges = cuts.ranges.filterIndexed { other, _ -> other != index }))
            }
        }
        if (cuts.ranges.isNotEmpty()) {
            Button(
                onClick = {
                    store.keepParts(cuts.ranges)
                    onChange(CutMarks())
                },
            ) { Text("Keep ${cuts.ranges.size} part(s)") }
        }
    }
}

/** A slider from -1 to 1 that applies on release, so one drag is one undo step. */
@Composable
private fun Adjustment(label: String, value: Float, onChange: (Float) -> Unit) {
    var draft by remember(value) { mutableFloatStateOf(value) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(80.dp))
        Slider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = { onChange(draft) },
            valueRange = -1f..1f,
            modifier = Modifier.weight(1f).height(32.dp),
        )
    }
}

/** Shortens a label without cutting an emoji in half. */
private fun String.shortened(max: Int = 12): String {
    if (length <= max) return this
    val end = if (this[max - 1].isHighSurrogate()) max - 1 else max
    return substring(0, end) + "…"
}

@Composable
private fun ScrollRow(content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier.fillMaxWidth().mouseScroll { scroll.dispatchRawDelta(it) }.horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}
