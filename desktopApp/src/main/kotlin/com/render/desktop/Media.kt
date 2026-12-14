package com.render.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.render.shared.editor.Source
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Image

private const val WAVE_SAMPLE_RATE = 8_000

internal class MediaInfo(val durationMs: Long, val video: Source?, val hasAudio: Boolean)

/** Null if the file is not media that FFmpeg understands. */
internal suspend fun readMediaInfo(path: String): MediaInfo? = try {
    val root = Json.parseToJsonElement(FFmpeg.probe(path)).jsonObject
    val streams = root["streams"]?.jsonArray?.map { it.jsonObject }.orEmpty()
    val duration = root["format"]?.jsonObject?.text("duration")?.toDoubleOrNull()
    duration?.let { seconds ->
        val durationMs = (seconds * 1000).toLong()
        val picture = streams.firstOrNull { it.text("codec_type") == "video" }
        MediaInfo(
            durationMs = durationMs,
            video = picture?.let { source(path, durationMs, it) },
            hasAudio = streams.any { it.text("codec_type") == "audio" },
        )
    }
} catch (e: IOException) {
    null // FFmpeg is missing.
} catch (e: SerializationException) {
    null
} catch (e: IllegalArgumentException) {
    null
}

private fun source(path: String, durationMs: Long, stream: JsonObject): Source? {
    val width = stream.text("width")?.toIntOrNull() ?: return null
    val height = stream.text("height")?.toIntOrNull() ?: return null
    // Phone videos are often stored sideways, with the turn recorded separately.
    val rotation = stream["side_data_list"]?.jsonArray
        ?.firstNotNullOfOrNull { it.jsonObject.text("rotation")?.toDoubleOrNull() } ?: 0.0
    val turned = abs(rotation.toInt()) % 180 != 0
    return Source(path, durationMs, if (turned) height else width, if (turned) width else height)
}

private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

/** Mono samples of a file's sound, for drawing its waveform. */
internal fun decodeForWaveform(path: String): Flow<ShortArray> = flow {
    val process = FFmpeg.start(
        listOf("-i", path, "-vn", "-ac", "1", "-ar", "$WAVE_SAMPLE_RATE", "-f", "s16le", "-"),
    )
    try {
        val bytes = ByteArray(2048)
        while (true) {
            val count = process.inputStream.readNBytes(bytes, 0, bytes.size)
            if (count < 2) break
            emit(toSamples(bytes, count / 2))
        }
    } finally {
        process.destroy()
    }
}.flowOn(Dispatchers.IO)

/** Little-endian 16-bit bytes as numbers. */
internal fun toSamples(bytes: ByteArray, count: Int) = ShortArray(count) { i ->
    ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
}

/** A small picture of the video at [atMs], or null if there is no frame there. */
internal suspend fun thumbnail(path: String, atMs: Long): ImageBitmap? {
    val png = FFmpeg.read(
        listOf(
            "-ss", seconds(atMs), "-i", path, "-frames:v", "1",
            "-vf", "scale=-2:96", "-f", "image2pipe", "-c:v", "png", "-",
        ),
    )
    return if (png.isEmpty()) null else Image.makeFromEncoded(png).toComposeImageBitmap()
}
