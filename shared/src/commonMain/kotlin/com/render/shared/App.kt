package com.render.shared

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.render.shared.editor.ClipPreview
import com.render.shared.editor.EditorScreen
import com.render.shared.editor.EditorStore
import com.render.shared.editor.ExportState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

// Neutral near-black with one blue accent, so the video is the only colourful thing.
private val Colors = darkColorScheme(
    primary = Color(0xFF53B4FF),
    onPrimary = Color(0xFF04121F),
    secondaryContainer = Color(0xFF172D45),
    onSecondaryContainer = Color(0xFFD6EBFF),
    background = Color(0xFF0A0A0C),
    onBackground = Color(0xFFF4F4F6),
    surface = Color(0xFF0A0A0C),
    onSurface = Color(0xFFF4F4F6),
    surfaceVariant = Color(0xFF151518),
    onSurfaceVariant = Color(0xFF9A9AA6),
    surfaceContainer = Color(0xFF1C1C21),
    outline = Color(0xFF2C2C33),
)

/** Root of the shared UI, used by every platform. */
@Composable
fun App(
    store: EditorStore,
    thumbnails: Map<String, List<ImageBitmap>>,
    waveforms: Map<String, List<Float>>,
    exportState: ExportState,
    onImport: () -> Unit,
    onAddAudio: (atMs: Long) -> Unit,
    onExport: (shortSide: Int) -> Unit,
    onCancelExport: () -> Unit,
    preview: ClipPreview,
    /** Each value starts or stops playback, for keyboard shortcuts. */
    playToggle: Flow<Unit> = emptyFlow(),
) {
    MaterialTheme(colorScheme = Colors) {
        Surface(modifier = Modifier.fillMaxSize()) {
            // Saved, so that it plays once and not again after the screen is recreated.
            var introDone by rememberSaveable { mutableStateOf(false) }
            Crossfade(targetState = introDone, animationSpec = tween(400)) { done ->
                if (done) {
                    EditorScreen(
                        store, thumbnails, waveforms, exportState,
                        onImport, onAddAudio, onExport, onCancelExport, preview, playToggle,
                    )
                } else {
                    Intro(onFinished = { introDone = true })
                }
            }
        }
    }
}
