@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.render.shared.ios

import kotlin.coroutines.resume
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSItemProvider
import platform.Foundation.NSURL
import platform.PhotosUI.*
import platform.UIKit.*
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.darwin.NSObject

/** The system's pickers. Each hands back paths of copies kept inside the app. */
internal class IosPickers(private val scope: CoroutineScope, private val host: () -> UIViewController?) {
    // The pickers hold their delegates weakly, so they are kept here.
    private var videoDelegate: NSObject? = null
    private var audioDelegate: NSObject? = null

    fun videos(onPicked: (List<String>) -> Unit) {
        val configuration = PHPickerConfiguration().apply {
            filter = PHPickerFilter.videosFilter
            selectionLimit = 0 // Any number.
        }
        val delegate = object : NSObject(), PHPickerViewControllerDelegateProtocol {
            override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
                picker.dismissViewControllerAnimated(true, completion = null)
                val providers = didFinishPicking.map { (it as PHPickerResult).itemProvider }
                if (providers.isEmpty()) return
                scope.launch {
                    // Copied in parallel; awaitAll keeps the order they were picked in.
                    onPicked(providers.map { async { copyVideo(it) } }.awaitAll().filterNotNull())
                }
            }
        }
        videoDelegate = delegate
        val picker = PHPickerViewController(configuration = configuration)
        picker.delegate = delegate
        host()?.presentViewController(picker, animated = true, completion = null)
    }

    fun audio(onPicked: (String) -> Unit) {
        val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                AppFiles.import(url)?.let(onPicked)
            }
        }
        audioDelegate = delegate
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeAudio), asCopy = true)
        picker.delegate = delegate
        host()?.presentViewController(picker, animated = true, completion = null)
    }

    private suspend fun copyVideo(provider: NSItemProvider): String? = suspendCancellableCoroutine { continuation ->
        provider.loadFileRepresentationForTypeIdentifier(UTTypeMovie.identifier) { url, _ ->
            // The file is deleted when this returns, so it is copied right here.
            continuation.resume(url?.let { AppFiles.import(it) })
        }
    }
}
