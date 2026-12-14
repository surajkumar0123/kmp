package com.render.desktop

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.render.shared.editor.PreviewRequest
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** The preview is decoded small so that it keeps up; export uses the full size. */
private const val PREVIEW_SIDE = 640
private const val BLOCK_FRAMES = 1_024

/** Shows the current clip with its sound and the audio track, driven by the shared screen. */
@Composable
fun DesktopPreview(request: PreviewRequest, modifier: Modifier) {
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val current by rememberUpdatedState(request)

    // Restarts when playback starts or stops, on a seek, and when the look or sound changes.
    // Text is left out: the shared screen draws it on top.
    LaunchedEffect(
        request.playing,
        request.seekSerial,
        request.clip.copy(texts = emptyList()),
        request.audioLanes,
    ) {
        if (current.playing) {
            play(current, onFrame = { picture = it }, onPosition = { current.onPositionChange(it) })
            current.onEnded()
        } else {
            delay(30) // Scrubbing sends many positions; only decode the one it settles on.
            still(current)?.let { picture = it }
        }
    }

    picture?.let { Image(it, contentDescription = null, modifier = modifier, contentScale = ContentScale.FillBounds) }
}

private suspend fun still(request: PreviewRequest): ImageBitmap? {
    val clip = request.clip
    val (width, height) = fit(clip.frameRatio, PREVIEW_SIDE, PREVIEW_SIDE)
    // A little before the very end, where there is still a frame to show.
    val at = request.positionMs.coerceAtMost(clip.endMs - 100).coerceAtLeast(0)
    val pixels = FFmpeg.read(
        listOf(
            "-ss", seconds(at), "-i", clip.sourceUri, "-an", "-frames:v", "1",
            "-vf", videoFilters(clip, width, height), "-pix_fmt", "bgra", "-f", "rawvideo", "-",
        ),
    )
    return if (pixels.size == width * height * 4) toImage(pixels, width, height) else null
}

/**
 * Plays from the request's position to the end of the clip. One coroutine decodes pictures,
 * one mixes and writes sound, and this one shows each picture when the sound reaches it.
 */
private suspend fun play(
    request: PreviewRequest,
    onFrame: (ImageBitmap) -> Unit,
    onPosition: (sourceMs: Long) -> Unit,
) {
    val clip = request.clip
    val fromSource = request.positionMs
    val playedMs = ((fromSource - clip.startMs) / clip.speed).toLong()
    val remainingMs = clip.durationMs - playedMs
    if (remainingMs <= 0) return

    val (width, height) = fit(clip.frameRatio, PREVIEW_SIDE, PREVIEW_SIDE)
    val fromTimeline = request.clipStartMs + playedMs
    val sounds = soundsBetween(
        clips = listOf(clip to request.clipStartMs),
        audio = request.audioLanes.flatten(),
        fromMs = fromTimeline,
        toMs = request.clipStartMs + clip.durationMs,
    )
    val line = openSpeaker()
    val mixer = AudioMixer(sounds)
    val video = FFmpeg.start(
        listOf(
            "-ss", seconds(fromSource), "-t", seconds(clip.endMs - fromSource), "-i", clip.sourceUri,
            "-an", "-vf", videoFilters(clip, width, height), "-pix_fmt", "bgra", "-f", "rawvideo", "-",
        ),
    )
    try {
        coroutineScope {
            // Bounded, so a fast decoder waits instead of filling memory.
            val pictures = Channel<ByteArray>(capacity = 8)
            val decoder = launch(Dispatchers.IO) {
                while (isActive) {
                    val pixels = video.inputStream.readNBytes(width * height * 4)
                    if (pixels.size < width * height * 4) break
                    pictures.send(pixels)
                }
                pictures.close()
            }

            line?.start()
            val started = TimeSource.Monotonic.markNow()
            val sound = line?.let { speaker ->
                launch(Dispatchers.IO) {
                    val samples = ShortArray(BLOCK_FRAMES * CHANNELS)
                    val bytes = ByteArray(samples.size * 2)
                    var written = 0L
                    while (isActive && written < framesIn(remainingMs)) {
                        mixer.read(samples)
                        samples.forEachIndexed { i, sample ->
                            bytes[i * 2] = sample.toInt().toByte()
                            bytes[i * 2 + 1] = (sample.toInt() shr 8).toByte()
                        }
                        speaker.write(bytes, 0, bytes.size)
                        written += BLOCK_FRAMES
                    }
                }
            }

            // The sound card is the clock; without one, the system's is used.
            fun clockMs() = line?.let { it.microsecondPosition / 1_000 }
                ?: started.elapsedNow().inWholeMilliseconds

            var frame = 0L
            for (pixels in pictures) {
                val dueMs = frame++ * 1_000 / FPS
                while (clockMs() < dueMs) delay(5)
                // A picture that is already late is skipped, to catch up with the sound.
                if (clockMs() - dueMs > 100) continue
                onFrame(toImage(pixels, width, height))
                onPosition(fromSource + (clockMs() * clip.speed).toLong())
            }
            while (clockMs() < remainingMs) delay(5)
            decoder.cancel()
            sound?.cancel()
        }
    } finally {
        video.destroy()
        mixer.close()
        line?.close()
    }
}

/** Null on a computer with no sound output; the video then plays silently. */
private fun openSpeaker(): SourceDataLine? {
    val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, CHANNELS, true, false)
    return try {
        AudioSystem.getSourceDataLine(format).apply {
            open(format, SAMPLE_RATE / 5 * CHANNELS * 2) // A fifth of a second.
        }
    } catch (e: LineUnavailableException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}

private fun toImage(pixels: ByteArray, width: Int, height: Int): ImageBitmap {
    val bitmap = Bitmap()
    bitmap.installPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), pixels, width * 4)
    return bitmap.asComposeImageBitmap()
}
