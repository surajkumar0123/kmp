package com.render.shared.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.render.shared.Logo
import com.render.shared.audio.fadeGain
import com.render.shared.timeline.TextItem
import com.render.shared.timeline.audioLanes
import com.render.shared.timeline.canSplitAt
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.Flow

@Composable
fun EditorScreen(
    store: EditorStore,
    thumbnails: Map<String, List<ImageBitmap>>,
    waveforms: Map<String, List<Float>>,
    exportState: ExportState,
    onImport: () -> Unit,
    /** Picks a sound to place at the given time in the finished video. */
    onAddAudio: (atMs: Long) -> Unit,
    /** Exports at the given size of the shorter side, such as 1080. */
    onExport: (shortSide: Int) -> Unit,
    onCancelExport: () -> Unit,
    preview: ClipPreview,
    playToggle: Flow<Unit>,
) {
    val state by store.state.collectAsState()
    val timeline = state.timeline
    val selected = state.selectedClip
    val selectedAudio = state.selectedAudio

    // The playhead, as a time in the finished video. Everything else is worked out from it.
    var timeMs by remember { mutableLongStateOf(0L) }
    var seekSerial by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var fullscreenWanted by rememberSaveable { mutableStateOf(false) }
    val fullscreen = fullscreenWanted && selected != null

    var quality by rememberSaveable { mutableIntStateOf(720) }
    var qualityMenu by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    // How many dp one second takes on the timeline.
    var zoom by rememberSaveable { mutableFloatStateOf(48f) }
    var cuts by remember(selected?.id) { mutableStateOf(CutMarks()) }
    var activeTextId by remember { mutableStateOf<Int?>(null) }
    // What is being typed, or null when not typing. [editedId] is null for a new text.
    var draft by remember { mutableStateOf<String?>(null) }
    var editedId by remember { mutableStateOf<Int?>(null) }
    val typing = draft != null && selected != null
    // Falls back to the newest text, which is also the one just added.
    val activeText = selected?.texts?.let { texts ->
        texts.firstOrNull { it.id == activeTextId } ?: texts.lastOrNull()
    }

    val clipStartMs = selected?.let { timeline.startOf(it.id) } ?: 0L
    val positionMs = selected?.let {
        (it.startMs + ((timeMs - clipStartMs) * it.speed).roundToLong()).coerceIn(it.startMs, it.endMs)
    } ?: 0L

    fun startTyping(item: TextItem?) {
        playing = false
        tool = Tool.TEXT
        editedId = item?.id
        draft = item?.text.orEmpty()
    }

    /** Applies what was typed. Undo is there if it was not wanted. */
    fun finishTyping() {
        val value = draft?.trim() ?: return
        val id = editedId
        draft = null
        when {
            id == null -> {
                store.addText(value)
                activeTextId = null
            }
            value.isEmpty() -> store.removeText(id)
            else -> store.editText(id) { it.copy(text = value) }
        }
    }

    fun seek(to: Long) {
        timeMs = to.coerceIn(0, (timeline.durationMs - 1).coerceAtLeast(0))
        seekSerial++
    }

    fun togglePlay() {
        if (selected == null) return
        // Playing from the very end starts again.
        if (!playing && timeMs >= timeline.durationMs - 100) {
            timeline.clips.firstOrNull()?.let { store.focus(it.id) }
            seek(0)
        }
        playing = !playing
    }

    fun goTo(time: Long) {
        playing = false
        seek(time)
        timeline.clipAt(timeMs)?.let { store.focus(it.id) }
    }

    /** To the start of this clip, or of the one before if already there. */
    fun previous() {
        val starts = timeline.clips.map { timeline.startOf(it.id) }
        goTo(starts.lastOrNull { it < timeMs - 300 } ?: 0)
    }

    fun next() {
        val starts = timeline.clips.map { timeline.startOf(it.id) }
        goTo(starts.firstOrNull { it > timeMs } ?: timeline.durationMs)
    }

    val currentTogglePlay by rememberUpdatedState<() -> Unit>({ togglePlay() })
    LaunchedEffect(playToggle) { playToggle.collect { currentTogglePlay() } }

    // A newly added text or sticker becomes the one that dragging moves.
    LaunchedEffect(selected?.texts?.size) { activeTextId = null }

    fun toggle(wanted: Tool) {
        tool = if (tool == wanted) null else wanted
    }

    // After the video is edited or another clip chosen, bring the playhead inside that clip.
    LaunchedEffect(timeline.clips, state.selectedClipId) {
        val clip = selected ?: return@LaunchedEffect
        val start = timeline.startOf(clip.id)
        if (timeMs < start || timeMs >= start + clip.durationMs) seek(start)
    }

    Column(
        modifier = if (fullscreen) {
            Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()
        } else {
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp)
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The preview keeps its place in the tree, so entering fullscreen keeps the player.
        if (!fullscreen && !typing) {
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Logo(Modifier.size(32.dp))
                Text(
                    "Render",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                IconAction(Icons.Undo, "Undo", enabled = state.canUndo, onClick = store::undo)
                IconAction(Icons.Redo, "Redo", enabled = state.canRedo, onClick = store::redo)
                Box {
                    Row(
                        Modifier.padding(horizontal = 6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { qualityMenu = true }
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${quality}p", style = MaterialTheme.typography.labelLarge)
                        Icon(Icons.Down, contentDescription = "Export quality", modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                        QUALITIES.forEach { (size, label) ->
                            DropdownMenuItem(
                                text = { Text("${size}p · $label") },
                                onClick = {
                                    quality = size
                                    qualityMenu = false
                                },
                            )
                        }
                    }
                }
                val canExport = timeline.clips.isNotEmpty() && exportState !is ExportState.Running
                val exportPress = remember { MutableInteractionSource() }
                Row(
                    Modifier.pressScale(exportPress)
                        .clip(RoundedCornerShape(50))
                        .background(AccentBrush, alpha = if (canExport) 1f else 0.35f)
                        .clickable(exportPress, LocalIndication.current, enabled = canExport) { onExport(quality) }
                        .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tint = Color.White.copy(alpha = if (canExport) 1f else 0.4f)
                    Icon(Icons.Export, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                    Text(
                        "Export",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tint,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            ExportStatus(exportState, onCancelExport)
        }

        Box(
            // A tap on the video puts away whatever is open.
            Modifier.weight(1f)
                .fillMaxWidth()
                .clickable(interactionSource = null, indication = null) {
                    tool = null
                    store.selectAudio(null)
                },
            contentAlignment = Alignment.Center,
        ) {
            if (selected == null) {
                StartScreen(onImport)
            } else {
                // The canvas is the shape of the finished video; the clip is fitted inside it.
                Box(
                    Modifier.aspectRatio(timeline.canvasRatio).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    // Shaped exactly like the clip, so that text lines up with the picture.
                    Box(Modifier.aspectRatio(selected.frameRatio)) {
                        preview(
                            PreviewRequest(
                                clip = selected,
                                clipStartMs = clipStartMs,
                                positionMs = positionMs,
                                seekSerial = seekSerial,
                                playing = playing,
                                audioLanes = timeline.audioLanes(),
                                fullscreen = fullscreen,
                                onPositionChange = { source ->
                                    val inClip = ((source - selected.startMs) / selected.speed).roundToLong()
                                    timeMs = clipStartMs + inClip.coerceIn(0, selected.durationMs - 1)
                                },
                                onEnded = {
                                    val next = timeline.clips.getOrNull(timeline.clips.indexOf(selected) + 1)
                                    if (playing && next != null) {
                                        timeMs = timeline.startOf(next.id)
                                        store.focus(next.id)
                                    } else {
                                        playing = false
                                    }
                                },
                                onPause = { playing = false },
                                onExitFullscreen = { fullscreenWanted = false },
                            ),
                            Modifier.fillMaxSize(),
                        )
                        // The text being typed is shown on the video straight away.
                        val typed = draft
                        val shownTexts = when {
                            typed == null -> selected.texts
                            editedId == null -> selected.texts + TextItem(id = -1, text = typed)
                            else -> selected.texts.map { if (it.id == editedId) it.copy(text = typed) else it }
                        }
                        TextLayer(
                            texts = shownTexts,
                            activeId = if (typing) editedId ?: -1 else activeText?.id,
                            editable = (tool == Tool.TEXT || tool == Tool.STICKER) && !fullscreen && !typing,
                            onSelect = {
                                activeTextId = it
                                if (tool != Tool.STICKER) tool = Tool.TEXT
                            },
                            onMove = { id, x, y -> store.editText(id) { it.copy(x = x, y = y) } },
                        )
                        val gain = fadeGain(timeMs - clipStartMs, selected.durationMs, selected.fadeIn, selected.fadeOut)
                        if (gain < 1f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - gain)))
                        if (typing) {
                            Box(
                                Modifier.fillMaxSize()
                                    .clickable(interactionSource = null, indication = null) { finishTyping() },
                            )
                        }
                    }
                }
            }
        }

        if (typing) {
            TextInputBar(value = draft.orEmpty(), onChange = { draft = it }, onDone = { finishTyping() })
            return@Column
        }
        if (selected == null) return@Column

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${formatTime(timeMs)} / ${formatTime(timeline.durationMs)}",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            IconAction(Icons.Previous, "Previous clip", enabled = selected != null, onClick = { previous() })
            val playPress = remember { MutableInteractionSource() }
            Box(
                Modifier.padding(horizontal = 6.dp).size(48.dp)
                    .pressScale(playPress)
                    .clip(CircleShape)
                    .background(AccentBrush)
                    .clickable(playPress, LocalIndication.current, enabled = selected != null) { togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                ) { isPlaying ->
                    Icon(
                        if (isPlaying) Icons.Pause else Icons.Play,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            IconAction(Icons.Next, "Next clip", enabled = selected != null, onClick = { next() })
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                if (!fullscreen) {
                    IconAction(Icons.ZoomOut, "Zoom out", enabled = zoom > MIN_ZOOM, size = 32.dp) {
                        zoom = (zoom / 1.5f).coerceAtLeast(MIN_ZOOM)
                    }
                    IconAction(Icons.ZoomIn, "Zoom in", enabled = zoom < MAX_ZOOM, size = 32.dp) {
                        zoom = (zoom * 1.5f).coerceAtMost(MAX_ZOOM)
                    }
                }
                IconAction(
                    if (fullscreen) Icons.Close else Icons.Fullscreen,
                    if (fullscreen) "Close full screen" else "Full screen",
                    enabled = selected != null,
                    size = 32.dp,
                ) { fullscreenWanted = !fullscreen }
            }
        }

        if (fullscreen || selected == null) return@Column

        // Text editing hides the timeline, to give the video more room.
        if (tool != Tool.TEXT) {
            TimelineStrip(
                timeline = timeline,
                timeMs = timeMs,
                secondWidth = zoom.dp,
                focusedId = state.selectedClipId,
                selectedAudioId = state.selectedAudioId,
                markedIds = if (state.multiSelect) state.selectedIds else emptySet(),
                cutRanges = if (tool == Tool.CUT) cuts.ranges else emptyList(),
                thumbnails = thumbnails,
                waveforms = waveforms,
                onScrubStart = { playing = false },
                onScrub = { time ->
                    seek(time)
                    timeline.clipAt(timeMs)?.let { store.focus(it.id) }
                },
                onClipClick = { id ->
                    playing = false
                    store.select(id)
                },
                onSoundClick = { id ->
                    playing = false
                    store.select(id)
                    tool = Tool.VOLUME
                },
                onTrim = store::trimSelected,
                onAudioClick = { id ->
                    playing = false
                    tool = null
                    store.selectAudio(if (id == state.selectedAudioId) null else id)
                },
                onAudioMove = store::moveAudio,
                onAudioTrim = store::trimAudio,
                onAddVideos = onImport,
                onAddAudio = { onAddAudio(timeMs) },
            )
        }

        if (selectedAudio != null) {
            AudioClipBar(selectedAudio, timeMs, store)
            return@Column
        }

        AnimatedContent(
            targetState = tool,
            transitionSpec = { (fadeIn() + slideInVertically { it / 3 }) togetherWith fadeOut() },
        ) { open ->
            if (open != null) {
                ToolPanel(
                    tool = open,
                    clip = selected,
                    positionMs = positionMs,
                    store = store,
                    canvas = timeline.canvas,
                    cuts = cuts,
                    onCutsChange = { cuts = it },
                    activeText = activeText,
                    onSelectText = { activeTextId = it },
                    onNewText = { startTyping(null) },
                    onEditText = { startTyping(it) },
                    onClose = { tool = null },
                )
            }
        }

        fun toolAction(wanted: Tool, icon: ImageVector, label: String, divider: Boolean = false) =
            Action(icon, label, selected = tool == wanted, dividerBefore = divider) {
                toggle(wanted)
                if (tool == Tool.TEXT && selected.texts.isEmpty()) startTyping(null)
            }

        ToolRow(
            listOf(
                // What goes into the video.
                toolAction(Tool.CANVAS, Icons.Canvas, "Canvas"),
                Action(Icons.Music, "Music") { onAddAudio(timeMs) },
                toolAction(Tool.TEXT, Icons.Text, "Text"),
                toolAction(Tool.STICKER, Icons.Sticker, "Sticker"),
                toolAction(Tool.FILTER, Icons.Filter, "Filter"),
                toolAction(Tool.ADJUST, Icons.Adjust, "Adjust"),
                // Working on the selected clip.
                Action(Icons.Split, "Split", enabled = selected.canSplitAt(positionMs), dividerBefore = true) {
                    store.splitSelected(positionMs)
                },
                toolAction(Tool.CUT, Icons.Cut, "Cut parts"),
                Action(Icons.Delete, "Delete") { store.removeSelected() },
                toolAction(Tool.SPEED, Icons.Speed, "Speed"),
                toolAction(Tool.VOLUME, Icons.Volume, "Volume"),
                toolAction(Tool.VOICE, Icons.Voice, "Voice"),
                Action(Icons.Separate, "Separate", enabled = selected.speed == 1f && selected.volume > 0f) {
                    tool = null
                    store.separateAudio()
                },
                toolAction(Tool.CROP, Icons.Crop, "Crop"),
                toolAction(Tool.FADE, Icons.Fade, "Fade"),
                Action(Icons.Rotate, "Rotate") { store.editClips { it.copy(rotation = (it.rotation + 90) % 360) } },
                Action(Icons.Flip, "Flip", selected = selected.flipped) {
                    val flipped = !selected.flipped
                    store.editClips { it.copy(flipped = flipped) }
                },
                Action(Icons.Copy, "Copy") { store.duplicateSelected() },
                // Order and selection.
                Action(Icons.Left, "Earlier", dividerBefore = true) { store.moveSelected(-1) },
                Action(Icons.Right, "Later") { store.moveSelected(1) },
                Action(Icons.Select, "Select", selected = state.multiSelect) { store.toggleMultiSelect() },
                Action(Icons.SelectAll, "All") { store.selectAll() },
                Action(Icons.NewProject, "New project", dividerBefore = true) {
                    playing = false
                    tool = null
                    store.newProject()
                },
            ),
        )
    }
}

/** A button that is only an icon. [description] is for screen readers. */
@Composable
private fun IconAction(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.3f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Progress while exporting, then what happened. Slides open under the top bar. */
@Composable
private fun ExportStatus(state: ExportState, onCancel: () -> Unit) {
    AnimatedVisibility(
        visible = state != ExportState.Idle,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            when (state) {
                ExportState.Idle -> Unit
                is ExportState.Running -> {
                    // Glides between the values reported, which arrive in steps.
                    val shown by animateFloatAsState(state.percent / 100f, tween(250))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Rendering… ${state.percent}%",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onCancel) { Text("Cancel") }
                        }
                        LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth())
                    }
                }
                is ExportState.Done -> Message(Icons.Done, state.message, MaterialTheme.colorScheme.primary)
                is ExportState.Failed -> Message(Icons.Error, state.message, MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun Message(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
    }
}
private const val MIN_ZOOM = 12f
private const val MAX_ZOOM = 160f
private val QUALITIES = listOf(480 to "small file", 720 to "HD", 1080 to "Full HD")

/** Formats milliseconds as m:ss.t, for example 1:05.3. */
internal fun formatTime(ms: Long): String {
    val minutes = ms / 60_000
    val seconds = (ms / 1_000 % 60).toString().padStart(2, '0')
    val tenths = ms % 1_000 / 100
    return "$minutes:$seconds.$tenths"
}
