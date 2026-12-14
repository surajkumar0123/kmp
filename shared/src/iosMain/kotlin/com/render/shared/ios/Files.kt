@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.render.shared.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.*
import platform.posix.memcpy

/**
 * Picked files are copied into the app, and the project stores paths relative to Documents,
 * because iOS may move the app's folder between launches.
 */
internal object AppFiles {
    private val documents: String =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String

    fun path(relative: String): String = "$documents/$relative"

    fun url(relative: String): NSURL = NSURL.fileURLWithPath(path(relative))

    fun exists(relative: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path(relative))

    /** Copies a picked file into the app and returns its relative path. */
    fun import(source: NSURL): String? {
        NSFileManager.defaultManager.createDirectoryAtPath(
            path("media"), withIntermediateDirectories = true, attributes = null, error = null,
        )
        val extension = source.pathExtension?.takeIf { it.isNotEmpty() } ?: "dat"
        val relative = "media/${NSUUID().UUIDString}.$extension"
        val copied = NSFileManager.defaultManager.copyItemAtURL(source, toURL = url(relative), error = null)
        return if (copied) relative else null
    }

    fun temporary(extension: String): String = "${NSTemporaryDirectory()}${NSUUID().UUIDString}.$extension"

    fun delete(path: String) {
        NSFileManager.defaultManager.removeItemAtPath(path, error = null)
    }

    fun readText(relative: String): String? =
        NSString.stringWithContentsOfFile(path(relative), encoding = NSUTF8StringEncoding, error = null)

    fun writeText(relative: String, text: String) {
        write(path(relative), text.encodeToByteArray())
    }

    /** Atomic: the file is written beside the old one and swapped in. */
    fun write(path: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val data = bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.convert()) }
        data.writeToFile(path, atomically = true)
    }
}

internal fun NSData.toByteArray(): ByteArray {
    val result = ByteArray(length.toInt())
    if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return result
}
