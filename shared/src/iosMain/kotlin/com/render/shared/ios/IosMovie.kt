@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.render.shared.ios

import com.render.shared.audio.FADE_MS
import com.render.shared.audio.VoiceEffect
import com.render.shared.audio.fadeGain
import com.render.shared.timeline.Clip
import com.render.shared.timeline.Timeline
import com.render.shared.timeline.VideoFilter
import com.render.shared.timeline.audioLanes
import kotlin.math.roundToInt
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFoundation.*
import platform.CoreGraphics.*
import platform.CoreImage.*
import platform.CoreMedia.*
import platform.Foundation.NSString
import platform.Foundation.create
import platform.ImageIO.*
import platform.UIKit.*

/**
 * Everything AVFoundation needs to play or export part of a timeline. Preview and export
 * build it the same way, so they look and sound alike.
 */
internal class Movie(
    val composition: AVMutableComposition,
    val videoComposition: AVMutableVideoComposition,
    val audioMix: AVMutableAudioMix,
    private val temporaryFiles: List<String>,
) {
    fun dispose() = temporaryFiles.forEach(AppFiles::delete)
}

/** The largest size of [ratio] that fits the box, in even numbers for the encoder. */
internal fun fit(ratio: Float, maxWidth: Int, maxHeight: Int): Pair<Int, Int> {
    fun even(side: Float) = (side / 2).roundToInt() * 2
    return if (ratio >= maxWidth.toFloat() / maxHeight) {
        maxWidth to even(maxWidth / ratio)
    } else {
        even(maxHeight * ratio) to maxHeight
    }
}

/**
 * Builds the movie between [fromMs] and [toMs] of the finished video, from [clips] (each with
 * its start time) and the audio track. [forExport] adds text and picture fades, which the
 * preview leaves to the shared screen.
 */
internal suspend fun buildMovie(
    timeline: Timeline,
    clips: List<Pair<Clip, Long>>,
    fromMs: Long,
    toMs: Long,
    width: Int,
    height: Int,
    forExport: Boolean,
): Movie {
    val composition = AVMutableComposition.composition()
    val parameters = mutableListOf<AVMutableAudioMixInputParameters>()
    val temporaryFiles = mutableListOf<String>()
    val pictures = mutableListOf<Picture>()

    val videoTrack = composition.addMutableTrackWithMediaType(AVMediaTypeVideo, preferredTrackID = 0)!!
    val soundTrack = Track(composition)

    clips.forEach { (clip, startMs) ->
        val asset = asset(clip.sourceUri)
        val source = asset.firstTrack(AVMediaTypeVideo!!) ?: return@forEach
        val at = startMs - fromMs
        val sourceLength = clip.endMs - clip.startMs
        videoTrack.insertTimeRange(timeRange(clip.startMs, sourceLength), ofTrack = source, atTime = time(at), error = null)
        if (clip.speed != 1f) videoTrack.scaleTimeRange(timeRange(at, sourceLength), toDuration = time(clip.durationMs))
        pictures.add(Picture(clip, at, source.turn(), width, height, forExport))

        if (clip.volume == 0f) return@forEach
        // Volume above full and voice effects cannot be done by the audio mix.
        val render = clip.voice != VoiceEffect.NONE || clip.volume > 1f
        if (render) {
            val (path, length) = renderVoice(clip.sourceUri, clip.startMs, sourceLength, clip.voice, clip.volume)
                ?: return@forEach
            temporaryFiles.add(path)
            val rendered = platform.AVFoundation.AVURLAsset.URLAssetWithURL(
                platform.Foundation.NSURL.fileURLWithPath(path), options = null,
            )
            soundTrack.add(rendered, sourceStartMs = 0, sourceLengthMs = length, atMs = at, lengthMs = clip.durationMs)
        } else {
            soundTrack.add(asset, clip.startMs, sourceLength, at, clip.durationMs)
        }
        soundTrack.shape(
            level = if (render) 1f else clip.volume,
            startMs = startMs, lengthMs = clip.durationMs,
            fadeIn = clip.fadeIn, fadeOut = clip.fadeOut,
            fromMs = fromMs, toMs = toMs,
        )
    }
    soundTrack.parameters?.let(parameters::add)

    // Each row of the audio track is another track, mixed with the video's sound.
    timeline.audioLanes().forEach { lane ->
        val track = Track(composition)
        lane.forEach { clip ->
            val from = maxOf(clip.atMs, fromMs)
            val to = minOf(clip.untilMs, toMs)
            if (to <= from || clip.volume == 0f) return@forEach
            track.add(asset(clip.sourceUri), clip.startMs + (from - clip.atMs), to - from, from - fromMs, to - from)
            track.shape(
                level = clip.volume,
                startMs = clip.atMs, lengthMs = clip.durationMs,
                fadeIn = clip.fadeIn, fadeOut = clip.fadeOut,
                fromMs = fromMs, toMs = toMs,
            )
        }
        track.parameters?.let(parameters::add)
    }

    val videoComposition = AVMutableVideoComposition.videoCompositionWithAsset(
        composition,
        applyingCIFiltersWithHandler = { request ->
            val frame = request!!
            val atMs = (CMTimeGetSeconds(frame.compositionTime) * 1_000).toLong()
            val picture = pictures.lastOrNull { atMs >= it.startMs } ?: pictures.first()
            frame.finishWithImage(picture.render(frame.sourceImage, atMs), context = null)
        },
    )
    videoComposition.renderSize = CGSizeMake(width.toDouble(), height.toDouble())
    videoComposition.frameDuration = CMTimeMake(1, 30)

    val audioMix = AVMutableAudioMix.audioMix()
    audioMix.setInputParameters(parameters)
    return Movie(composition, videoComposition, audioMix, temporaryFiles)
}

