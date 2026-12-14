@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.render.shared.ios

import com.render.shared.timeline.Timeline
import kotlin.coroutines.resume
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.*
import platform.Foundation.NSURL
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHPhotoLibrary

/** Renders the timeline to an MP4 and saves it to Photos. Returns what to tell the user. */
internal suspend fun exportTimeline(timeline: Timeline, shortSide: Int, onProgress: (Int) -> Unit): String {
    val ratio = timeline.canvasRatio
    fun even(side: Float) = (side / 2).toInt() * 2
    val width = if (ratio >= 1) even(shortSide * ratio) else shortSide
    val height = if (ratio >= 1) shortSide else even(shortSide / ratio)

    val movie = withContext(Dispatchers.Default) {
        val clips = timeline.clips.map { it to timeline.startOf(it.id) }
        buildMovie(timeline, clips, 0, timeline.durationMs, width, height, forExport = true)
    }
    val path = AppFiles.temporary("mp4")
    val url = NSURL.fileURLWithPath(path)
    try {
        val session = AVAssetExportSession.exportSessionWithAsset(
            movie.composition,
            presetName = AVAssetExportPresetHighestQuality,
        ) ?: error("This video cannot be exported")
        session.outputURL = url
        session.outputFileType = AVFileTypeMPEG4
        session.videoComposition = movie.videoComposition
        session.audioMix = movie.audioMix
        session.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmSpectral

        coroutineScope {
            val progress = launch {
                while (true) {
                    onProgress((session.progress * 100).toInt())
                    delay(200)
                }
            }
            suspendCancellableCoroutine<Unit> { continuation ->
                continuation.invokeOnCancellation { session.cancelExport() }
                session.exportAsynchronouslyWithCompletionHandler { continuation.resume(Unit) }
            }
            progress.cancel()
        }
        check(session.status == AVAssetExportSessionStatusCompleted) {
            session.error?.localizedDescription ?: "Export did not finish"
        }
        return if (saveToPhotos(url)) "Saved to Photos" else "Could not save to Photos. Check the permission in Settings."
    } finally {
        movie.dispose()
        AppFiles.delete(path)
    }
}

private suspend fun saveToPhotos(video: NSURL): Boolean = suspendCancellableCoroutine { continuation ->
    PHPhotoLibrary.sharedPhotoLibrary().performChanges(
        { PHAssetChangeRequest.creationRequestForAssetFromVideoAtFileURL(video) },
        completionHandler = { saved, _ -> continuation.resume(saved) },
    )
}
