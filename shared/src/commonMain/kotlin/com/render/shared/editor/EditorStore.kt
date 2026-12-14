package com.render.shared.editor

import com.render.shared.timeline.AudioClip
import com.render.shared.timeline.Clip
import com.render.shared.timeline.CropRatio
import com.render.shared.timeline.TextItem
import com.render.shared.timeline.TextSize
import com.render.shared.timeline.Timeline
import com.render.shared.timeline.addAudio
import com.render.shared.timeline.duplicateAudio
import com.render.shared.timeline.moveAudio
import com.render.shared.timeline.removeAudio
import com.render.shared.timeline.setAudioFade
import com.render.shared.timeline.setAudioVolume
import com.render.shared.timeline.splitAudio
import com.render.shared.timeline.trimAudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val MAX_HISTORY = 100

/** A video to add to the timeline. */
data class Source(val uri: String, val durationMs: Long, val width: Int = 1280, val height: Int = 720)

/**
 * [selectedClipId] is the clip being previewed. While [multiSelect] is on,
 * [selectedIds] holds every clip that edits apply to.
 */
data class EditorState(
    val timeline: Timeline = Timeline(),
    val selectedClipId: String? = null,
    val multiSelect: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    /** The clip chosen on the audio track, if any. */
    val selectedAudioId: String? = null,
    val undoStack: List<Timeline> = emptyList(),
    val redoStack: List<Timeline> = emptyList(),
    val nextClipNumber: Int = 1,
    val nextTextId: Int = 1,
) {
    val selectedClip: Clip? get() = timeline.clips.firstOrNull { it.id == selectedClipId }
    val selectedAudio: AudioClip? get() = timeline.audio.firstOrNull { it.id == selectedAudioId }
    val targetIds: Set<String> get() = if (multiSelect) selectedIds else setOfNotNull(selectedClipId)
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

/**
 * Holds the editor state and applies edits to it.
 *
 * All changes go through [MutableStateFlow.update], which retries on contention,
 * so edits are safe to call from any thread without a lock.
 */
class EditorStore {
    private val mutableState = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = mutableState.asStateFlow()

    /** Opens a saved project, unless something has been added in the meantime. */
    fun restore(timeline: Timeline) = mutableState.update { current ->
        if (current.timeline != Timeline()) return@update current
        val first = timeline.clips.firstOrNull()?.id
        // Ids end in a number; carry on after the highest one in use.
        val ids = timeline.clips.map { it.id } + timeline.audio.map { it.id }
        val lastClipNumber = ids.maxOfOrNull { it.substringAfterLast('-').toIntOrNull() ?: 0 } ?: 0
        val lastTextId = timeline.clips.flatMap { it.texts }.maxOfOrNull { it.id } ?: 0
        EditorState(
            timeline = timeline,
            selectedClipId = first,
            selectedIds = setOfNotNull(first),
            nextClipNumber = lastClipNumber + 1,
            nextTextId = lastTextId + 1,
        )
    }

    /** Clears everything. It can be undone, so there is nothing to confirm. */
    fun newProject() = edit { Timeline() }

    /** Adds several videos in order, as a single undo step. */
    fun addClips(sources: List<Source>) = mutableState.update { current ->
        if (sources.isEmpty()) return@update current
        val clips = sources.mapIndexed { index, source ->
            Clip(
                id = "clip-${current.nextClipNumber + index}",
                sourceUri = source.uri,
                sourceDurationMs = source.durationMs,
                width = source.width,
                height = source.height,
            )
        }
        current.commit(clips.fold(current.timeline, Timeline::add)).copy(
            selectedClipId = clips.first().id,
            selectedIds = setOf(clips.first().id),
            nextClipNumber = current.nextClipNumber + clips.size,
        )
    }

    fun select(id: String) = mutableState.update { state ->
        val current = state.copy(selectedAudioId = null)
        when {
            !current.multiSelect -> current.copy(selectedClipId = id, selectedIds = setOf(id))
            id in current.selectedIds -> current.copy(selectedIds = current.selectedIds - id)
            else -> current.copy(selectedClipId = id, selectedIds = current.selectedIds + id)
        }
    }

    /** Follows the playhead. Unlike [select], it never removes a clip from a multi-selection. */
    fun focus(id: String) = mutableState.update { current ->
        when {
            current.selectedClipId == id -> current
            current.multiSelect -> current.copy(selectedClipId = id)
            else -> current.copy(selectedClipId = id, selectedIds = setOf(id))
        }
    }

    /** Cuts the selected clip down to the given parts of its source, joined together. */
    fun keepParts(ranges: List<LongRange>) = mutableState.update { current ->
        val id = current.selectedClipId ?: return@update current
        val number = current.nextClipNumber
        val next = current.timeline.keep(id, ranges) { "clip-${number + it}" }
        if (next == current.timeline) {
            current
        } else {
            current.commit(next).copy(nextClipNumber = number + ranges.size)
        }
    }

    fun toggleMultiSelect() =mutableState.update {
        it.copy(multiSelect = !it.multiSelect, selectedIds = setOfNotNull(it.selectedClipId))
    }

    fun selectAll() = mutableState.update { current ->
        current.copy(multiSelect = true, selectedIds = current.timeline.clips.map { it.id }.toSet())
    }

    /** Changes a setting, such as speed or filter, on every selected clip. */
    fun editClips(change: (Clip) -> Clip) = edit { current ->
        current.targetIds.fold(current.timeline) { timeline, id -> timeline.update(id, change) }
    }

    fun setCanvas(canvas: CropRatio) = edit { it.timeline.copy(canvas = canvas) }

    /** Adds the same text or sticker to every selected clip. */
    fun addText(text: String, size: TextSize = TextSize.MEDIUM, y: Float = 0.8f) = mutableState.update { current ->
        if (text.isBlank()) return@update current
        val item = TextItem(id = current.nextTextId, text = text.trim(), size = size, y = y)
        val next = current.targetIds.fold(current.timeline) { timeline, id ->
            timeline.update(id) { it.copy(texts = it.texts + item) }
        }
        if (next == current.timeline) current else current.commit(next).copy(nextTextId = item.id + 1)
    }

    fun editText(textId: Int, change: (TextItem) -> TextItem) = editClips { clip ->
        clip.copy(texts = clip.texts.map { if (it.id == textId) change(it) else it })
    }

    fun removeText(textId: Int) = editClips { clip ->
        clip.copy(texts = clip.texts.filterNot { it.id == textId })
    }

    fun trimSelected(startMs: Long, endMs: Long) = edit { current ->
        val id = current.selectedClipId ?: return@edit current.timeline
        current.timeline.trim(id, startMs, endMs)
    }

    fun splitSelected(atMs: Long) = mutableState.update { current ->
        val id = current.selectedClipId ?: return@update current
        val next = current.timeline.split(id, atMs, newId = "clip-${current.nextClipNumber}")
        if (next === current.timeline) {
            current
        } else {
            current.commit(next).copy(nextClipNumber = current.nextClipNumber + 1)
        }
    }

    fun duplicateSelected() = mutableState.update { current ->
        var number = current.nextClipNumber
        val next = current.targetIds.fold(current.timeline) { timeline, id ->
            timeline.duplicate(id, newId = "clip-${number++}")
        }
        if (next == current.timeline) current else current.commit(next).copy(nextClipNumber = number)
    }

    fun removeSelected() = edit { current ->
        current.targetIds.fold(current.timeline) { timeline, id -> timeline.remove(id) }
    }

    fun moveSelected(offset: Int) = edit { current ->
        val id = current.selectedClipId ?: return@edit current.timeline
        val index = current.timeline.clips.indexOfFirst { it.id == id }
        current.timeline.move(id, index + offset)
    }

    /** Chooses a clip on the audio track, or none. */
    fun selectAudio(id: String?) = mutableState.update { it.copy(selectedAudioId = id) }

    fun addAudio(sourceUri: String, durationMs: Long, atMs: Long) = mutableState.update { current ->
        val clip = AudioClip(
            id = "audio-${current.nextClipNumber}",
            sourceUri = sourceUri,
            sourceDurationMs = durationMs,
            atMs = atMs.coerceAtLeast(0),
        )
        current.commit(current.timeline.addAudio(clip))
            .copy(selectedAudioId = clip.id, nextClipNumber = current.nextClipNumber + 1)
    }

    /**
     * Moves the selected video's sound onto the audio track, where it can be edited on its own,
     * and mutes the video. Only for clips at normal speed, as audio clips have no speed.
     */
    fun separateAudio() = mutableState.update { current ->
        val video = current.selectedClip ?: return@update current
        if (video.speed != 1f || video.volume == 0f) return@update current
        val sound = AudioClip(
            id = "audio-${current.nextClipNumber}",
            sourceUri = video.sourceUri,
            sourceDurationMs = video.sourceDurationMs,
            atMs = current.timeline.startOf(video.id),
            startMs = video.startMs,
            endMs = video.endMs,
            volume = video.volume.coerceAtMost(1f),
            fadeIn = video.fadeIn,
            fadeOut = video.fadeOut,
        )
        val next = current.timeline.update(video.id) { it.copy(volume = 0f) }.addAudio(sound)
        current.commit(next).copy(selectedAudioId = sound.id, nextClipNumber = current.nextClipNumber + 1)
    }

    fun moveAudio(atMs: Long) = editAudio { timeline, id -> timeline.moveAudio(id, atMs) }

    fun trimAudio(startMs: Long, endMs: Long) = editAudio { timeline, id ->
        timeline.trimAudio(id, startMs, endMs)
    }

    fun setAudioVolume(volume: Float) = editAudio { timeline, id -> timeline.setAudioVolume(id, volume) }

    fun setAudioFade(fadeIn: Boolean, fadeOut: Boolean) = editAudio { timeline, id ->
        timeline.setAudioFade(id, fadeIn, fadeOut)
    }

    fun removeAudio() = editAudio { timeline, id -> timeline.removeAudio(id) }

    fun splitAudio(timeMs: Long) = editAudioWithNewId { timeline, id, newId ->
        timeline.splitAudio(id, timeMs, newId)
    }

    fun duplicateAudio() = editAudioWithNewId { timeline, id, newId -> timeline.duplicateAudio(id, newId) }

    private fun editAudio(change: (Timeline, String) -> Timeline) = edit { current ->
        val id = current.selectedAudioId ?: return@edit current.timeline
        change(current.timeline, id)
    }

    private fun editAudioWithNewId(change: (Timeline, String, String) -> Timeline) =
        mutableState.update { current ->
            val id = current.selectedAudioId ?: return@update current
            val next = change(current.timeline, id, "audio-${current.nextClipNumber}")
            if (next == current.timeline) {
                current
            } else {
                current.commit(next).copy(nextClipNumber = current.nextClipNumber + 1)
            }
        }

    fun undo() = mutableState.update { current ->
        val previous = current.undoStack.lastOrNull() ?: return@update current
        current.copy(
            timeline = previous,
            undoStack = current.undoStack.dropLast(1),
            redoStack = current.redoStack + current.timeline,
        ).withValidSelection()
    }

    fun redo() = mutableState.update { current ->
        val next = current.redoStack.lastOrNull() ?: return@update current
        current.copy(
            timeline = next,
            undoStack = current.undoStack + current.timeline,
            redoStack = current.redoStack.dropLast(1),
        ).withValidSelection()
    }

    private fun edit(change: (EditorState) -> Timeline) = mutableState.update { current ->
        val next = change(current)
        if (next == current.timeline) current else current.commit(next).withValidSelection()
    }

    private fun EditorState.commit(next: Timeline) = copy(
        timeline = next,
        undoStack = (undoStack + timeline).takeLast(MAX_HISTORY),
        redoStack = emptyList(),
    )

    private fun EditorState.withValidSelection(): EditorState {
        val existing = timeline.clips.map { it.id }.toSet()
        val primary = if (selectedClipId in existing) selectedClipId else timeline.clips.lastOrNull()?.id
        return copy(
            selectedClipId = primary,
            selectedIds = selectedIds intersect existing,
            selectedAudioId = selectedAudio?.id,
        )
    }
}
