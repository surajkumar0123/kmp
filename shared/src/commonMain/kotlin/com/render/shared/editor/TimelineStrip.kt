package com.render.shared.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.render.shared.audio.FADE_MS
import com.render.shared.timeline.AudioClip
import com.render.shared.timeline.Clip
import com.render.shared.timeline.MIN_CLIP_MS
import com.render.shared.timeline.Timeline
import com.render.shared.timeline.audioLanes
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val RULER_HEIGHT = 16.dp
private val PICTURE_HEIGHT = 56.dp
private val SOUND_HEIGHT = 22.dp
private val LANE_HEIGHT = 44.dp
private val GAP = 3.dp
private val ADD_WIDTH = 72.dp
private val HANDLE_WIDTH = 18.dp
private val SOUND_COLOR = Color(0xFF1C3A57)
private val AUDIO_COLOR = Color(0xFFB4661C)
/** Marks everything to do with the music track, so it is easy to find on the dark screen. */
private val MUSIC_TINT = Color(0xFFFFB457)
private val SELECT_COLOR = Color.White
/** Times shown on the ruler are this many seconds apart, the smallest that does not crowd. */
private val RULER_STEPS = listOf(1, 2, 5, 10, 30, 60, 300)

/**
 * The video clips, their own sound, and the audio track, scrolling together under a
 * fixed playhead. Tap something to select it; a selected clip can be trimmed, and a
 * selected audio clip can also be dragged along.
 */
