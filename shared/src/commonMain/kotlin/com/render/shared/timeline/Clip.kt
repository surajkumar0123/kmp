package com.render.shared.timeline

import kotlinx.serialization.Serializable
import com.render.shared.audio.VoiceEffect
import kotlin.math.roundToLong

enum class VideoFilter(val label: String) {
    NONE("Original"),
    GRAYSCALE("B&W"),
    SEPIA("Sepia"),
    INVERT("Invert"),
}

/** Centre crop to a shape. [ratio] is width divided by height, or null to keep the source shape. */
enum class CropRatio(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    SQUARE("1:1", 1f),
    PORTRAIT("9:16", 9f / 16f),
    LANDSCAPE("16:9", 16f / 9f),
    SOCIAL("4:5", 4f / 5f),
}

/** Text size in pixels on a frame whose shorter side is 720. */
enum class TextSize(val label: String, val px: Int) {
    SMALL("S", 40),
    MEDIUM("M", 64),
    LARGE("L", 104),
    HUGE("XL", 180),
}

enum class TextColor(val label: String, val argb: Long) {
    WHITE("White", 0xFFFFFFFF),
    BLACK("Black", 0xFF000000),
    YELLOW("Yellow", 0xFFFFEB3B),
    RED("Red", 0xFFF44336),
    BLUE("Blue", 0xFF2196F3),
}

/** Text drawn on a clip. [x] and [y] place its centre, from 0 (left, top) to 1 (right, bottom). */
@Serializable
data class TextItem(
    val id: Int,
    val text: String,
    val x: Float = 0.5f,
    val y: Float = 0.8f,
    val size: TextSize = TextSize.MEDIUM,
    val color: TextColor = TextColor.WHITE,
)

/**
 * A trimmed section of a source video, plus how to play it.
 * [startMs] and [endMs] are positions within the source, which is never modified.
 * [rotation] is clockwise degrees and [volume] is 0 for muted, 1 for unchanged.
 */
@Serializable
data class Clip(
    val id: String,
    val sourceUri: String,
    val sourceDurationMs: Long,
    val startMs: Long = 0,
    val endMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val voice: VoiceEffect = VoiceEffect.NONE,
    val filter: VideoFilter = VideoFilter.NONE,
    val crop: CropRatio = CropRatio.ORIGINAL,
    val rotation: Int = 0,
    val texts: List<TextItem> = emptyList(),
    /** Size of the source picture, the right way up. */
    val width: Int = 1280,
    val height: Int = 720,
    val flipped: Boolean = false,
    /** Picture adjustments, each from -1 to 1, where 0 leaves the video as it is. */
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
) {
    init {
        require(startMs >= 0) { "startMs must not be negative" }
        require(endMs <= sourceDurationMs) { "endMs must not pass the end of the source" }
        require(startMs < endMs) { "startMs must be before endMs" }
        require(speed > 0) { "speed must be positive" }
        require(volume >= 0) { "volume must not be negative" }
    }

    /** Width divided by height of the picture after rotation and crop. */
    val frameRatio: Float
        get() = crop.ratio
            ?: if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width

    /** How long the clip plays for, which depends on its speed. */
    val durationMs: Long get() = ((endMs - startMs) / speed.toDouble()).roundToLong()
}

/**
 * A piece of sound on the audio track, independent of the video clips.
 * It plays the source from [startMs] to [endMs], beginning at [atMs] in the finished video.
 */
@Serializable
data class AudioClip(
    val id: String,
    val sourceUri: String,
    val sourceDurationMs: Long,
    val atMs: Long = 0,
    val startMs: Long = 0,
    val endMs: Long = sourceDurationMs,
    val volume: Float = 1f,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
) {
    val durationMs: Long get() = endMs - startMs
    val untilMs: Long get() = atMs + durationMs

    /** Whether [timeMs], a time in the finished video, is far enough inside to cut here. */
    fun canSplitAt(timeMs: Long): Boolean =
        timeMs - atMs >= MIN_CLIP_MS && untilMs - timeMs >= MIN_CLIP_MS
}
