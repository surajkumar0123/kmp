package com.render.android

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.render.shared.timeline.Timeline
import com.render.shared.timeline.timelineFromProjectJson
import com.render.shared.timeline.toProjectJson
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

private const val TAG = "Render"

/** The project on disk, in the app's private storage. Call these away from the main thread. */
class ProjectFile(context: Context) {
    // Writes to a second file first, so being killed mid-save cannot damage the project.
    private val file = AtomicFile(File(context.filesDir, "project.json"))

    fun read(): Timeline? = try {
        timelineFromProjectJson(file.readFully().decodeToString())
    } catch (e: FileNotFoundException) {
        null // Nothing saved yet.
    } catch (e: IOException) {
        Log.w(TAG, "Could not read the project", e)
        null
    }

    fun write(timeline: Timeline) {
        try {
            val output = file.startWrite()
            try {
                output.write(timeline.toProjectJson().encodeToByteArray())
                file.finishWrite(output)
            } catch (e: IOException) {
                file.failWrite(output)
                throw e
            }
        } catch (e: IOException) {
            // The next edit tries again.
            Log.w(TAG, "Could not save the project", e)
        }
    }
}