@Composable
internal fun TimelineStrip(
    timeline: Timeline,
    timeMs: Long,
    /** How wide one second is drawn. */
    secondWidth: Dp,
    focusedId: String?,
    selectedAudioId: String?,
    markedIds: Set<String>,
    cutRanges: List<LongRange>,
    thumbnails: Map<String, List<ImageBitmap>>,
    waveforms: Map<String, List<Float>>,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onClipClick: (String) -> Unit,
    onSoundClick: (String) -> Unit,
    onTrim: (startMs: Long, endMs: Long) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioMove: (atMs: Long) -> Unit,
    onAudioTrim: (startMs: Long, endMs: Long) -> Unit,
    onAddVideos: () -> Unit,
    onAddAudio: () -> Unit,
) {
    val scroll = rememberScrollState()
    val currentTimeline by rememberUpdatedState(timeline)
    val density = LocalDensity.current
    val pxPerMs = with(density) { secondWidth.toPx() } / 1000f
    fun widthOf(ms: Long): Dp = with(density) { (ms * pxPerMs).toDp() }

    var userScrolling by remember { mutableStateOf(false) }
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)

    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) {
                userScrolling = true
                currentOnScrubStart()
            }
        }
    }
    LaunchedEffect(scroll, pxPerMs) {
        snapshotFlow { scroll.value to scroll.isScrollInProgress }.collect { (value, moving) ->
            if (userScrolling) {
                currentOnScrub((value / pxPerMs).roundToLong())
                if (!moving) userScrolling = false
            }
        }
    }
    // Follows playback and taps, but never fights the finger.
    LaunchedEffect(timeMs, userScrolling, scroll.maxValue, pxPerMs) {
        if (!userScrolling) scroll.scrollTo((timeMs * pxPerMs).roundToInt())
    }

    val lanes = timeline.audioLanes()
    val rows = maxOf(1, lanes.size)
    val height = RULER_HEIGHT + PICTURE_HEIGHT + GAP + SOUND_HEIGHT + (GAP + LANE_HEIGHT) * rows

    // Where the mouse has scrolled to; several wheel steps can arrive between two frames.
    var mouseTimeMs by remember { mutableStateOf(timeMs) }
    LaunchedEffect(timeMs) { mouseTimeMs = timeMs }
    val currentPxPerMs by rememberUpdatedState(pxPerMs)
    val mouse = Modifier.mouseScroll { pixels ->
        currentOnScrubStart()
        mouseTimeMs = (mouseTimeMs + (pixels / currentPxPerMs).roundToLong()).coerceIn(0, currentTimeline.durationMs)
        currentOnScrub(mouseTimeMs)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().height(height).then(mouse)) {
        val half = maxWidth / 2
        val audioEndMs = timeline.audio.maxOfOrNull { it.untilMs } ?: 0L
        val laneWidth = half * 2 + maxOf(widthOf(timeline.durationMs) + ADD_WIDTH, widthOf(audioEndMs))

        Column(Modifier.horizontalScroll(scroll)) {
            val step = RULER_STEPS.firstOrNull { widthOf(it * 1_000L) >= 56.dp } ?: RULER_STEPS.last()
            Box(Modifier.width(laneWidth).height(RULER_HEIGHT)) {
                for (second in 0..(timeline.durationMs / 1_000).toInt() step step) {
                    Text(
                        "${second / 60}:${(second % 60).toString().padStart(2, '0')}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.offset(x = half + widthOf(second * 1_000L)),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(half))
                timeline.clips.forEach { clip ->
                    key(clip.id) {
                        ClipBlock(
                            clip = clip,
                            focused = clip.id == focusedId && selectedAudioId == null,
                            marked = clip.id in markedIds,
                            cutRanges = if (clip.id == focusedId) cutRanges else emptyList(),
                            thumbnails = thumbnails[clip.sourceUri].orEmpty(),
                            pxPerMs = pxPerMs,
                            onClick = { onClipClick(clip.id) },
                            onTrim = onTrim,
                        )
                    }
                }
                Box(
                    Modifier.padding(start = 8.dp).size(PICTURE_HEIGHT)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AccentBrush)
                        .clickable(onClick = onAddVideos),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Plus, contentDescription = "Add videos", tint = Color.White)
                }
                Spacer(Modifier.width(half))
            }
            Spacer(Modifier.height(GAP))
            // Each video's own sound, under its pictures.
            Row {
                Spacer(Modifier.width(half))
                timeline.clips.forEach { clip ->
                    key(clip.id) {
                        SoundBlock(clip, waveforms[clip.sourceUri].orEmpty(), widthOf(clip.durationMs)) {
                            onSoundClick(clip.id)
                        }
                    }
                }
                Spacer(Modifier.width(half))
            }
            // The audio track.
            repeat(rows) { row ->
                Spacer(Modifier.height(GAP))
                Box(Modifier.width(laneWidth).height(LANE_HEIGHT)) {
                    val lane = lanes.getOrNull(row)
                    val trackWidth = maxOf(widthOf(timeline.durationMs), 180.dp)
                    Box(
                        Modifier.offset(x = half)
                            .width(trackWidth)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MUSIC_TINT.copy(alpha = 0.13f))
                            .border(1.dp, MUSIC_TINT.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .clickable(enabled = lane == null, onClick = onAddAudio),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (lane == null) {
                            Row(
                                Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Plus,
                                    contentDescription = null,
                                    tint = MUSIC_TINT,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    "Add music or sound",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MUSIC_TINT,
                                    maxLines = 1,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
                    }
                    lane?.forEach { audio ->
                        key(audio.id) {
                            AudioBlock(
                                audio = audio,
                                selected = audio.id == selectedAudioId,
                                waveform = waveforms[audio.sourceUri].orEmpty(),
                                origin = half,
                                pxPerMs = pxPerMs,
                                onClick = { onAudioClick(audio.id) },
                                onMove = onAudioMove,
                                onTrim = onAudioTrim,
                            )
                        }
                    }
                }
            }
        }
        // Stays at the left edge to say what each row is. The music one also adds another sound.
        val soundTop = RULER_HEIGHT + PICTURE_HEIGHT + GAP
        val musicTop = soundTop + SOUND_HEIGHT + GAP
        TrackBadge(Icons.Volume, "Video sound", MaterialTheme.colorScheme.onSurfaceVariant, soundTop, SOUND_HEIGHT)
        TrackBadge(Icons.Music, "Add music", MUSIC_TINT, musicTop, LANE_HEIGHT, onClick = onAddAudio)
        // The playhead stays put while everything else moves.
        Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(Color.White))
    }
}

/** A small round label pinned to the left of a row that starts at [top]. */
@Composable
private fun TrackBadge(
    icon: ImageVector,
    description: String,
    tint: Color,
    top: Dp,
    rowHeight: Dp,
    onClick: (() -> Unit)? = null,
) {
    val size = if (onClick == null) 20.dp else 34.dp
    Box(
        Modifier.offset(x = 2.dp, y = top + (rowHeight - size) / 2)
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = onClick != null) { onClick?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(size * 0.6f))
    }
}

/** Draws the loudness between [startMs] and [endMs] of a source. */
private fun DrawScope.drawWave(waveform: List<Float>, startMs: Long, endMs: Long, sourceMs: Long) {
    if (waveform.isEmpty()) return
    val step = 4.dp.toPx()
    var x = step / 2
    while (x < size.width) {
        val time = startMs + x / size.width * (endMs - startMs)
        val index = (time / sourceMs * waveform.size).toInt()
        val half = (waveform[index.coerceIn(waveform.indices)] * size.height / 2).coerceAtLeast(1f)
        drawLine(Color.White, Offset(x, size.height / 2 - half), Offset(x, size.height / 2 + half), step / 2)
        x += step
    }
}

