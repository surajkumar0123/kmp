package com.render.shared.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ClipTest {
    private val clip = Clip(id = "1", sourceUri = "file://video.mp4", sourceDurationMs = 10_000)

    @Test
    fun untrimmedClipCoversWholeSource() {
        assertEquals(10_000, clip.durationMs)
    }

    @Test
    fun trimmingShortensDuration() {
        assertEquals(3_000, clip.copy(startMs = 2_000, endMs = 5_000).durationMs)
    }

    @Test
    fun invalidTrimPointsAreRejected() {
        assertFailsWith<IllegalArgumentException> { clip.copy(startMs = 5_000, endMs = 5_000) }
        assertFailsWith<IllegalArgumentException> { clip.copy(endMs = 10_001) }
        assertFailsWith<IllegalArgumentException> { clip.copy(startMs = -1) }
    }
}
