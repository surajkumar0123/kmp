package com.render.android.media

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Moves an exported video into Movies/Render and returns a message saying where it is.
 * Before Android 10 that needs a storage permission, so the file stays in the app's folder.
 */
fun saveToGallery(context: Context, video: File): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Saved to ${video.absolutePath}"

    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, video.name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Render")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not add the video to the gallery")
    try {
        resolver.openOutputStream(uri)?.use { out -> video.inputStream().use { it.copyTo(out) } }
            ?: throw IOException("Could not write to the gallery")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
    } catch (e: IOException) {
        resolver.delete(uri, null, null)
        throw e
    }
    video.delete()
    return "Saved to Movies/Render"
}
