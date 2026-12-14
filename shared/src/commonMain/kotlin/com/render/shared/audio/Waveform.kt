package com.render.shared.audio

import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Turns decoded audio into [bars] loudness values between 0 and 1.
 *
 * One coroutine collects [pcm] (the decoder) and several workers measure the blocks.
 * The channel is bounded, so a fast decoder suspends instead of filling memory.
 * Workers finish in any order, so each block carries its index.
 */
suspend fun buildWaveform(
    pcm: Flow<ShortArray>,
    bars: Int,
    workers: Int = 4,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): List<Float> = coroutineScope {
    val blocks = Channel<IndexedValue<ShortArray>>(capacity = workers * 2)
    launch {
        var index = 0
        pcm.collect { blocks.send(IndexedValue(index++, it)) }
        blocks.close()
    }
    val peaks = List(workers) {
        async(dispatcher) {
            val measured = mutableListOf<IndexedValue<Float>>()
            for (block in blocks) measured.add(IndexedValue(block.index, peak(block.value)))
            measured
        }
    }.awaitAll().flatten().sortedBy { it.index }.map { it.value }

    downsample(peaks, bars)
}

private fun peak(samples: ShortArray): Float {
    var max = 0
    for (sample in samples) {
        val level = abs(sample.toInt())
        if (level > max) max = level
    }
    return max / 32768f
}

private fun downsample(values: List<Float>, size: Int): List<Float> {
    if (values.size <= size) return values
    return List(size) { bar ->
        val from = (bar.toLong() * values.size / size).toInt()
        val to = ((bar + 1L) * values.size / size).toInt()
        values.subList(from, to).max()
    }
}
