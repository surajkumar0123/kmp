@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.render.android.media

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.render.shared.audio.VoiceEffect
import com.render.shared.timeline.AudioClip
import com.render.shared.timeline.Clip
import com.render.shared.timeline.Timeline
import com.render.shared.timeline.audioLanes
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Encodes [timeline] to an MP4 at [output].
 *
 * Transformer is driven from the main thread but decodes, processes and encodes on its own
 * threads. Cancelling the calling coroutine stops the export.
 */
suspend fun exportTimeline(
    context: Context,
    timeline: Timeline,
    output: File,
    shortSide: Int,
    onProgress: (percent: Int) -> Unit,
) {
    // Every clip is fitted into the canvas, so mixed orientations are not stretched.
    val (width, height) = outputSize(timeline.canvasRatio, shortSide)

    withContext(Dispatchers.Main) {
        val finished = CompletableDeferred<Unit>()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished.complete(Unit)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    finished.completeExceptionally(exportException)
                }
            })
            .build()

        val items = timeline.clips.map { it.toEditedMediaItem(width, height, shortSide) }
        val sequences = mutableListOf(
            EditedMediaItemSequence.Builder(items)
                // Clips without sound get silence, so they can be joined with clips that have it.
                .experimentalSetForceAudioTrack(true)
                .build(),
        )
        // Each row of the audio track is a further sequence, mixed with the video's sound.
        sequences += timeline.audioLanes().mapNotNull { it.toSequence(timeline.durationMs) }

        try {
            transformer.start(Composition.Builder(sequences).build(), output.absolutePath)
            val progress = ProgressHolder()
            while (!finished.isCompleted) {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progress.progress)
                }
                delay(200)
            }
            finished.await()
        } finally {
            // No effect after completion; stops the work if we were cancelled.
            transformer.cancel()
        }
    }
}

private fun Clip.toEditedMediaItem(width: Int, height: Int, shortSide: Int): EditedMediaItem {
    val mediaItem = MediaItem.Builder()
        .setUri(sourceUri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(endMs)
                .build(),
        )
        .build()

    val audio = buildList<AudioProcessor> {
        if (voice.pitch != 1f) add(SonicAudioProcessor().apply { setPitch(voice.pitch) })
        if (voice != VoiceEffect.NONE || volume != 1f || fadeIn || fadeOut) {
            add(ClipAudioProcessor(voice, volume, durationMs, fadeIn, fadeOut))
        }
    }
    val video: List<Effect> = videoEffects(this, textShortSide = shortSide) +
        Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)

    val builder = EditedMediaItem.Builder(mediaItem).setEffects(Effects(audio, video))
    if (speed != 1f) builder.setSpeed(ConstantSpeed(speed))
    return builder.build()
}

/** Silence fills the gaps between clips, and nothing runs past the end of the video. */
private fun List<AudioClip>.toSequence(videoMs: Long): EditedMediaItemSequence? {
    val heard = filter { it.atMs < videoMs }
    if (heard.isEmpty()) return null

    val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
    var endMs = 0L
    heard.forEach { clip ->
        if (clip.atMs > endMs) sequence.addGap((clip.atMs - endMs) * 1_000)
        val lengthMs = minOf(clip.durationMs, videoMs - clip.atMs)
        sequence.addItem(clip.toEditedMediaItem(lengthMs))
        endMs = clip.atMs + lengthMs
    }
    return sequence.build()
}

private fun AudioClip.toEditedMediaItem(lengthMs: Long): EditedMediaItem {
    val mediaItem = MediaItem.Builder()
        .setUri(sourceUri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(startMs + lengthMs)
                .build(),
        )
        .build()
    val audio = if (volume == 1f && !fadeIn && !fadeOut) {
        emptyList()
    } else {
        listOf(ClipAudioProcessor(volume = volume, lengthMs = lengthMs, fadeIn = fadeIn, fadeOut = fadeOut))
    }
    return EditedMediaItem.Builder(mediaItem)
        .setRemoveVideo(true)
        .setEffects(Effects(audio, emptyList()))
        .build()
}

private class ConstantSpeed(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long) = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
}

private fun outputSize(ratio: Float, shortSide: Int): Pair<Int, Int> {
    // Encoders need even dimensions.
    fun even(side: Float) = (side / 2).roundToInt() * 2
    return if (ratio >= 1) even(shortSide * ratio) to shortSide else shortSide to even(shortSide / ratio)
}
