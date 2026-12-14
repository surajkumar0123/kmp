package com.render.shared.timeline

/**
 * Sorts the audio clips into rows where none overlap. The screen draws one row each,
 * and playback and export use one stream per row, mixed together.
 */
fun Timeline.audioLanes(): List<List<AudioClip>> {
    val lanes = mutableListOf<MutableList<AudioClip>>()
    audio.sortedBy { it.atMs }.forEach { clip ->
        val free = lanes.firstOrNull { it.last().untilMs <= clip.atMs }
        if (free != null) free.add(clip) else lanes.add(mutableListOf(clip))
    }
    return lanes
}

fun Timeline.addAudio(clip: AudioClip): Timeline = copy(audio = audio + clip)

fun Timeline.removeAudio(id: String): Timeline =
    if (audio.none { it.id == id }) this else copy(audio = audio.filterNot { it.id == id })

fun Timeline.moveAudio(id: String, atMs: Long): Timeline =
    replaceAudio(id) { listOf(it.copy(atMs = atMs.coerceAtLeast(0))) }

fun Timeline.setAudioVolume(id: String, volume: Float): Timeline =
    replaceAudio(id) { listOf(it.copy(volume = volume.coerceIn(0f, 1f))) }

fun Timeline.setAudioFade(id: String, fadeIn: Boolean, fadeOut: Boolean): Timeline =
    replaceAudio(id) { listOf(it.copy(fadeIn = fadeIn, fadeOut = fadeOut)) }

/** Trimming the front moves the clip along, so the sound that is left stays where it was. */
fun Timeline.trimAudio(id: String, startMs: Long, endMs: Long): Timeline = replaceAudio(id) { clip ->
    // The front cannot be pulled out past the start of the video.
    val start = startMs.coerceAtLeast(maxOf(0, clip.startMs - clip.atMs))
    val end = endMs.coerceAtMost(clip.sourceDurationMs)
    if (end - start < MIN_CLIP_MS) {
        listOf(clip)
    } else {
        listOf(clip.copy(startMs = start, endMs = end, atMs = clip.atMs + start - clip.startMs))
    }
}

fun Timeline.splitAudio(id: String, timeMs: Long, newId: String): Timeline = replaceAudio(id) { clip ->
    if (!clip.canSplitAt(timeMs)) return@replaceAudio listOf(clip)
    val cut = clip.startMs + (timeMs - clip.atMs)
    listOf(
        // Each half keeps the fade at its own outer end.
        clip.copy(endMs = cut, fadeOut = false),
        clip.copy(id = newId, startMs = cut, atMs = timeMs, fadeIn = false),
    )
}

/** Puts a copy straight after the original. */
fun Timeline.duplicateAudio(id: String, newId: String): Timeline = replaceAudio(id) { clip ->
    listOf(clip, clip.copy(id = newId, atMs = clip.untilMs))
}

private fun Timeline.replaceAudio(id: String, change: (AudioClip) -> List<AudioClip>): Timeline {
    val index = audio.indexOfFirst { it.id == id }
    if (index == -1) return this
    val changed = audio.subList(0, index) + change(audio[index]) + audio.subList(index + 1, audio.size)
    return if (changed == audio) this else copy(audio = changed)
}
