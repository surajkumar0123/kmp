@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.render.android

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.render.android.media.AudioTrackPlayer
import com.render.android.media.ClipAudioProcessor
import com.render.android.media.videoEffects
import com.render.shared.audio.fadeGain
import com.render.shared.editor.PreviewRequest
import kotlinx.coroutines.delay

private fun createPlayer(context: Context, audioProcessor: ClipAudioProcessor): ExoPlayer {
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(audioProcessor))
            .build()
    }
    return ExoPlayer.Builder(context, renderers).build()
}

@Composable
fun VideoPreview(request: PreviewRequest, modifier: Modifier) {
    val context = LocalContext.current
    val clip = request.clip
    val audioProcessor = remember { ClipAudioProcessor() }
    val player = remember { createPlayer(context, audioProcessor) }
    val audioTrack = remember { AudioTrackPlayer(context) }
    val current by rememberUpdatedState(request)
    val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle

    DisposableEffect(player, lifecycle) {
        val pauseInBackground = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = current.onPause()
        }
        val reportEnd = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) current.onEnded()
            }
        }
        lifecycle.addObserver(pauseInBackground)
        player.addListener(reportEnd)
        onDispose {
            lifecycle.removeObserver(pauseInBackground)
            player.release()
            audioTrack.release()
        }
    }

    // Speed, voice and volume apply on the fly, without reloading the video.
    LaunchedEffect(player, clip.speed, clip.voice, clip.volume) {
        audioProcessor.voice = clip.voice
        audioProcessor.volume = clip.volume
        player.playbackParameters = PlaybackParameters(clip.speed, clip.voice.pitch)
    }

    LaunchedEffect(
        player, clip.id, clip.sourceUri, clip.startMs, clip.endMs,
        clip.filter, clip.crop, clip.rotation, clip.flipped,
        clip.brightness, clip.contrast, clip.saturation,
    ) {
        val item = MediaItem.Builder()
            .setUri(clip.sourceUri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.startMs)
                    .setEndPositionMs(clip.endMs)
                    .build(),
            )
            .build()
        player.stop()
        player.setVideoEffects(videoEffects(clip, textShortSide = null))
        // The player counts from the trim start.
        player.setMediaItem(item, current.positionMs - clip.startMs)
        player.playWhenReady = current.playing
        player.prepare()

        while (true) {
            // Only playback moves the playhead; while paused, the user's scrolling does.
            if (player.isPlaying) current.onPositionChange(clip.startMs + player.currentPosition)
            val inClip = (player.currentPosition / current.clip.speed).toLong()
            val shown = current.clip
            audioProcessor.volume = shown.volume * fadeGain(inClip, shown.durationMs, shown.fadeIn, shown.fadeOut)
            audioTrack.sync(current.audioLanes, current.clipStartMs + inClip, player.isPlaying)
            delay(50)
        }
    }

    LaunchedEffect(player, request.seekSerial) {
        player.seekTo(current.positionMs - current.clip.startMs)
    }

    LaunchedEffect(player, request.playing) {
        player.playWhenReady = request.playing
    }

    HideSystemBars(request.fullscreen)
    BackHandler(enabled = request.fullscreen, onBack = request.onExitFullscreen)

    AndroidView(
        factory = {
            PlayerView(it).apply {
                this.player = player
                useController = false
                // The box around this view already has the video's shape.
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun HideSystemBars(hide: Boolean) {
    val window = (LocalActivity.current as ComponentActivity).window
    DisposableEffect(window, hide) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (hide) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