/** A dark wedge over each faded end. */
private fun DrawScope.drawFades(fadeIn: Boolean, fadeOut: Boolean, fadeWidth: Float) {
    val width = minOf(fadeWidth, size.width / 2)
    val shade = Color.Black.copy(alpha = 0.65f)
    if (fadeIn) {
        val wedge = Path().apply {
            moveTo(0f, 0f)
            lineTo(width, 0f)
            lineTo(0f, size.height)
            close()
        }
        drawPath(wedge, shade)
    }
    if (fadeOut) {
        val wedge = Path().apply {
            moveTo(size.width, 0f)
            lineTo(size.width - width, 0f)
            lineTo(size.width, size.height)
            close()
        }
        drawPath(wedge, shade)
    }
}

@Composable
private fun SoundBlock(clip: Clip, waveform: List<Float>, width: Dp, onClick: () -> Unit) {
    Box(
        Modifier.width(width).height(SOUND_HEIGHT)
            .padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (clip.volume == 0f) MaterialTheme.colorScheme.surfaceVariant else SOUND_COLOR)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (clip.volume == 0f) {
            Icon(Icons.Mute, contentDescription = "Muted", modifier = Modifier.size(14.dp))
        } else {
            Canvas(Modifier.fillMaxSize()) {
                drawWave(waveform, clip.startMs, clip.endMs, clip.sourceDurationMs)
            }
        }
    }
}

