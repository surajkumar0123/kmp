package com.render.shared.timeline

import com.render.shared.editor.EditorStore
import com.render.shared.editor.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProjectJsonTest {

    @Test
    fun aSavedProjectCanBeReopenedAndEdited() {
        val first = EditorStore()
        first.addClips(listOf(Source("file://a.mp4", 10_000)))
        first.addText("Hello")
        first.addAudio("file://song.mp3", durationMs = 5_000, atMs = 2_000)
        val saved = first.state.value.timeline.toProjectJson()

        val second = EditorStore()
        second.restore(timelineFromProjectJson(saved)!!)
        assertEquals(first.state.value.timeline, second.state.value.timeline)

        // New clips and texts must not reuse the ids of restored ones.
        second.addClips(listOf(Source("file://b.mp4", 3_000)))
        second.addText("Again")
        val timeline = second.state.value.timeline
        val ids = timeline.clips.map { it.id } + timeline.audio.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(listOf(1, 2), timeline.clips.flatMap { it.texts }.map { it.id }.sorted())
    }

    @Test
    fun aDamagedProjectIsIgnored() {
        assertNull(timelineFromProjectJson("not a project"))
    }
}
