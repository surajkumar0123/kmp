package com.render.desktop

import com.render.shared.timeline.Clip
import com.render.shared.timeline.VideoFilter
import kotlin.math.roundToInt

internal const val FPS = 30

/**
 * FFmpeg filters for a clip's speed, shape and colour, ending at the given size.
 * Preview and export both use this, so they look the same. FFmpeg has already
 * turned sideways phone videos upright before these run.
 */
internal fun videoFilters(clip: Clip, width: Int, height: Int): String = buildList {
    add("setpts=(PTS-STARTPTS)/${decimal(clip.speed.toDouble())}")
    when (clip.rotation) {
        90 -> add("transpose=1")
        180 -> add("hflip,vflip")
        270 -> add("transpose=2")
    }
    if (clip.flipped) add("hflip")
    clip.crop.ratio?.let {
        val ratio = decimal(it.toDouble())
        add("crop='min(iw,ih*$ratio)':'min(ih,iw/$ratio)'")
    }
    if (clip.brightness != 0f || clip.contrast != 0f || clip.saturation != 0f) {
        // The same curve Media3 uses for contrast on Android.
        val contrast = ((1 + clip.contrast) / (1.0001f - clip.contrast)).coerceAtMost(10f)
        add(
            "eq=brightness=${decimal(clip.brightness.toDouble())}" +
                ":contrast=${decimal(contrast.toDouble())}" +
                ":saturation=${decimal(1.0 + clip.saturation)}",
        )
    }
    when (clip.filter) {
        VideoFilter.NONE -> Unit
        VideoFilter.GRAYSCALE -> add("hue=s=0")
        VideoFilter.INVERT -> add("negate")
        VideoFilter.SEPIA -> add(
            "colorchannelmixer=.393:.769:.189:0:.349:.686:.168:0:.272:.534:.131",
        )
    }
    add("scale=$width:$height,setsar=1,fps=$FPS")
}.joinToString(",")

/** The largest size of [ratio] that fits the box. Encoders need even numbers. */
internal fun fit(ratio: Float, maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
    fun even(side: Float) = (side / 2).roundToInt() * 2
    return if (ratio >= maxWidth.toFloat() / maxHeight) {
        maxWidth to even(maxWidth / ratio)
    } else {
        even(maxHeight * ratio) to maxHeight
    }
}
