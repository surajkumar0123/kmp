@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalComposeUiApi::class)

package com.render.shared.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.render.shared.editor.PreviewRequest
import com.render.shared.timeline.Clip
import com.render.shared.timeline.Timeline
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import platform.AVFoundation.*
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.QuartzCore.CATransaction
import platform.UIKit.UIView

private const val PREVIEW_SIDE = 720

/** Shows the current clip with its sound and the audio track, using AVPlayer. */
@Composable
internal fun IosPreview(request: PreviewRequest, modifier: Modifier) {
    val player = remember { AVPlayer() }
    var movie by remember { mutableStateOf<Movie?>(null) }
    // The clip the player is holding; positions are only reported while it is the current one.
    var loaded by remember { mutableStateOf<Clip?>(null) }
    var ended by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(request)

    fun seekToRequest() {
        val clip = current.clip
        val inClip = ((current.positionMs - clip.startMs) / clip.speed).toLong()
        ended = false
        player.seekToTime(time(inClip), toleranceBefore = CMTimeMake(0, 1), toleranceAfter = CMTimeMake(0, 1))
    }

    // Text is left out: the shared screen draws it on top.
    val look = request.clip.copy(texts = emptyList())
    LaunchedEffect(look, request.audioLanes) {
        val clip = current.clip
        val startMs = current.clipStartMs
        val (width, height) = fit(clip.frameRatio, PREVIEW_SIDE, PREVIEW_SIDE)
        val built = withContext(Dispatchers.Default) {
            buildMovie(
                timeline = Timeline(listOf(clip), current.audioLanes.flatten()),
                clips = listOf(clip to startMs),
                fromMs = startMs,
                toMs = startMs + clip.durationMs,
                width = width,
                height = height,
                forExport = false,
            )
        }
        val item = AVPlayerItem.playerItemWithAsset(built.composition)
        item.videoComposition = built.videoComposition
        item.audioMix = built.audioMix
        item.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmSpectral
        player.replaceCurrentItemWithPlayerItem(item)
        movie?.dispose()
        movie = built
        loaded = look
        seekToRequest()
        if (current.playing) player.play()
    }

    LaunchedEffect(request.seekSerial) { seekToRequest() }

    LaunchedEffect(request.playing) {
        if (request.playing) player.play() else player.pause()
    }

    LaunchedEffect(player) {
        while (true) {
            val clip = current.clip
            if (current.playing && !ended && loaded == clip.copy(texts = emptyList())) {
                val atMs = (CMTimeGetSeconds(player.currentTime()) * 1_000).toLong()
                if (atMs >= clip.durationMs - 40) {
                    ended = true
                    current.onEnded()
                } else {
                    current.onPositionChange(clip.startMs + (atMs * clip.speed).toLong())
                }
            }
            delay(33)
        }
    }

    DisposableEffect(player) {
        onDispose {
            player.pause()
            player.replaceCurrentItemWithPlayerItem(null)
            movie?.dispose()
        }
    }

    UIKitView(
        factory = { PlayerView(player) },
        modifier = modifier,
        // Touches go to the shared screen, which handles dragging text.
        properties = UIKitInteropProperties(interactionMode = null),
    )
}

/** A plain view that shows the player's picture and keeps it the size of the view. */
private class PlayerView(player: AVPlayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val playerLayer = AVPlayerLayer.playerLayerWithPlayer(player)

    init {
        playerLayer.videoGravity = AVLayerVideoGravityResize
        layer.addSublayer(playerLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        // Without this the layer slides into its new size.
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
    }
}
