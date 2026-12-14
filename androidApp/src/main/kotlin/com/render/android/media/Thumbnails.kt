package com.render.android.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

private const val SIZE = 160

/** Small frames spread evenly through a video, emitted one by one as they are decoded. */
fun thumbnails(context: Context, uri: Uri, durationMs: Long): Flow<Bitmap> = flow {
    val count = (durationMs / 2_000).toInt().coerceIn(6, 30)
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        repeat(count) { index ->
            val timeUs = durationMs * 1_000 * index / count
            val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, option, SIZE, SIZE)
            } else {
                retriever.getFrameAtTime(timeUs, option)?.let {
                    Bitmap.createScaledBitmap(it, SIZE, SIZE * it.height / it.width, true)
                }
            }
            if (frame != null) emit(frame)
        }
    } finally {
        retriever.release()
    }
}.flowOn(Dispatchers.IO)
