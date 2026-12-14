package com.render.shared.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * [pitch] is applied by the platform's time stretcher. [createPcmEffect] adds any
 * sample processing, which is written here so every platform sounds the same.
 */
enum class VoiceEffect(val label: String, val pitch: Float = 1f) {
    NONE("Normal"),
    CHIPMUNK("Chipmunk", pitch = 1.6f),
    DEEP("Deep", pitch = 0.7f),
    ROBOT("Robot"),
    ECHO("Echo"),
}

/** Processes interleaved 16-bit PCM in place. Keeps state, so use one per stream and thread. */
interface PcmEffect {
    fun process(samples: ShortArray)
    fun reset()
}

fun createPcmEffect(voice: VoiceEffect, sampleRate: Int, channelCount: Int): PcmEffect? =
    when (voice) {
        VoiceEffect.ROBOT -> RingModulator(sampleRate, channelCount)
        VoiceEffect.ECHO -> Echo(sampleRate, channelCount)
        VoiceEffect.NONE, VoiceEffect.CHIPMUNK, VoiceEffect.DEEP -> null
    }

/** Scales the volume in place, clamping instead of wrapping around when boosting. */
fun applyVolume(samples: ShortArray, volume: Float) {
    if (volume == 1f) return
    for (i in samples.indices) {
        samples[i] = (samples[i] * volume).toInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()
    }
}

/** Multiplies the voice by a low sine wave, which gives a metallic "robot" sound. */
class RingModulator(
    sampleRate: Int,
    private val channelCount: Int,
    frequencyHz: Double = 55.0,
) : PcmEffect {
    private val step = 2 * PI * frequencyHz / sampleRate
    private var phase = 0.0

    override fun process(samples: ShortArray) {
        var i = 0
        while (i < samples.size) {
            val carrier = sin(phase)
            repeat(channelCount) {
                if (i < samples.size) {
                    samples[i] = (samples[i] * carrier).toInt().toShort()
                    i++
                }
            }
            phase = (phase + step) % (2 * PI)
        }
    }

    override fun reset() {
        phase = 0.0
    }
}

/** Feedback delay: each repeat is [decay] times as loud as the one before. */
class Echo(
    sampleRate: Int,
    channelCount: Int,
    delayMs: Int = 220,
    private val decay: Float = 0.5f,
) : PcmEffect {
    private val history = ShortArray((sampleRate * delayMs / 1000).coerceAtLeast(1) * channelCount)
    private var position = 0

    override fun process(samples: ShortArray) {
        for (i in samples.indices) {
            val mixed = (samples[i] + history[position] * decay).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            history[position] = mixed
            samples[i] = mixed
            position = (position + 1) % history.size
        }
    }

    override fun reset() {
        history.fill(0)
        position = 0
    }
}
