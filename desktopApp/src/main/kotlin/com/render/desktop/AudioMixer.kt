package com.render.desktop

import com.render.shared.audio.VoiceEffect
import com.render.shared.audio.applyFade
import com.render.shared.audio.applyVolume
import com.render.shared.audio.createPcmEffect
import com.render.shared.timeline.AudioClip
import com.render.shared.timeline.Clip

internal const val SAMPLE_RATE = 44_100
internal const val CHANNELS = 2

internal fun framesIn(ms: Long): Long = ms * SAMPLE_RATE / 1_000

/** One piece of sound, placed on the mix's own clock, which starts at zero. */
internal class Sound(
    val path: String,
    val atMs: Long,
    val lengthMs: Long,
    val sourceMs: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val voice: VoiceEffect = VoiceEffect.NONE,
    /** Where this piece starts within its clip and how long that clip is, for fading. */
    val clipOffsetMs: Long = 0,
    val clipLengthMs: Long = lengthMs,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
)

/**
 * What is heard between [fromMs] and [toMs] of the finished video: the sound of the
 * given video clips, each with the time it starts at, and the audio track.
 */
internal fun soundsBetween(
    clips: List<Pair<Clip, Long>>,
    audio: List<AudioClip>,
    fromMs: Long,
    toMs: Long,
): List<Sound> {
    val videoSounds = clips.mapNotNull { (clip, startMs) ->
        val from = maxOf(startMs, fromMs)
        val to = minOf(startMs + clip.durationMs, toMs)
        if (to <= from || clip.volume == 0f) return@mapNotNull null
        Sound(
            path = clip.sourceUri,
            atMs = from - fromMs,
            lengthMs = to - from,
            sourceMs = clip.startMs + ((from - startMs) * clip.speed).toLong(),
            speed = clip.speed,
            volume = clip.volume,
            voice = clip.voice,
            clipOffsetMs = from - startMs,
            clipLengthMs = clip.durationMs,
            fadeIn = clip.fadeIn,
            fadeOut = clip.fadeOut,
        )
    }
    val trackSounds = audio.mapNotNull { clip ->
        val from = maxOf(clip.atMs, fromMs)
        val to = minOf(clip.untilMs, toMs)
        if (to <= from || clip.volume == 0f) return@mapNotNull null
        Sound(
            path = clip.sourceUri,
            atMs = from - fromMs,
            lengthMs = to - from,
            sourceMs = clip.startMs + (from - clip.atMs),
            volume = clip.volume,
            clipOffsetMs = from - clip.atMs,
            clipLengthMs = clip.durationMs,
            fadeIn = clip.fadeIn,
            fadeOut = clip.fadeOut,
        )
    }
    return videoSounds + trackSounds
}

/**
 * Adds sounds together, a block at a time. Each is decoded by its own FFmpeg process,
 * opened only when first needed. Not thread safe: use it from one coroutine.
 */
internal class AudioMixer(private val sounds: List<Sound>) : AutoCloseable {
    private class Playing(val process: Process, val adjust: (ShortArray) -> Unit)

    private val open = mutableMapOf<Sound, Playing>()
    private var position = 0L

    /** Fills [output] with the next block of interleaved samples. */
    fun read(output: ShortArray) {
        val frames = output.size / CHANNELS
        val sum = IntArray(output.size)
        sounds.forEach { sound ->
            val start = framesIn(sound.atMs)
            val end = framesIn(sound.atMs + sound.lengthMs)
            val from = maxOf(start, position)
            val to = minOf(end, position + frames)
            if (to <= from) {
                if (end <= position) open.remove(sound)?.process?.destroy()
                return@forEach
            }
            val playing = open.getOrPut(sound) { start(sound) }
            val bytes = ByteArray(((to - from) * CHANNELS * 2).toInt())
            // A source that ends early gives fewer bytes, and the rest stays silent.
            val count = playing.process.inputStream.readNBytes(bytes, 0, bytes.size)
            val samples = toSamples(bytes, count / 2)
            playing.adjust(samples)
            val offset = ((from - position) * CHANNELS).toInt()
            samples.forEachIndexed { i, sample -> sum[offset + i] += sample }
        }
        for (i in output.indices) {
            output[i] = sum[i].coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        position += frames
    }

    private fun start(sound: Sound): Playing {
        val process = FFmpeg.start(
            listOf(
                "-ss", seconds(sound.sourceMs),
                "-t", seconds((sound.lengthMs * sound.speed).toLong()),
                "-i", sound.path,
                "-vn", "-af", tempoFilters(sound.speed, sound.voice.pitch),
                "-ac", "$CHANNELS", "-ar", "$SAMPLE_RATE", "-f", "s16le", "-",
            ),
        )
        val effect = createPcmEffect(sound.voice, SAMPLE_RATE, CHANNELS)
        var frame = framesIn(sound.clipOffsetMs)
        return Playing(process) { samples ->
            effect?.process(samples)
            applyVolume(samples, sound.volume)
            applyFade(samples, frame, SAMPLE_RATE, CHANNELS, sound.clipLengthMs, sound.fadeIn, sound.fadeOut)
            frame += samples.size / CHANNELS
        }
    }

    override fun close() {
        open.values.forEach { it.process.destroy() }
        open.clear()
    }
}

/** Changes speed and pitch separately, as Android's time stretcher does. */
private fun tempoFilters(speed: Float, pitch: Float): String {
    val filters = mutableListOf("aresample=$SAMPLE_RATE")
    if (pitch != 1f) {
        // Playing faster raises the pitch and the speed; the tempo below takes the speed back out.
        filters += "asetrate=${(SAMPLE_RATE * pitch).toInt()}"
        filters += "aresample=$SAMPLE_RATE"
    }
    var tempo = (speed / pitch).toDouble()
    // atempo cannot go below half speed in one step.
    while (tempo < 0.5) {
        filters += "atempo=0.5"
        tempo /= 0.5
    }
    if (tempo != 1.0) filters += "atempo=${decimal(tempo)}"
    return filters.joinToString(",")
}