/** A clip on the audio track. Once selected, drag its middle to move it or its ends to trim it. */
@Composable
private fun AudioBlock(
    audio: AudioClip,
    selected: Boolean,
    waveform: List<Float>,
    origin: Dp,
    pxPerMs: Float,
    onClick: () -> Unit,
    onMove: (atMs: Long) -> Unit,
    onTrim: (startMs: Long, endMs: Long) -> Unit,
) {
    val density = LocalDensity.current
    // Held locally while dragging, so that one drag becomes one undo step.
    var move by remember(audio) { mutableFloatStateOf(0f) }
    var front by remember(audio) { mutableFloatStateOf(0f) }
    var back by remember(audio) { mutableFloatStateOf(0f) }
    val currentMove by rememberUpdatedState(onMove)

    fun ms(px: Float) = (px / pxPerMs).roundToLong()
    fun start() = (audio.startMs + ms(front)).coerceIn(0, audio.endMs - MIN_CLIP_MS)
    fun end() = (audio.endMs + ms(back)).coerceIn(audio.startMs + MIN_CLIP_MS, audio.sourceDurationMs)

    val shownStart = start()
    val shownEnd = end()
    val left = (audio.atMs + ms(move) + shownStart - audio.startMs) * pxPerMs
    val x = origin + with(density) { left.toDp() }
    val width = with(density) { ((shownEnd - shownStart) * pxPerMs).coerceAtLeast(1f).toDp() }

    Box(
        Modifier.offset(x = x).width(width).fillMaxHeight()
            .padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(AUDIO_COLOR)
            .border(
                width = if (selected) 2.dp else 0.dp,
                color = if (selected) SELECT_COLOR else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            // Only the selected clip takes drags, so the others still scroll the timeline.
            .then(
                if (!selected) {
                    Modifier
                } else {
                    Modifier.pointerInput(audio, pxPerMs) {
                        detectHorizontalDragGestures(
                            onDragEnd = { currentMove(audio.atMs + ms(move)) },
                            onDragCancel = { move = 0f },
                        ) { change, amount ->
                            change.consume()
                            move += amount
                        }
                    }
                },
            ),
    ) {
        Canvas(Modifier.fillMaxSize().padding(top = 16.dp, bottom = 3.dp)) {
            drawWave(waveform, shownStart, shownEnd, audio.sourceDurationMs)
        }
        Row(
            Modifier.padding(start = if (selected) HANDLE_WIDTH + 4.dp else 8.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Music, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
            Text(
                formatTime(shownEnd - shownStart),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Canvas(Modifier.fillMaxSize()) { drawFades(audio.fadeIn, audio.fadeOut, FADE_MS * pxPerMs) }
        if (selected) {
            TrimHandle(
                Modifier.align(Alignment.CenterStart), audio,
                onDrag = { front += it },
                onRelease = { onTrim(start(), audio.endMs) },
            )
            TrimHandle(
                Modifier.align(Alignment.CenterEnd), audio,
                onDrag = { back += it },
                onRelease = { onTrim(audio.startMs, end()) },
            )
        }
    }
}

@Composable
private fun ClipBlock(
    clip: Clip,
    focused: Boolean,
    marked: Boolean,
    cutRanges: List<LongRange>,
    thumbnails: List<ImageBitmap>,
    pxPerMs: Float,
    onClick: () -> Unit,
    onTrim: (startMs: Long, endMs: Long) -> Unit,
) {
    val density = LocalDensity.current
    // How far each handle has been dragged, in pixels; applied to the clip on release.
    var startDrag by remember(clip) { mutableFloatStateOf(0f) }
    var endDrag by remember(clip) { mutableFloatStateOf(0f) }

    fun ms(px: Float) = (px / pxPerMs * clip.speed).roundToLong()
    fun start() = (clip.startMs + ms(startDrag)).coerceIn(0, clip.endMs - MIN_CLIP_MS)
    fun end() = (clip.endMs + ms(endDrag)).coerceIn(clip.startMs + MIN_CLIP_MS, clip.sourceDurationMs)

    val startMs = start()
    val endMs = end()
    fun toDp(sourceMs: Long) = with(density) { (sourceMs / clip.speed * pxPerMs).toDp() }
    val fullWidth = toDp(clip.endMs - clip.startMs)
    val shownLeft = toDp(startMs - clip.startMs)
    val shownWidth = toDp(endMs - startMs).coerceAtLeast(1.dp)

    Box(Modifier.width(fullWidth).height(PICTURE_HEIGHT)) {
        Box(
            Modifier.offset(x = shownLeft + (shownWidth - fullWidth) / 2)
                .requiredWidth(shownWidth)
                .fillMaxHeight()
                .padding(horizontal = 1.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (focused || marked) 2.dp else 0.dp,
                    color = when {
                        focused -> SELECT_COLOR
                        marked -> MaterialTheme.colorScheme.primary
                        else -> Color.Transparent
                    },
                    shape = RoundedCornerShape(8.dp),
                )
                .clickable(onClick = onClick),
        ) {
            ClipPicture(clip, startMs, endMs, thumbnails, cutRanges)
            Canvas(Modifier.fillMaxSize()) { drawFades(clip.fadeIn, clip.fadeOut, FADE_MS * pxPerMs) }
            Text(
                (if (clip.texts.isEmpty()) "" else "Aa · ") +
                    formatTime(((endMs - startMs) / clip.speed).roundToLong()),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 4.dp),
            )
            if (focused) {
                TrimHandle(
                    Modifier.align(Alignment.CenterStart), clip,
                    onDrag = { startDrag += it },
                    onRelease = { onTrim(start(), clip.endMs) },
                )
                TrimHandle(
                    Modifier.align(Alignment.CenterEnd), clip,
                    onDrag = { endDrag += it },
                    onRelease = { onTrim(clip.startMs, end()) },
                )
            }
        }
    }
}

@Composable
private fun TrimHandle(
    modifier: Modifier,
    target: Any,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
) {
    // The gesture coroutine outlives recompositions, so it reads the newest callbacks.
    val drag by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onRelease)
    Box(
        modifier.width(HANDLE_WIDTH).fillMaxHeight().background(SELECT_COLOR)
            .pointerInput(target) {
                detectHorizontalDragGestures(onDragEnd = { finish() }) { change, amount ->
                    change.consume()
                    drag(amount)
                }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(2.dp).height(16.dp).background(Color.Black)) }
}

/** Thumbnails across the clip and any parts marked to keep. */
@Composable
private fun ClipPicture(
    clip: Clip,
    startMs: Long,
    endMs: Long,
    thumbnails: List<ImageBitmap>,
    cutRanges: List<LongRange>,
) {
    val placeholder = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        drawRect(placeholder)
        val length = (endMs - startMs).toFloat()

        val tile = size.height
        if (thumbnails.isNotEmpty()) {
            clipRect {
                var x = 0f
                while (x < size.width) {
                    val time = startMs + x / size.width * length
                    val index = (time / clip.sourceDurationMs * thumbnails.size).toInt()
                    val image = thumbnails[index.coerceIn(thumbnails.indices)]
                    // Centre square of the frame, so it is not stretched.
                    val side = minOf(image.width, image.height)
                    drawImage(
                        image,
                        srcOffset = IntOffset((image.width - side) / 2, (image.height - side) / 2),
                        srcSize = IntSize(side, side),
                        dstOffset = IntOffset(x.roundToInt(), 0),
                        dstSize = IntSize(tile.roundToInt(), tile.roundToInt()),
                    )
                    x += tile
                }
            }
        }
        cutRanges.forEach { range ->
            val from = (range.first - startMs) / length * size.width
            val to = (range.last - startMs) / length * size.width
            drawRect(
                SELECT_COLOR.copy(alpha = 0.45f),
                topLeft = Offset(from, 0f),
                size = Size(to - from, size.height),
            )
        }
    }
}
