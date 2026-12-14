package com.render.android

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.render.android.media.thumbnails
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.render.android.media.decodeAudio
import com.render.android.media.exportTimeline
import com.render.android.media.saveToGallery
import com.render.shared.audio.buildWaveform
import com.render.shared.editor.EditorStore
import com.render.shared.editor.ExportState
import com.render.shared.editor.Source
import com.render.shared.timeline.MIN_CLIP_MS
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "Render"
private const val WAVEFORM_BARS = 120

/** Keeps the editor and its background work alive across rotation. */
class EditorViewModel(application: Application) : AndroidViewModel(application) {
    val store = EditorStore()

    private val mutableWaveforms = MutableStateFlow<Map<String, List<Float>>>(emptyMap())
    val waveforms: StateFlow<Map<String, List<Float>>> = mutableWaveforms.asStateFlow()

    private val mutableThumbnails = MutableStateFlow<Map<String, List<ImageBitmap>>>(emptyMap())
    val thumbnails: StateFlow<Map<String, List<ImageBitmap>>> = mutableThumbnails.asStateFlow()

    private val mutableExportState =MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = mutableExportState.asStateFlow()
    private var exportJob: Job? = null
    private val decoders = Semaphore(permits = 2)
    private val projectFile = ProjectFile(application)

    init {
        viewModelScope.launch {
            restoreProject()
            // Every change is saved. If edits come faster than the disk, only the latest is written.
            store.state
                .map { it.timeline }
                .distinctUntilChanged()
                .drop(1) // What was just opened is already on disk.
                .conflate()
                .collect { timeline -> withContext(Dispatchers.IO) { projectFile.write(timeline) } }
        }
    }

    private suspend fun restoreProject() {
        var missing = false
        val project = withContext(Dispatchers.IO) {
            val saved = projectFile.read() ?: return@withContext null
            // Files can be deleted or moved between sessions.
            val sources = saved.clips.map { it.sourceUri } + saved.audio.map { it.sourceUri }
            val readable = sources.distinct().filter(::canRead).toSet()
            missing = !readable.containsAll(sources)
            saved.copy(
                clips = saved.clips.filter { it.sourceUri in readable },
                audio = saved.audio.filter { it.sourceUri in readable },
            )
        } ?: return

        store.restore(project)
        project.clips.distinctBy { it.sourceUri }.forEach {
            loadWaveform(Uri.parse(it.sourceUri))
            loadThumbnails(Uri.parse(it.sourceUri), it.sourceDurationMs)
        }
        project.audio.forEach { loadWaveform(Uri.parse(it.sourceUri)) }
        if (missing) showMessage("Some files in your project could not be found")
    }

    private fun canRead(uri: String): Boolean = try {
        getApplication<Application>().contentResolver
            .openAssetFileDescriptor(Uri.parse(uri), "r")
            ?.use { true } ?: false
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }

    fun importVideos(uris: List<Uri>) {
        viewModelScope.launch {
            // Read the files in parallel; awaitAll keeps them in the order they were picked.
            val sources = uris.map { uri ->
                async(Dispatchers.IO) { readSource(uri) }
            }.awaitAll()
            val usable = sources.filterNotNull().filter { it.durationMs >= MIN_CLIP_MS }

            store.addClips(usable)
            usable.forEach {
                loadWaveform(Uri.parse(it.uri))
                loadThumbnails(Uri.parse(it.uri), it.durationMs)
            }
            if (usable.size < uris.size) showMessage("Some videos could not be read")
        }
    }

    /** Where the sound being picked should go, kept while the file picker is open. */
    var audioInsertAtMs = 0L

    fun importAudio(uri: Uri) {
        viewModelScope.launch {
            val durationMs = withContext(Dispatchers.IO) { readDurationMs(uri) }
            if (durationMs != null && durationMs >= MIN_CLIP_MS) {
                store.addAudio(uri.toString(), durationMs, audioInsertAtMs)
                loadWaveform(uri)
            } else {
                showMessage("Could not read that sound")
            }
        }
    }

    private fun showMessage(message: String) {
        Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
    }

    fun export(shortSide: Int) {
        // The timeline is immutable, so editing can continue while this snapshot is encoded.
        val timeline = store.state.value.timeline
        if (timeline.clips.isEmpty() || exportJob?.isActive == true) return

        exportJob = viewModelScope.launch {
            mutableExportState.value = ExportState.Running(0)
            val context = getApplication<Application>()
            val output = File(
                context.getExternalFilesDir(null) ?: context.filesDir,
                "render-${System.currentTimeMillis()}.mp4",
            )
            try {
                exportTimeline(context, timeline, output, shortSide) { mutableExportState.value = ExportState.Running(it) }
                val message = withContext(Dispatchers.IO) { saveToGallery(context, output) }
                mutableExportState.value = ExportState.Done(message)
            } catch (e: CancellationException) {
                output.delete()
                mutableExportState.value = ExportState.Idle
                throw e
            } catch (e: Exception) {
                output.delete()
                Log.e(TAG, "Export failed", e)
                mutableExportState.value = ExportState.Failed("Export failed: ${e.message}")
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    private fun loadWaveform(uri: Uri) {
        val key = uri.toString()
        if (key in mutableWaveforms.value) return

        viewModelScope.launch {
            try {
                // Phones have a limited number of codecs, so only decode a few files at once.
                val bars = decoders.withPermit {
                    buildWaveform(decodeAudio(getApplication(), uri), WAVEFORM_BARS)
                }
                mutableWaveforms.update { it + (key to bars) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The clip is still usable without a waveform.
                Log.w(TAG, "No waveform for $uri", e)
            }
        }
    }

    private fun loadThumbnails(uri: Uri, durationMs: Long) {
        val key = uri.toString()
        if (key in mutableThumbnails.value) return
        mutableThumbnails.update { it + (key to emptyList()) }

        viewModelScope.launch {
            try {
                decoders.withPermit {
                    thumbnails(getApplication(), uri, durationMs).collect { frame ->
                        mutableThumbnails.update { it + (key to it[key].orEmpty() + frame.asImageBitmap()) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No thumbnails for $uri", e)
            }
        }
    }

    private fun readDurationMs(uri: Uri): Long? = readMetadata(uri) {
        it.number(MediaMetadataRetriever.METADATA_KEY_DURATION)
    }

    private fun readSource(uri: Uri): Source? = readMetadata(uri) { retriever ->
        val duration = retriever.number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?: return@readMetadata null
        val width = retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 1280
        val height = retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 720
        // Phone videos are often stored sideways, with the turn recorded separately.
        val turned = (retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0) % 180 != 0L
        Source(uri.toString(), duration, if (turned) height else width, if (turned) width else height)
    }

    private fun MediaMetadataRetriever.number(key: Int): Long? = extractMetadata(key)?.toLongOrNull()

    private fun <T> readMetadata(uri: Uri, read: (MediaMetadataRetriever) -> T?): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(getApplication(), uri)
            read(retriever)
        } catch (e: RuntimeException) {
            // Thrown for files that are corrupt, unsupported or no longer readable.
            null
        } finally {
            retriever.release()
        }
    }
}
