@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.render.android.media

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.render.shared.audio.fadeGain
import com.render.shared.timeline.AudioClip
import kotlin.math.abs

/** How far a sound may drift from the video before it is moved back. */
private const val MAX_DRIFT_MS = 300

/**
 * Plays the audio track alongside the video preview, with one player for each row.
 * The video is the clock: call [sync] often and each row follows it.
 */
class AudioTrackPlayer(private val context: Context) {
    private class Row(val player: ExoPlayer, var loaded: AudioClip? = null)

    private val rows = mutableListOf<Row>()

    fun sync(lanes: List<List<AudioClip>>, timeMs: Long, playing: Boolean) {
        while (rows.size < lanes.size) rows.add(Row(createPlayer()))

        rows.forEachIndexed { index, row ->
            val clip = lanes.getOrNull(index)?.firstOrNull { timeMs >= it.atMs && timeMs < it.untilMs }
            if (clip == null || !playing) {
                row.player.pause()
                return@forEachIndexed
            }
            load(row, clip)
            row.player.volume =
                clip.volume * fadeGain(timeMs - clip.atMs, clip.durationMs, clip.fadeIn, clip.fadeOut)
            val wanted = timeMs - clip.atMs
            if (abs(row.player.currentPosition - wanted) > MAX_DRIFT_MS) row.player.seekTo(wanted)
            row.player.play()
        }
    }

    fun pause() = rows.forEach { it.player.pause() }

    fun release() {
        rows.forEach { it.player.release() }
        rows.clear()
    }

    private fun load(row: Row, clip: AudioClip) {
        val old = row.loaded
        row.loaded = clip
        val samePart = old != null && old.sourceUri == clip.sourceUri &&
            old.startMs == clip.startMs && old.endMs == clip.endMs
        if (samePart) return

        row.player.setMediaItem(
            MediaItem.Builder()
                .setUri(clip.sourceUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs)
                        .setEndPositionMs(clip.endMs)
                        .build(),
                )
                .build(),
        )
        row.player.prepare()
    }

    private fun createPlayer(): ExoPlayer = ExoPlayer.Builder(context).build().apply {
        // Sound separated from a video comes from a video file; its pictures are not needed.
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()
    }
}
