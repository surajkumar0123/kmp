package com.render.shared.editor

import com.render.shared.timeline.CropRatio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorStoreTest {
    private val store = EditorStore().apply { addClips(listOf(Source("file://a.mp4", 10_000))) }
    private val state get() = store.state.value
    private val durations get() = state.timeline.clips.map { it.durationMs }

    @Test
    fun splitMakesTwoClipsThatCoverTheOriginal() {
        store.splitSelected(atMs = 4_000)

        assertEquals(listOf(4_000L, 6_000L), durations)
        assertEquals(10_000, state.timeline.durationMs)
    }

    @Test
    fun splitTooCloseToAnEdgeDoesNothing() {
        store.splitSelected(atMs = 50)

        assertEquals(listOf(10_000L), durations)
    }

    @Test
    fun undoAndRedoRestoreTrims() {
        store.trimSelected(startMs = 1_000, endMs = 3_000)
        store.undo()
        assertEquals(listOf(10_000L), durations)

        store.redo()
        assertEquals(listOf(2_000L), durations)
    }

    @Test
    fun rejectedTrimAddsNoUndoStep() {
        store.trimSelected(startMs = 5_000, endMs = 5_000)
        store.undo() // Undoes the import, the only real edit.

        assertTrue(state.timeline.clips.isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun newEditClearsRedo() {
        store.splitSelected(atMs = 4_000)
        store.undo()
        store.trimSelected(startMs = 0, endMs = 5_000)

        assertFalse(state.canRedo)
    }

    @Test
    fun speedChangesDurationAndSurvivesSplit() {
        store.editClips { it.copy(speed = 2f) }
        store.splitSelected(atMs = 4_000)

        assertEquals(listOf(2_000L, 3_000L), durations)
    }

    @Test
    fun severalVideosAreAddedAsOneUndoStep() {
        store.addClips(listOf(Source("file://b.mp4", 2_000), Source("file://c.mp4", 3_000)))
        assertEquals(listOf(10_000L, 2_000L, 3_000L), durations)

        store.undo()
        assertEquals(listOf(10_000L), durations)
    }

    @Test
    fun multiSelectEditsAndDeletesEveryChosenClip() {
        store.splitSelected(atMs = 4_000)
        store.selectAll()
        store.editClips { it.copy(speed = 2f) }
        assertEquals(listOf(2_000L, 3_000L), durations)

        store.removeSelected()
        assertTrue(state.timeline.clips.isEmpty())

        store.undo()
        assertEquals(listOf(2_000L, 3_000L), durations)
    }

    @Test
    fun duplicatePutsACopyAfterTheOriginal() {
        store.duplicateSelected()

        assertEquals(listOf(10_000L, 10_000L), durations)
        assertEquals(2, state.timeline.clips.map { it.id }.toSet().size)
    }

    @Test
    fun audioClipsAreEditedApartFromTheVideo() {
        store.addAudio("file://song.mp3", durationMs = 8_000, atMs = 1_000)
        store.splitAudio(timeMs = 4_000)
        store.trimAudio(startMs = 1_000, endMs = 3_000)

        val (first, second) = state.timeline.audio
        assertEquals(2_000L, first.atMs)
        assertEquals(2_000L, first.durationMs)
        assertEquals(4_000L, second.atMs)
        assertEquals(listOf(10_000L), durations)
    }

    @Test
    fun separatingSoundMutesTheVideoAndCanBeUndone() {
        store.separateAudio()

        assertEquals(0f, state.selectedClip!!.volume)
        assertEquals(10_000L, state.selectedAudio!!.durationMs)

        store.undo()
        assertTrue(state.timeline.audio.isEmpty())
        assertNull(state.selectedAudio)
    }

    @Test
    fun textsCanBeAddedMovedAndRemoved() {
        store.addText("Hello")
        store.addText("World")
        val (first, second) = state.selectedClip!!.texts

        store.editText(first.id) { it.copy(x = 0.1f, y = 0.2f) }
        store.removeText(second.id)

        val text = state.selectedClip!!.texts.single()
        assertEquals("Hello", text.text)
        assertEquals(0.1f, text.x)
        store.undo()
        assertEquals(2, state.selectedClip!!.texts.size)
    }

    @Test
    fun keepingPartsJoinsThemInTimeOrder() {
        store.keepParts(listOf(6_000L..9_000L, 1_000L..3_000L, 4_000L..4_010L))

        assertEquals(listOf(1_000L, 6_000L), state.timeline.clips.map { it.startMs })
        assertEquals(listOf(2_000L, 3_000L), durations)
        store.undo()
        assertEquals(listOf(10_000L), durations)
    }

    @Test
    fun clipAtFollowsTheJoinedTimeline() {
        store.splitSelected(atMs = 4_000)
        val (first, second) = state.timeline.clips

        assertEquals(first, state.timeline.clipAt(3_999))
        assertEquals(second, state.timeline.clipAt(4_000))
        assertEquals(second, state.timeline.clipAt(99_000))
    }

    @Test
    fun frameRatioFollowsRotationThenCrop() {
        store.editClips { it.copy(rotation = 90) }
        assertEquals(720f / 1280f, state.selectedClip!!.frameRatio)

        store.editClips { it.copy(crop = CropRatio.SQUARE) }
        assertEquals(1f, state.selectedClip!!.frameRatio)
    }

    @Test
    fun moveReordersClips() {
        store.splitSelected(atMs = 4_000)
        store.moveSelected(offset = 1)

        assertEquals(listOf(6_000L, 4_000L), durations)
    }

    @Test
    fun removingTheSelectedClipSelectsAnother() {
        store.splitSelected(atMs = 4_000)
        store.removeSelected()

        assertEquals(state.timeline.clips.single().id, state.selectedClipId)
    }
}
