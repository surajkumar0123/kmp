package com.render.shared.timeline

import kotlinx.serialization.Serializable

/** Shortest clip that trimming or splitting may produce. */
const val MIN_CLIP_MS = 100L

/**
 * The ordered clips of a project. Immutable: every edit returns a new timeline,
 * which makes undo trivial and lets any thread read it safely.
 * An edit that is not possible returns the same instance.
 */
@Serializable
data class Timeline(
    val clips: List<Clip> = emptyList(),
    val audio: List<AudioClip> = emptyList(),
    /** Shape of the finished video. [CropRatio.ORIGINAL] follows the first clip. */
    val canvas: CropRatio = CropRatio.ORIGINAL,
) {

    val canvasRatio: Float get() = canvas.ratio ?: clips.firstOrNull()?.frameRatio ?: (16f / 9f)

    val durationMs: Long get() = clips.sumOf { it.durationMs }

    fun add(clip: Clip): Timeline = copy(clips = clips + clip)

    /** Where a clip begins in the finished video. */
    fun startOf(id: String): Long = clips.takeWhile { it.id != id }.sumOf { it.durationMs }

    /** The clip showing at a time in the finished video; the last one at or past the end. */
    fun clipAt(timeMs: Long): Clip? {
        var end = 0L
        return clips.firstOrNull { clip ->
            end += clip.durationMs
            timeMs < end
        } ?: clips.lastOrNull()
    }

    /**
     * Replaces a clip with only the [ranges] of its source to keep, joined in time order.
     * Ranges are cut to the clip's limits, and ones that end up too short are dropped.
     */
    fun keep(id: String, ranges: List<LongRange>, newId: (Int) -> String): Timeline = replace(id) { clip ->
        ranges
            .map { maxOf(it.first, clip.startMs)..minOf(it.last, clip.endMs) }
            .filter { it.last - it.first >= MIN_CLIP_MS }
            .sortedBy { it.first }
            .mapIndexed { index, range ->
                clip.copy(
                    id = if (index == 0) clip.id else newId(index),
                    startMs = range.first,
                    endMs = range.last,
                )
            }
            .ifEmpty { null }
    }

    /** Puts a copy of a clip straight after it. */
    fun duplicate(id: String, newId: String): Timeline = replace(id) { clip ->
        listOf(clip, clip.copy(id = newId))
    }

    fun remove(id: String): Timeline =
        if (clips.none { it.id == id }) this else copy(clips = clips.filterNot { it.id == id })

    fun trim(id: String, startMs: Long, endMs: Long): Timeline = replace(id) { clip ->
        val valid = startMs >= 0 && endMs <= clip.sourceDurationMs && endMs - startMs >= MIN_CLIP_MS
        val changed = startMs != clip.startMs || endMs != clip.endMs
        if (valid && changed) listOf(clip.copy(startMs = startMs, endMs = endMs)) else null
    }

    /** Cuts a clip in two at [atMs], a position within the source video. */
    fun split(id: String, atMs: Long, newId: String): Timeline = replace(id) { clip ->
        if (clip.canSplitAt(atMs)) {
            // Each half keeps the fade at its own outer end.
            listOf(
                clip.copy(endMs = atMs, fadeOut = false),
                clip.copy(id = newId, startMs = atMs, fadeIn = false),
            )
        } else {
            null
        }
    }

    /** Changes a clip's settings, such as its speed or filter. */
    fun update(id: String, transform: (Clip) -> Clip): Timeline = replace(id) { clip ->
        val updated = transform(clip)
        if (updated == clip) null else listOf(updated)
    }

    fun move(id: String, toIndex: Int): Timeline {
        val from = clips.indexOfFirst { it.id == id }
        if (from == -1 || toIndex !in clips.indices || toIndex == from) return this
        return copy(clips = clips.toMutableList().apply { add(toIndex, removeAt(from)) })
    }

    private fun replace(id: String, transform: (Clip) -> List<Clip>?): Timeline {
        val index = clips.indexOfFirst { it.id == id }
        if (index == -1) return this
        val replacement = transform(clips[index]) ?: return this
        return copy(clips = clips.subList(0, index) + replacement + clips.subList(index + 1, clips.size))
    }
}

fun Clip.canSplitAt(atMs: Long): Boolean =
    atMs - startMs >= MIN_CLIP_MS && endMs - atMs >= MIN_CLIP_MS
