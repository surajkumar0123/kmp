package com.render.shared.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking

class WaveformTest {
    @Test
    fun keepsBlockOrderWithManyWorkers() = runBlocking {
        val blocks = List(500) { shortArrayOf(it.toShort()) }

        val bars = buildWaveform(blocks.asFlow(), bars = 500, workers = 8)

        assertEquals(List(500) { it / 32768f }, bars)
    }

    @Test
    fun downsamplingKeepsTheLoudestValue() = runBlocking {
        val blocks = listOf<Short>(100, -32768, 200, 300).map { shortArrayOf(it) }

        val bars = buildWaveform(blocks.asFlow(), bars = 2)

        assertEquals(listOf(1f, 300 / 32768f), bars)
    }

    @Test
    fun noAudioGivesNoBars() = runBlocking {
        assertEquals(emptyList(), buildWaveform(emptyFlow(), bars = 10))
    }
}
