@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.render.shared.ios

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.render.shared.audio.VoiceEffect
import com.render.shared.audio.applyVolume
import com.render.shared.audio.createPcmEffect
import com.render.shared.editor.Source
import kotlin.math.abs
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.jetbrains.skia.Image
import platform.AVFAudio.*
import platform.AVFoundation.*
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGSizeMake
import platform.CoreMedia.*
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation

internal const val SAMPLE_RATE = 44_100
internal const val CHANNELS = 2

internal fun time(ms: Long) = CMTimeMake(ms, 1_000)

internal fun timeRange(startMs: Long, lengthMs: Long) = CMTimeRangeMake(time(startMs), time(lengthMs))

internal fun asset(relative: String) = AVURLAsset.URLAssetWithURL(AppFiles.url(relative), options = null)

internal fun AVAsset.firstTrack(type: AVMediaType) = tracksWithMediaType(type).firstOrNull() as AVAssetTrack?

/** How a phone video has to be turned to be upright, in degrees clockwise. */
internal fun AVAssetTrack.turn(): Int = preferredTransform.useContents {
    when {
        abs(a) < 0.5 && b > 0.5 -> 90
        abs(a) < 0.5 && b < -0.5 -> 270
        a < -0.5 -> 180
        else -> 0
    }
}

internal class MediaInfo(val durationMs: Long, val video: Source?, val hasAudio: Boolean)

internal fun readMediaInfo(relative: String): MediaInfo? {
    val asset = asset(relative)
    val durationMs = (CMTimeGetSeconds(asset.duration) * 1_000).toLong()
    if (durationMs <= 0) return null
    val video = asset.firstTrack(AVMediaTypeVideo!!)?.let { track ->
        val (width, height) = track.naturalSize.useContents { width.toInt() to height.toInt() }
        val sideways = track.turn() % 180 != 0
        Source(relative, durationMs, if (sideways) height else width, if (sideways) width else height)
    }
    return MediaInfo(durationMs, video, asset.firstTrack(AVMediaTypeAudio!!) != null)
}

/** A small picture of the video at [atMs], or null if there is no frame there. */
internal fun thumbnail(relative: String, atMs: Long): ImageBitmap? {
    val generator = AVAssetImageGenerator.assetImageGeneratorWithAsset(asset(relative))
    generator.appliesPreferredTrackTransform = true
    generator.maximumSize = CGSizeMake(192.0, 192.0)
    val frame = generator.copyCGImageAtTime(time(atMs), actualTime = null, error = null) ?: return null
    val png = UIImagePNGRepresentation(UIImage.imageWithCGImage(frame))
    CGImageRelease(frame)
    return png?.let { Image.makeFromEncoded(it.toByteArray()).toComposeImageBitmap() }
}

/** The file's sound as interleaved 16-bit PCM, optionally only part of it. */
internal fun decodePcm(
    relative: String,
    sampleRate: Int,
    channels: Int,
    startMs: Long = 0,
    lengthMs: Long? = null,
): Flow<ShortArray> = flow {
    val asset = asset(relative)
    val track = asset.firstTrack(AVMediaTypeAudio!!) ?: return@flow
    val reader = AVAssetReader.assetReaderWithAsset(asset, error = null) ?: return@flow
    val settings = mapOf<Any?, Any?>(
        AVFormatIDKey to kAudioFormatLinearPCM.toInt(),
        AVSampleRateKey to sampleRate,
        AVNumberOfChannelsKey to channels,
        AVLinearPCMBitDepthKey to 16,
        AVLinearPCMIsFloatKey to false,
        AVLinearPCMIsBigEndianKey to false,
        AVLinearPCMIsNonInterleaved to false,
    )
    val output = AVAssetReaderTrackOutput.assetReaderTrackOutputWithTrack(track, outputSettings = settings)
    reader.addOutput(output)
    if (lengthMs != null) reader.timeRange = timeRange(startMs, lengthMs)
    if (!reader.startReading()) return@flow

    try {
        while (true) {
            val buffer = output.copyNextSampleBuffer() ?: break
            val block = CMSampleBufferGetDataBuffer(buffer)
            val bytes = if (block == null) 0 else CMBlockBufferGetDataLength(block).toInt()
            val samples = ShortArray(bytes / 2)
            if (samples.isNotEmpty()) {
                samples.usePinned {
                    CMBlockBufferCopyDataBytes(block, 0.convert(), bytes.convert(), it.addressOf(0))
                }
            }
            CFRelease(buffer)
            if (samples.isNotEmpty()) emit(samples)
        }
    } finally {
        reader.cancelReading()
    }
}.flowOn(Dispatchers.Default)

/**
 * AVFoundation has no way to run our voice effects during playback, so a clip that needs
 * them has its sound rendered to a temporary WAV file first. Returns the file and its length.
 * Pitch is changed by resampling; the caller stretches the result back to the wanted length.
 */
internal suspend fun renderVoice(
    relative: String,
    startMs: Long,
    lengthMs: Long,
    voice: VoiceEffect,
    volume: Float,
): Pair<String, Long>? {
    val effect = createPcmEffect(voice, SAMPLE_RATE, CHANNELS)
    val blocks = mutableListOf<ShortArray>()
    decodePcm(relative, SAMPLE_RATE, CHANNELS, startMs, lengthMs).collect { block ->
        effect?.process(block)
        applyVolume(block, volume)
        blocks.add(block)
    }
    var samples = ShortArray(blocks.sumOf { it.size })
    var offset = 0
    blocks.forEach {
        it.copyInto(samples, offset)
        offset += it.size
    }
    if (voice.pitch != 1f) samples = resample(samples, voice.pitch)
    if (samples.isEmpty()) return null

    val path = AppFiles.temporary("wav")
    AppFiles.write(path, wav(samples))
    return path to samples.size / CHANNELS * 1_000L / SAMPLE_RATE
}

/** Plays [pitch] times faster, which raises the pitch by the same amount. */
private fun resample(samples: ShortArray, pitch: Float): ShortArray {
    val frames = samples.size / CHANNELS
    val result = ShortArray((frames / pitch).toInt() * CHANNELS)
    for (i in result.indices) {
        val from = (i / CHANNELS * pitch).toInt().coerceAtMost(frames - 1)
        result[i] = samples[from * CHANNELS + i % CHANNELS]
    }
    return result
}

private fun wav(samples: ShortArray): ByteArray {
    val dataSize = samples.size * 2
    val bytes = ByteArray(44 + dataSize)
    fun text(at: Int, value: String) = value.forEachIndexed { i, char -> bytes[at + i] = char.code.toByte() }
    fun number(at: Int, value: Int, size: Int) {
        for (i in 0 until size) bytes[at + i] = (value shr (8 * i)).toByte()
    }
    text(0, "RIFF")
    number(4, 36 + dataSize, 4)
    text(8, "WAVE")
    text(12, "fmt ")
    number(16, 16, 4)
    number(20, 1, 2) // Uncompressed.
    number(22, CHANNELS, 2)
    number(24, SAMPLE_RATE, 4)
    number(28, SAMPLE_RATE * CHANNELS * 2, 4)
    number(32, CHANNELS * 2, 2)
    number(34, 16, 2)
    text(36, "data")
    number(40, dataSize, 4)
    samples.forEachIndexed { i, sample -> number(44 + i * 2, sample.toInt(), 2) }
    return bytes
}
