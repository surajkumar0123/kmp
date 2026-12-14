package com.render.shared.timeline

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Raise this when a change means older apps could not read a saved project. */
private const val PROJECT_VERSION = 1

@Serializable
private data class SavedProject(val version: Int, val timeline: Timeline)

// Defaults are written too, so changing one later does not alter projects already saved.
private val json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

/** The text a project is saved as. Videos and sounds are referred to, not copied. */
fun Timeline.toProjectJson(): String = json.encodeToString(SavedProject(PROJECT_VERSION, this))

/** Null if the text is damaged or was written by a newer version. */
fun timelineFromProjectJson(text: String): Timeline? = try {
    json.decodeFromString<SavedProject>(text).takeIf { it.version <= PROJECT_VERSION }?.timeline
} catch (e: IllegalArgumentException) {
    // Covers bad JSON and values the model rejects.
    null
}
