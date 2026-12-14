package com.render.shared.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.render.shared.timeline.AudioClip
import com.render.shared.timeline.Clip

/**
 * What the platform's video player should show, and what it reports back.
 * The player has no controls of its own; the shared screen drives it.
 */
class PreviewRequest(
    val clip: Clip,
    /** Where [clip] begins in the finished video, to keep the audio track in step. */
    val clipStartMs: Long,
    /** Playhead within the clip's source. Used when loading and when [seekSerial] changes. */
    val positionMs: Long,
    val seekSerial: Int,
    val playing: Boolean,
    /** The audio track, in rows that do not overlap; rows play at the same time. */
    val audioLanes: List<List<AudioClip>>,
    val fullscreen: Boolean,
    val onPositionChange: (Long) -> Unit,
    val onEnded: () -> Unit,
    val onPause: () -> Unit,
    val onExitFullscreen: () -> Unit,
)

/** Video playback differs per platform, so each app passes in its own player. */
typealias ClipPreview = @Composable (request: PreviewRequest, modifier: Modifier) -> Unit
