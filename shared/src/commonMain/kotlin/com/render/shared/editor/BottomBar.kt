package com.render.shared.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.render.shared.timeline.AudioClip
import kotlin.math.roundToInt

/** One button of the tool row. A [dividerBefore] starts a new group. */
internal class Action(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val dividerBefore: Boolean = false,
    val onClick: () -> Unit,
)

/** All tools in one row that scrolls sideways, the most used ones first. */
@Composable
internal fun ToolRow(actions: List<Action>) {
    val scroll = rememberScrollState()
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceVariant)
            .drawWithContent {
                drawContent()
                val edge = 40.dp.toPx()
                val solid = colors.surfaceVariant
                if (scroll.canScrollBackward) {
                    drawRect(Brush.horizontalGradient(listOf(solid, Color.Transparent), endX = edge))
                }
                if (scroll.canScrollForward) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, solid), startX = size.width - edge))
                }
            }
            .mouseScroll { scroll.dispatchRawDelta(it) }
            .horizontalScroll(scroll)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action ->
            if (action.dividerBefore) {
                Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(32.dp).background(colors.outline))
            }
            val content by animateColorAsState(
                (if (action.selected) colors.primary else colors.onSurface)
                    .copy(alpha = if (action.enabled) 1f else 0.3f),
            )
            val fill by animateColorAsState(
                if (action.selected) colors.secondaryContainer else colors.surfaceVariant,
            )
            val press = remember { MutableInteractionSource() }
            Column(
                Modifier.width(64.dp).height(56.dp)
                    .pressScale(press)
                    .clip(RoundedCornerShape(12.dp))
                    .background(fill)
                    .clickable(press, LocalIndication.current, enabled = action.enabled) { action.onClick() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(action.icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(5.dp))
                Text(action.label, color = content, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

/** Shown instead of the tools while a clip on the audio track is selected. */
@Composable
internal fun AudioClipBar(audio: AudioClip, timeMs: Long, store: EditorStore) {
    var volume by remember(audio.id, audio.volume) { mutableFloatStateOf(audio.volume) }
    var showVolume by remember(audio.id) { mutableStateOf(false) }

    Column {
        if (showVolume) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Volume ${(volume * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = volume,
                    onValueChange = { volume = it },
                    onValueChangeFinished = {
                        store.setAudioVolume(volume)
                        showVolume = false
                    },
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            }
        }
        ToolRow(
            listOf(
                Action(Icons.Back, "Back") { store.selectAudio(null) },
                Action(Icons.Volume, "Volume", selected = showVolume) { showVolume = !showVolume },
                Action(Icons.Split, "Split", enabled = audio.canSplitAt(timeMs)) { store.splitAudio(timeMs) },
                Action(Icons.MoveHere, "Move here") { store.moveAudio(timeMs) },
                Action(Icons.Fade, "Fade in", selected = audio.fadeIn) {
                    store.setAudioFade(fadeIn = !audio.fadeIn, fadeOut = audio.fadeOut)
                },
                Action(Icons.Fade, "Fade out", selected = audio.fadeOut) {
                    store.setAudioFade(fadeIn = audio.fadeIn, fadeOut = !audio.fadeOut)
                },
                Action(Icons.Copy, "Copy") { store.duplicateAudio() },
                Action(Icons.Delete, "Delete") { store.removeAudio() },
            ),
        )
    }
}