/** One audio track of the composition and its volume settings. Created when first used. */
private class Track(private val composition: AVMutableComposition) {
    private var track: AVMutableCompositionTrack? = null
    private var endMs = 0L
    var parameters: AVMutableAudioMixInputParameters? = null
        private set

    fun add(asset: AVAsset, sourceStartMs: Long, sourceLengthMs: Long, atMs: Long, lengthMs: Long) {
        val source = asset.firstTrack(AVMediaTypeAudio!!) ?: return
        val target = track ?: composition.addMutableTrackWithMediaType(AVMediaTypeAudio, preferredTrackID = 0)!!.also {
            track = it
            parameters = AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(it)
        }
        if (atMs > endMs) target.insertEmptyTimeRange(timeRange(endMs, atMs - endMs))
        target.insertTimeRange(timeRange(sourceStartMs, sourceLengthMs), ofTrack = source, atTime = time(atMs), error = null)
        if (sourceLengthMs != lengthMs) {
            target.scaleTimeRange(timeRange(atMs, sourceLengthMs), toDuration = time(lengthMs))
        }
        endMs = atMs + lengthMs
    }

    /**
     * Sets volume and fades for a piece that starts at [startMs] of the finished video.
     * Only the part inside [fromMs] to [toMs] is in this movie.
     */
    fun shape(
        level: Float,
        startMs: Long,
        lengthMs: Long,
        fadeIn: Boolean,
        fadeOut: Boolean,
        fromMs: Long,
        toMs: Long,
    ) {
        val settings = parameters ?: return
        val first = maxOf(startMs, fromMs)
        val last = minOf(startMs + lengthMs, toMs)
        fun volumeAt(ms: Long) = level * fadeGain(ms - startMs, lengthMs, fadeIn, fadeOut)

        settings.setVolume(volumeAt(first), atTime = time(first - fromMs))
        fun ramp(rampStart: Long, rampEnd: Long) {
            val a = maxOf(rampStart, first)
            val b = minOf(rampEnd, last)
            if (b > a) {
                settings.setVolumeRampFromStartVolume(volumeAt(a), toEndVolume = volumeAt(b), timeRange = timeRange(a - fromMs, b - a))
            }
        }
        val fade = minOf(FADE_MS, lengthMs / 2)
        if (fadeIn) ramp(startMs, startMs + fade)
        if (fadeOut) ramp(startMs + lengthMs - fade, startMs + lengthMs)
    }
}

