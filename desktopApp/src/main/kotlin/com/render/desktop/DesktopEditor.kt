package com.render.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.render.shared.audio.buildWaveform
import com.render.shared.editor.EditorStore
import com.render.shared.editor.ExportState
import com.render.shared.timeline.MIN_CLIP_MS
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val WAVEFORM_BARS = 120

/** The desktop side of the editor: importing, saving and exporting. */
class DesktopEditor(private val scope: CoroutineScope) {
    val store = EditorStore()

    private val mutableWaveforms = MutableStateFlow<Map<String, List<Float>>>(emptyMap())
    val waveforms: StateFlow<Map<String, List<Float>>> = mutableWaveforms.asStateFlow()

    private val mutableThumbnails = MutableStateFlow<Map<String, List<ImageBitmap>>>(emptyMap())
    val thumbnails: StateFlow<Map<String, List<ImageBitmap>>> = mutableThumbnails.asStateFlow()

    private val mutableExportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = mutableExportState.asStateFlow()

    private var exportJob: Job? = null
    private val decoders = Semaphore(permits = 4)
    private val projectFile = ProjectFile()

    init {
        scope.launch {
            if (!withContext(Dispatchers.IO) { FFmpeg.isInstalled() }) {
                showError("FFmpeg was not found. Install it, or set RENDER_FFMPEG to its folder.")
                return@launch
            }
            restoreProject()
            store.state
                .map { it.timeline }
                .distinctUntilChanged()
                .drop(1) // What was just opened is already on disk.
                .conflate()
                .collect { timeline -> withContext(Dispatchers.IO) { projectFile.write(timeline) } }
        }
    }

    fun importVideos(files: List<File>) {
        scope.launch {
            // Read the files in parallel; awaitAll keeps them in the order they were picked.
            val sources = files.map { file -> async { readMediaInfo(file.absolutePath)?.video } }
                .awaitAll()
                .filterNotNull()
                .filter { it.durationMs >= MIN_CLIP_MS }

            store.addClips(sources)
            sources.forEach {
                loadWaveform(it.uri)
                loadThumbnails(it.uri, it.durationMs)
            }
            if (sources.size < files.size) showError("Some videos could not be read")
        }
    }

    fun importAudio(file: File, atMs: Long) {
        scope.launch {
            val info = readMediaInfo(file.absolutePath)
            if (info != null && info.hasAudio && info.durationMs >= MIN_CLIP_MS) {
                store.addAudio(file.absolutePath, info.durationMs, atMs)
                loadWaveform(file.absolutePath)
            } else {
                showError("Could not read that sound")
            }
        }
    }

    fun export(shortSide: Int) {
        // The timeline is immutable, so editing can continue while this snapshot is encoded.
        val timeline = store.state.value.timeline
        if (timeline.clips.isEmpty() || exportJob?.isActive == true) return

        exportJob = scope.launch {
            mutableExportState.value = ExportState.Running(0)
            val folder = File(System.getProperty("user.home"), "Videos/Render")
            val output = File(folder, "render-${System.currentTimeMillis()}.mp4")
            try {
                withContext(Dispatchers.IO) { folder.mkdirs() }
                exportTimeline(timeline, output, shortSide) {
                    mutableExportState.value = ExportState.Running(it)
                }
                mutableExportState.value = ExportState.Done("Saved to $output")
            } catch (e: CancellationException) {
                output.delete()
                mutableExportState.value = ExportState.Idle
                throw e
            } catch (e: IOException) {
                output.delete()
                showError("Export failed: ${e.message}")
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    private fun showError(message: String) {
        // The export line under the top bar doubles as the place for messages.
        mutableExportState.value = ExportState.Failed(message)
    }

    private suspend fun restoreProject() {
        val saved = withContext(Dispatchers.IO) { projectFile.read() } ?: return
        // Files can be deleted or moved between sessions.
        val project = saved.copy(
            clips = saved.clips.filter { File(it.sourceUri).isFile },
            audio = saved.audio.filter { File(it.sourceUri).isFile },
        )
        store.restore(project)
        project.clips.distinctBy { it.sourceUri }.forEach {
            loadWaveform(it.sourceUri)
            loadThumbnails(it.sourceUri, it.sourceDurationMs)
        }
        project.audio.forEach { loadWaveform(it.sourceUri) }
        if (project != saved) showError("Some files in your project could not be found")
    }

    private fun loadWaveform(path: String) {
        if (path in mutableWaveforms.value) return
        scope.launch {
            val bars = decoders.withPermit { buildWaveform(decodeForWaveform(path), WAVEFORM_BARS) }
            mutableWaveforms.update { it + (path to bars) }
        }
    }

    private fun loadThumbnails(path: String, durationMs: Long) {
        if (path in mutableThumbnails.value) return
        mutableThumbnails.update { it + (path to emptyList()) }
        scope.launch {
            val count = (durationMs / 1_000).toInt().coerceIn(1, 12)
            val frames = coroutineScope {
                List(count) { index ->
                    async { decoders.withPermit { thumbnail(path, durationMs * index / count) } }
                }.awaitAll()
            }
            mutableThumbnails.update { it + (path to frames.filterNotNull()) }
        }
    }
}
