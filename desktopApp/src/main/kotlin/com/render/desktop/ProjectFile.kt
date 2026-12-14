package com.render.desktop

import com.render.shared.timeline.Timeline
import com.render.shared.timeline.timelineFromProjectJson
import com.render.shared.timeline.toProjectJson
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The project on disk, in the user's app data folder. Call these away from the UI thread. */
internal class ProjectFile {
    private val folder = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Render")
    private val file = File(folder, "project.json")

    fun read(): Timeline? = try {
        if (file.isFile) timelineFromProjectJson(file.readText()) else null
    } catch (e: IOException) {
        System.err.println("Could not read the project: $e")
        null
    }

    fun write(timeline: Timeline) {
        try {
            folder.mkdirs()
            // Written beside the real file and then swapped in, so a crash cannot damage it.
            val draft = File(folder, "project.json.tmp")
            draft.writeText(timeline.toProjectJson())
            Files.move(
                draft.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: IOException) {
            // The next edit tries again.
            System.err.println("Could not save the project: $e")
        }
    }
}
