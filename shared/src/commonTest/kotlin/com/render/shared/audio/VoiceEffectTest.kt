package com.render.shared.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals

class VoiceEffectTest {
    @Test
    fun echoRepeatsQuieterAfterTheDelayAcrossBuffers() {
        // 1000 Hz, mono, 2 ms delay: the delay is exactly 2 samples.
        val echo = Echo(sampleRate = 1000, channelCount = 1, delayMs = 2, decay = 0.5f)
        val first = shortArrayOf(1000, 0)
        val second = shortArrayOf(0, 0, 0)

        echo.process(first)
        echo.process(second)

        assertContentEquals(shortArrayOf(500, 0, 250), second)
    }

    @Test
    fun echoClampsInsteadOfOverflowing() {
        val echo = Echo(sampleRate = 1000, channelCount = 1, delayMs = 1, decay = 1f)
        val samples = shortArrayOf(30_000, 30_000)

        echo.process(samples)

        assertContentEquals(shortArrayOf(30_000, Short.MAX_VALUE), samples)
    }

    @Test
    fun volumeScalesAndClamps() {
        val samples = shortArrayOf(100, -100, 30_000)

        applyVolume(samples, 2f)

        assertContentEquals(shortArrayOf(200, -200, Short.MAX_VALUE), samples)
    }

    @Test
    fun resetGivesTheSameOutputAgain() {
        val robot = RingModulator(sampleRate = 8_000, channelCount = 2)
        val first = ShortArray(64) { 10_000 }
        val second = first.copyOf()

        robot.process(first)
        robot.reset()
        robot.process(second)

        assertContentEquals(first, second)
    }
}
