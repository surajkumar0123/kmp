package com.render.shared.audio

/** How long a fade takes, unless the piece is too short for that. */
const val FADE_MS = 600L

/**
 * How strong the picture or sound is, from 0 to 1, at [atMs] into a piece lasting [lengthMs].
 * Screen, preview and export all use this, so a fade looks and sounds the same in each.
 */
fun fadeGain(atMs: Long, lengthMs: Long, fadeIn: Boolean, fadeOut: Boolean): Float {
    val fade = minOf(FADE_MS, lengthMs / 2).coerceAtLeast(1).toFloat()
    var gain = 1f
    if (fadeIn) gain = minOf(gain, atMs / fade)
    if (fadeOut) gain = minOf(gain, (lengthMs - atMs) / fade)
    return gain.coerceIn(0f, 1f)
}

/** Fades interleaved PCM in place. [firstFrame] is where these samples sit within the piece. */
fun applyFade(
    samples: ShortArray,
    firstFrame: Long,
    sampleRate: Int,
    channelCount: Int,
    lengthMs: Long,
    fadeIn: Boolean,
    fadeOut: Boolean,
) {
    if (!fadeIn && !fadeOut) return
    for (i in samples.indices) {
        val atMs = (firstFrame + i / channelCount) * 1_000 / sampleRate
        samples[i] = (samples[i] * fadeGain(atMs, lengthMs, fadeIn, fadeOut)).toInt().toShort()
    }
}
