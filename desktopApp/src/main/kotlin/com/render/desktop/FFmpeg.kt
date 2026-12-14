package com.render.desktop

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * The desktop has no built-in video codecs, so FFmpeg does the decoding and encoding
 * in its own processes, and data is passed through pipes.
 */
internal object FFmpeg {
    private val ffmpeg = locate("ffmpeg")
    private val ffprobe = locate("ffprobe")

    /** Uses the copy shipped with the app, then RENDER_FFMPEG, then the PATH. */
    private fun locate(name: String): String {
        val folders = listOfNotNull(
            System.getProperty("compose.application.resources.dir"),
            System.getenv("RENDER_FFMPEG"),
        )
        return folders.asSequence()
            .flatMap { sequenceOf(File(it, "$name.exe"), File(it, name)) }
            .firstOrNull { it.isFile }
            ?.path ?: name
    }

    fun isInstalled(): Boolean = try {
        listOf(ffmpeg, ffprobe).all { tool ->
            ProcessBuilder(tool, "-version")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
                .waitFor() == 0
        }
    } catch (e: IOException) {
        false
    }

    /** Starts FFmpeg with its output on a pipe. The caller must destroy the process. */
    fun start(arguments: List<String>, errors: File? = null): Process =
        ProcessBuilder(listOf(ffmpeg, "-v", "error", "-nostdin") + arguments)
            .redirectError(
                if (errors == null) ProcessBuilder.Redirect.DISCARD else ProcessBuilder.Redirect.to(errors),
            )
            .start()

    /** Everything FFmpeg writes to its output, for something small such as one picture. */
    suspend fun read(arguments: List<String>): ByteArray = use(start(arguments)) {
        it.inputStream.readBytes()
    }

    suspend fun probe(file: String): String = use(
        ProcessBuilder(
            ffprobe, "-v", "error", "-print_format", "json",
            "-show_entries", "format=duration:stream=codec_type,width,height:stream_side_data=rotation",
            file,
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start(),
    ) { it.inputStream.readBytes().decodeToString() }

    /** Runs FFmpeg to the end, reporting how much of the output is done. */
    suspend fun run(arguments: List<String>, onProgress: (ms: Long) -> Unit = {}) {
        val errors = File.createTempFile("ffmpeg", ".log")
        try {
            val exitCode = use(start(listOf("-progress", "pipe:1") + arguments, errors)) { process ->
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith("out_time_us=")) {
                        line.substringAfter('=').toLongOrNull()?.let { onProgress(it / 1_000) }
                    }
                }
                process.waitFor()
            }
            if (exitCode != 0) {
                throw IOException(errors.readText().trim().takeLast(300).ifEmpty { "FFmpeg failed" })
            }
        } finally {
            errors.delete()
        }
    }

    /**
     * Runs a blocking [block] on the IO dispatcher. If the coroutine is cancelled, the process
     * is destroyed, which closes its pipes and so ends the blocking read.
     */
    private suspend fun <T> use(process: Process, block: (Process) -> T): T = coroutineScope {
        val result = async(Dispatchers.IO) { block(process) }
        try {
            result.await()
        } finally {
            process.destroy()
        }
    }
}

/** A time or number as FFmpeg expects it, whatever the computer's language. */
internal fun seconds(ms: Long): String = decimal(ms / 1000.0)

internal fun decimal(value: Double): String = String.format(Locale.ROOT, "%.4f", value)