/** How one clip's frames are turned into frames of the movie, using Core Image. */
private class Picture(
    private val clip: Clip,
    val startMs: Long,
    private val turn: Int,
    private val width: Int,
    private val height: Int,
    private val forExport: Boolean,
) {
    private val size = fit(clip.frameRatio, width, height)

    // Drawn once, ahead of time, and laid over every frame.
    private val overlay: CIImage? = if (forExport && clip.texts.isNotEmpty()) drawTexts(clip, size.first, size.second) else null

    fun render(source: CIImage, atMs: Long): CIImage {
        var image = source.turned(turn).turned(clip.rotation)
        if (clip.flipped) image = image.imageByApplyingTransform(CGAffineTransformMakeScale(-1.0, 1.0)).atOrigin()

        clip.crop.ratio?.let { ratio ->
            val (w, h) = image.extent.useContents { this.size.width to this.size.height }
            val cropWidth = minOf(w, h * ratio)
            val cropHeight = minOf(h, w / ratio)
            image = image.imageByCroppingToRect(
                CGRectMake((w - cropWidth) / 2, (h - cropHeight) / 2, cropWidth, cropHeight),
            ).atOrigin()
        }
        image = colour(image)

        val (frameWidth, frameHeight) = size
        val (w, h) = image.extent.useContents { this.size.width to this.size.height }
        image = image.imageByApplyingTransform(CGAffineTransformMakeScale(frameWidth / w, frameHeight / h))
        overlay?.let { image = it.imageByCompositingOverImage(image) }

        if (forExport) {
            val gain = fadeGain(atMs - startMs, clip.durationMs, clip.fadeIn, clip.fadeOut).toDouble()
            if (gain < 1.0) image = image.matrix(gain, 0.0, 0.0, 0.0, gain, 0.0, 0.0, 0.0, gain)
        }

        // Centred on black, in the shape of the canvas.
        val canvas = CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())
        val black = CIImage.imageWithColor(CIColor.colorWithRed(0.0, green = 0.0, blue = 0.0))
        return image
            .imageByApplyingTransform(
                CGAffineTransformMakeTranslation((width - frameWidth) / 2.0, (height - frameHeight) / 2.0),
            )
            .imageByCompositingOverImage(black)
            .imageByCroppingToRect(canvas)
    }

    private fun colour(source: CIImage): CIImage {
        var image = source
        if (clip.brightness != 0f || clip.contrast != 0f || clip.saturation != 0f) {
            // The same contrast curve Media3 uses on Android.
            val contrast = ((1 + clip.contrast) / (1.0001f - clip.contrast)).coerceAtMost(4f)
            image = image.imageByApplyingFilter(
                "CIColorControls",
                withInputParameters = mapOf<Any?, Any?>(
                    "inputBrightness" to clip.brightness.toDouble(),
                    "inputContrast" to contrast.toDouble(),
                    "inputSaturation" to 1.0 + clip.saturation,
                ),
            )
        }
        return when (clip.filter) {
            VideoFilter.NONE -> image
            VideoFilter.GRAYSCALE -> image.matrix(.299, .587, .114, .299, .587, .114, .299, .587, .114)
            VideoFilter.SEPIA -> image.matrix(.393, .769, .189, .349, .686, .168, .272, .534, .131)
            VideoFilter.INVERT -> image.imageByApplyingFilter("CIColorInvert")
        }
    }
}

/** A 3 by 3 colour matrix: each group of three makes one of red, green and blue. */
private fun CIImage.matrix(
    rr: Double, rg: Double, rb: Double,
    gr: Double, gg: Double, gb: Double,
    br: Double, bg: Double, bb: Double,
): CIImage = imageByApplyingFilter(
    "CIColorMatrix",
    withInputParameters = mapOf<Any?, Any?>(
        "inputRVector" to CIVector.vectorWithX(rr, Y = rg, Z = rb, W = 0.0),
        "inputGVector" to CIVector.vectorWithX(gr, Y = gg, Z = gb, W = 0.0),
        "inputBVector" to CIVector.vectorWithX(br, Y = bg, Z = bb, W = 0.0),
    ),
)

/** Turns clockwise by a multiple of 90 degrees. */
private fun CIImage.turned(degrees: Int): CIImage = when (degrees) {
    90 -> imageByApplyingCGOrientation(kCGImagePropertyOrientationRight).atOrigin()
    180 -> imageByApplyingCGOrientation(kCGImagePropertyOrientationDown).atOrigin()
    270 -> imageByApplyingCGOrientation(kCGImagePropertyOrientationLeft).atOrigin()
    else -> this
}

/** Core Image keeps track of where an image lies; this moves it back to 0, 0. */
private fun CIImage.atOrigin(): CIImage {
    val (x, y) = extent.useContents { origin.x to origin.y }
    return imageByApplyingTransform(CGAffineTransformMakeTranslation(-x, -y))
}

/** The clip's text and stickers on a clear picture, placed as the preview places them. */
private fun drawTexts(clip: Clip, width: Int, height: Int): CIImage? {
    val format = UIGraphicsImageRendererFormat().apply {
        scale = 1.0
        opaque = false
    }
    val renderer = UIGraphicsImageRenderer(size = CGSizeMake(width.toDouble(), height.toDouble()), format = format)
    val textScale = minOf(width, height) / 720.0

    val image = renderer.imageWithActions { _ ->
        clip.texts.forEach { item ->
            val argb = item.color.argb
            val attributes = mapOf<Any?, Any?>(
                NSFontAttributeName to UIFont.systemFontOfSize(item.size.px * textScale),
                NSForegroundColorAttributeName to UIColor.colorWithRed(
                    ((argb shr 16) and 0xFF) / 255.0,
                    green = ((argb shr 8) and 0xFF) / 255.0,
                    blue = (argb and 0xFF) / 255.0,
                    alpha = 1.0,
                ),
            )
            val text = NSString.create(string = item.text)
            val (textWidth, textHeight) = text.sizeWithAttributes(attributes).useContents { this.width to this.height }
            text.drawAtPoint(
                CGPointMake(item.x * width - textWidth / 2, item.y * height - textHeight / 2),
                withAttributes = attributes,
            )
        }
    }
    return image.CGImage?.let { CIImage.imageWithCGImage(it) }
}
