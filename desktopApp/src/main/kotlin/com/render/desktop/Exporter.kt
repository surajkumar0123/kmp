package com.render.desktop

import com.render.shared.audio.FADE_MS
import com.render.shared.timeline.Clip
import com.render.shared.timeline.TextItem
import com.render.shared.timeline.Timeline
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLongArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle

/**
 * Renders the timeline to an MP4. Clips are encoded side by side, the sound is mixed
 * at the same time, and the results are joined at the end without encoding again.
 */
internal suspend fun exportTimeline(timeline: Timeline, output: File, shortSide: Int, onProgress: (Int) -> Unit) {
    val ratio = timeline.canvasRatio
    fun even(side: Float) = (side / 2).toInt() * 2
    val width = if (ratio >= 1) even(shortSide * ratio) else shortSide
    val height = if (ratio >= 1) shortSide else even(shortSide / ratio)

    val folder = withContext(Dispatchers.IO) { Files.createTempDirectory("render").toFile() }
    try {
        val done = AtomicLongArray(timeline.clips.size)
        fun report() {
            val total = (0 until done.length()).sumOf { done.get(it) }
            // The last few percent are for joining.
            onProgress((total * 95 / timeline.durationMs.coerceAtLeast(1)).toInt().coerceIn(0, 95))
        }

        coroutineScope {
            val encoders = Semaphore(permits = 2)
            val parts = timeline.clips.mapIndexed { index, clip ->
                async {
                    encoders.withPermit {
                        encodeClip(clip, width, height, folder, index) { ms ->
                            done.set(index, ms.coerceAtMost(clip.durationMs))
                            report()
                        }
                    }
                }
            }
            val sound = async(Dispatchers.IO) { mixSound(timeline, File(folder, "sound.pcm")) }
            parts.awaitAll()
            sound.await()
        }

        val list = File(folder, "parts.txt")
        list.writeText(timeline.clips.indices.joinToString("\n") { "file 'part$it.mp4'" })
        FFmpeg.run(
            listOf(
                "-y", "-f", "concat", "-safe", "0", "-i", list.path,
                "-f", "s16le", "-ar", "$SAMPLE_RATE", "-ac", "$CHANNELS", "-i", File(folder, "sound.pcm").path,
                "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-t", seconds(timeline.durationMs),
                output.path,
            ),
        )
        onProgress(100)
    } finally {
        folder.deleteRecursively()
    }
}

private suspend fun encodeClip(
    clip: Clip,
    width: Int,
    height: Int,
    folder: File,
    index: Int,
    onProgress: (ms: Long) -> Unit,
) {
    // The clip keeps its own shape inside the canvas, with black around it.
    val (clipWidth, clipHeight) = fit(clip.frameRatio, width, height)
    val look = videoFilters(clip, clipWidth, clipHeight)
    // Fades come after the text, so that it fades too.
    val fadeSeconds = minOf(FADE_MS, clip.durationMs / 2)
    val fades = buildString {
        if (clip.fadeIn) append("fade=t=in:st=0:d=${seconds(fadeSeconds)},")
        if (clip.fadeOut) {
            append("fade=t=out:st=${seconds(clip.durationMs - fadeSeconds)}:d=${seconds(fadeSeconds)},")
        }
    }
    val frame = "${fades}pad=$width:$height:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p[out]"

    val inputs = mutableListOf(
        "-ss", seconds(clip.startMs), "-t", seconds(clip.endMs - clip.startMs), "-i", clip.sourceUri,
    )
    val graph = if (clip.texts.isEmpty()) {
        "[0:v]$look,$frame"
    } else {
        val overlay = File(folder, "text$index.png")
        withContext(Dispatchers.IO) { overlay.writeBytes(drawTexts(clip.texts, clipWidth, clipHeight)) }
        inputs += listOf("-i", overlay.path)
        "[0:v]$look[video];[video][1:v]overlay=0:0,$frame"
    }

    FFmpeg.run(
        listOf("-y") + inputs + listOf(
            "-filter_complex", graph, "-map", "[out]", "-an",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
            "-t", seconds(clip.durationMs),
            File(folder, "part$index.mp4").path,
        ),
        onProgress,
    )
}

private suspend fun mixSound(timeline: Timeline, file: File) = coroutineScope {
    val clips = timeline.clips.map { it to timeline.startOf(it.id) }
    AudioMixer(soundsBetween(clips, timeline.audio, 0, timeline.durationMs)).use { mixer ->
        file.outputStream().buffered().use { output ->
            val samples = ShortArray(4_096 * CHANNELS)
            val bytes = ByteArray(samples.size * 2)
            var written = 0L
            while (written < framesIn(timeline.durationMs)) {
                ensureActive()
                mixer.read(samples)
                samples.forEachIndexed { i, sample ->
                    bytes[i * 2] = sample.toInt().toByte()
                    bytes[i * 2 + 1] = (sample.toInt() shr 8).toByte()
                }
                output.write(bytes)
                written += samples.size / CHANNELS
            }
        }
    }
}

/**
 * The clip's text and stickers on a clear picture. Drawn with Skia, as the screen is,
 * so colour emoji work and positions match the preview.
 */
private fun drawTexts(texts: List<TextItem>, width: Int, height: Int): ByteArray {
    val surface = Surface.makeRasterN32Premul(width, height)
    val fonts = FontCollection().setDefaultFontManager(FontMgr.default)
    val scale = minOf(width, height) / 720f

    texts.forEach { item ->
        val style = TextStyle().setColor(item.color.argb.toInt()).setFontSize(item.size.px * scale)
        val paragraph = ParagraphBuilder(ParagraphStyle(), fonts)
            .pushStyle(style)
            .addText(item.text)
            .build()
            .layout(100_000f)
        paragraph.paint(
            surface.canvas,
            item.x * width - paragraph.maxIntrinsicWidth / 2,
            item.y * height - paragraph.height / 2,
        )
    }
    return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
}
