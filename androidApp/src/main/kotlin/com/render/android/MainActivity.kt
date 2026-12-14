package com.render.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.render.shared.App

class MainActivity : ComponentActivity() {
    private val viewModel: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val videoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenMultipleDocuments(),
            ) { uris ->
                uris.forEach(::keepReadAccess)
                viewModel.importVideos(uris)
            }
            val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    keepReadAccess(uri)
                    viewModel.importAudio(uri)
                }
            }
            val waveforms by viewModel.waveforms.collectAsState()
            val exportState by viewModel.exportState.collectAsState()
            val thumbnails by viewModel.thumbnails.collectAsState()
            App(
                store = viewModel.store,
                thumbnails = thumbnails,
                waveforms = waveforms,
                exportState = exportState,
                onImport = { videoPicker.launch(arrayOf("video/*")) },
                onAddAudio = { atMs ->
                    viewModel.audioInsertAtMs = atMs
                    audioPicker.launch(arrayOf("audio/*"))
                },
                onExport = viewModel::export,
                onCancelExport = viewModel::cancelExport,
                preview = { request, modifier -> VideoPreview(request, modifier) },
            )
        }
    }

    /** Keeps read access after the app restarts; saved projects will need it. */
    private fun keepReadAccess(uri: Uri) {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
