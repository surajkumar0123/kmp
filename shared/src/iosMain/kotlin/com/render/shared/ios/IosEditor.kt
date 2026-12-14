package com.render.shared.ios

import androidx.compose.ui.graphics.ImageBitmap
import com.render.shared.audio.buildWaveform
import com.render.shared.editor.EditorStore
import com.render.shared.editor.ExportState
import com.render.shared.timeline.MIN_CLIP_MS
import com.render.shared.timeline.timelineFromProjectJson
import com.render.shared.timeline.toProjectJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
private const val WAVEFORM_SAMPLE_RATE = 8_000
private const val PROJECT = "project.json"

/** The iOS side of the editor: importing, saving and exporting. */
internal class IosEditor(private val scope: CoroutineScope) {
    val store = EditorStore()

    private val mutableWaveforms = MutableStateFlow<Map<String, List<Float>>>(emptyMap())
    val waveforms: StateFlow<Map<String, List<Float>>> = mutableWaveforms.asStateFlow()

    private val mutableThumbnails = MutableStateFlow<Map<String, List<ImageBitmap>>>(emptyMap())
    val thumbnails: StateFlow<Map<String, List<ImageBitmap>>> = mutableThumbnails.asStateFlow()

    private val mutableExportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = mutableExportState.asStateFlow()

    private var exportJob: Job? = null
    private val decoders = Semaphore(permits = 2)

    init {
        scope.launch {
            restoreProject()
            store.state
                .map { it.timeline }
                .distinctUntilChanged()
                .drop(1) // What was just opened is already on disk.
                .conflate()
                .collect { timeline ->
                    withContext(Dispatchers.Default) { AppFiles.writeText(PROJECT, timeline.toProjectJson()) }
                }
        }
    }

    fun importVideos(paths: List<String>) {
        scope.launch {
            val sources = withContext(Dispatchers.Default) { paths.mapNotNull { readMediaInfo(it)?.video } }
                .filter { it.durationMs >= MIN_CLIP_MS }
            store.addClips(sources)
            sources.forEach {
                loadWaveform(it.uri)
                loadThumbnails(it.uri, it.durationMs)
            }
            if (sources.size < paths.size) showError("Some videos could not be read")
        }
    }

    fun importAudio(path: String, atMs: Long) {
        scope.launch {
            val info = withContext(Dispatchers.Default) { readMediaInfo(path) }
            if (info != null && info.hasAudio && info.durationMs >= MIN_CLIP_MS) {
                store.addAudio(path, info.durationMs, atMs)
                loadWaveform(path)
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
            try {
                val message = exportTimeline(timeline, shortSide) {
                    mutableExportState.value = ExportState.Running(it)
                }
                mutableExportState.value = ExportState.Done(message)
            } catch (e: CancellationException) {
                mutableExportState.value = ExportState.Idle
                throw e
            } catch (e: IllegalStateException) {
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
        val saved = withContext(Dispatchers.Default) {
            AppFiles.readText(PROJECT)?.let(::timelineFromProjectJson)
        } ?: return
        val project = saved.copy(
            clips = saved.clips.filter { AppFiles.exists(it.sourceUri) },
            audio = saved.audio.filter { AppFiles.exists(it.sourceUri) },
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
            val bars = decoders.withPermit {
                buildWaveform(decodePcm(path, WAVEFORM_SAMPLE_RATE, channels = 1), WAVEFORM_BARS)
            }
            mutableWaveforms.update { it + (path to bars) }
        }
    }

    private fun loadThumbnails(path: String, durationMs: Long) {
        if (path in mutableThumbnails.value) return
        mutableThumbnails.update { it + (path to emptyList()) }
        scope.launch {
            val count = (durationMs / 1_000).toInt().coerceIn(1, 12)
            repeat(count) { index ->
                val frame = decoders.withPermit {
                    withContext(Dispatchers.Default) { thumbnail(path, durationMs * index / count) }
                } ?: return@repeat
                mutableThumbnails.update { it + (path to it[path].orEmpty() + frame) }
            }
        }
    }
}
