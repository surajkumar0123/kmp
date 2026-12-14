package com.render.desktop

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.render.shared.App
import com.render.shared.editor.EditorStore
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import org.jetbrains.skia.Image

fun main() = application {
    val appIcon = remember { loadIcon() }
    val scope = rememberCoroutineScope()
    val editor = remember { DesktopEditor(scope) }
    val playToggle = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

    Window(
        onCloseRequest = ::exitApplication,
        title = "Render",
        icon = appIcon,
        state = rememberWindowState(size = DpSize(1280.dp, 860.dp)),
        onKeyEvent = { handleShortcut(it, editor.store) { playToggle.tryEmit(Unit) } },
    ) {
        val waveforms by editor.waveforms.collectAsState()
        val thumbnails by editor.thumbnails.collectAsState()
        val exportState by editor.exportState.collectAsState()

        App(
            store = editor.store,
            thumbnails = thumbnails,
            waveforms = waveforms,
            exportState = exportState,
            onImport = {
                editor.importVideos(pickFiles(window, "Add videos", multiple = true))
            },
            onAddAudio = { atMs ->
                pickFiles(window, "Add music or sound", multiple = false)
                    .firstOrNull()
                    ?.let { editor.importAudio(it, atMs) }
            },
            onExport = editor::export,
            onCancelExport = editor::cancelExport,
            preview = { request, modifier -> DesktopPreview(request, modifier) },
            playToggle = playToggle,
        )
    }
}

private fun loadIcon(): BitmapPainter? =
    object {}.javaClass.getResourceAsStream("/icon.png")?.use {
        BitmapPainter(Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap())
    }

/** The system's own file chooser. Empty if it was closed without picking. */
private fun pickFiles(parent: Frame, title: String, multiple: Boolean): List<File> {
    val dialog = FileDialog(parent, title, FileDialog.LOAD)
    dialog.isMultipleMode = multiple
    dialog.isVisible = true
    return dialog.files.toList()
}

/** Only sees keys that nothing on screen used, so typing is not affected. */
private fun handleShortcut(event: KeyEvent, store: EditorStore, onPlayToggle: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    when {
        event.key == Key.Spacebar -> onPlayToggle()
        event.isCtrlPressed && event.key == Key.Z -> store.undo()
        event.isCtrlPressed && event.key == Key.Y -> store.redo()
        event.key == Key.Delete ->
            if (store.state.value.selectedAudio != null) store.removeAudio() else store.removeSelected()
        else -> return false
    }
    return true
}
