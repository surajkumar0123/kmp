@file:OptIn(ExperimentalForeignApi::class)

package com.render.shared.ios

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.ComposeUIViewController
import com.render.shared.App
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.MainScope
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setCategory
import platform.UIKit.UIViewController

/** The whole app as one view controller, which the Swift code shows. */
fun MainViewController(): UIViewController {
    // Play sound even when the ringer is switched off.
    AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, error = null)

    val scope = MainScope()
    val editor = IosEditor(scope)
    var controller: UIViewController? = null
    val pickers = IosPickers(scope) { controller }

    val created = ComposeUIViewController {
        val waveforms by editor.waveforms.collectAsState()
        val thumbnails by editor.thumbnails.collectAsState()
        val exportState by editor.exportState.collectAsState()

        App(
            store = editor.store,
            thumbnails = thumbnails,
            waveforms = waveforms,
            exportState = exportState,
            onImport = { pickers.videos(editor::importVideos) },
            onAddAudio = { atMs -> pickers.audio { editor.importAudio(it, atMs) } },
            onExport = editor::export,
            onCancelExport = editor::cancelExport,
            preview = { request, modifier -> IosPreview(request, modifier) },
        )
    }
    controller = created
    return created
}
