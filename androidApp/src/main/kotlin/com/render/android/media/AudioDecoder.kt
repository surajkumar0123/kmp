package com.render.android.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

private const val TIMEOUT_US = 10_000L

/**
 * Decodes the audio track of a file to 16-bit PCM, one block at a time, on [Dispatchers.IO].
 * Completes without emitting if there is no audio. Cancelling the collector releases the codec.
 */
fun decodeAudio(context: Context, uri: Uri): Flow<ShortArray> = flow {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull { index ->
            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return@flow
        extractor.selectTrack(track)

        val format = extractor.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = decoder
        decoder.configure(format, null, null, 0)
        decoder.start()

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            currentCoroutineContext().ensureActive()

            if (!inputDone) {
                val input = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (input >= 0) {
                    val size = extractor.readSampleData(decoder.getInputBuffer(input)!!, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val output = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            if (output >= 0) {
                if (info.size > 0) {
                    val buffer = decoder.getOutputBuffer(output)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val block = ShortArray(shorts.remaining())
                    shorts.get(block)
                    emit(block)
                }
                decoder.releaseOutputBuffer(output, false)
                outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
    } finally {
        codec?.release()
        extractor.release()
    }
}.flowOn(Dispatchers.IO)
