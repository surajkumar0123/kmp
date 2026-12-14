@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.render.android.media

import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import com.render.shared.audio.PcmEffect
import com.render.shared.audio.VoiceEffect
import com.render.shared.audio.applyFade
import com.render.shared.audio.applyVolume
import com.render.shared.audio.createPcmEffect
import com.render.shared.audio.fadeGain
import com.render.shared.timeline.Clip
import com.render.shared.timeline.TextItem
import com.render.shared.timeline.VideoFilter
import java.nio.ByteBuffer

/** Text sizes are measured on a frame with this shorter side. */
private const val TEXT_BASE_SIDE = 720

/**
 * Runs the shared voice effects and volume inside Media3, for both preview and export.
 * [voice] and [volume] may be changed from the main thread while the audio thread is processing.
 */
class ClipAudioProcessor(
    @Volatile var voice: VoiceEffect = VoiceEffect.NONE,
    @Volatile var volume: Float = 1f,
    /** For export: the length of the piece, so it can be faded. The preview leaves fades off. */
    private val lengthMs: Long = 0,
    private val fadeIn: Boolean = false,
    private val fadeOut: Boolean = false,
) : BaseAudioProcessor() {
    private var framesDone = 0L
    // Only touched on the audio thread.
    private var effect: PcmEffect? = null
    private var effectVoice: VoiceEffect? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        effectVoice = null
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return

        val wanted = voice
        if (wanted != effectVoice) {
            effect = createPcmEffect(wanted, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
            effectVoice = wanted
        }

        val samples = ShortArray(inputBuffer.remaining() / 2)
        inputBuffer.asShortBuffer().get(samples)
        inputBuffer.position(inputBuffer.limit())
        effect?.process(samples)
        applyVolume(samples, volume)
        applyFade(
            samples, framesDone, inputAudioFormat.sampleRate, inputAudioFormat.channelCount,
            lengthMs, fadeIn, fadeOut,
        )
        framesDone += samples.size / inputAudioFormat.channelCount

        val output = replaceOutputBuffer(samples.size * 2)
        output.asShortBuffer().put(samples)
        output.limit(samples.size * 2)
    }

    override fun onFlush() {
        effect?.reset()
        framesDone = 0
    }
}

// Column-major 4x4: each group of four is what one input channel adds to R, G, B and A.
private val SEPIA_MATRIX = floatArrayOf(
    0.393f, 0.349f, 0.272f, 0f,
    0.769f, 0.686f, 0.534f, 0f,
    0.189f, 0.168f, 0.131f, 0f,
    0f, 0f, 0f, 1f,
)

/**
 * GPU effects of a clip, used by both preview and export. Order matters: shape, colour, text.
 * The preview draws text itself so it can be dragged, so only export passes [textShortSide].
 */
fun videoEffects(clip: Clip, textShortSide: Int?): List<Effect> = buildList {
    if (clip.rotation != 0) {
        // Media3 rotates anticlockwise.
        add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - clip.rotation).build())
    }
    if (clip.flipped) add(ScaleAndRotateTransformation.Builder().setScale(-1f, 1f).build())
    clip.crop.ratio?.let {
        add(Presentation.createForAspectRatio(it, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
    }
    if (clip.brightness != 0f) add(Brightness(clip.brightness))
    if (clip.contrast != 0f) add(Contrast(clip.contrast))
    if (clip.saturation != 0f) {
        add(HslAdjustment.Builder().adjustSaturation(clip.saturation * 100).build())
    }
    when (clip.filter) {
        VideoFilter.NONE -> Unit
        VideoFilter.GRAYSCALE -> add(RgbFilter.createGrayscaleFilter())
        VideoFilter.INVERT -> add(RgbFilter.createInvertedFilter())
        VideoFilter.SEPIA -> add(RgbMatrix { _, _ -> SEPIA_MATRIX })
    }
    if (textShortSide != null && clip.texts.isNotEmpty()) {
        add(Presentation.createForShortSide(textShortSide))
        val scale = textShortSide.toFloat() / TEXT_BASE_SIDE
        add(OverlayEffect(clip.texts.map { textOverlay(it, scale) }))
    }
    // After the text, so that it fades with the picture. The preview fades on screen instead.
    if (textShortSide != null && (clip.fadeIn || clip.fadeOut)) add(fadeEffect(clip))
}

/** Darkens the frames at the ends of a clip. Times are counted from its first frame. */
private fun fadeEffect(clip: Clip): RgbMatrix {
    var firstUs = -1L
    return RgbMatrix { presentationTimeUs, _ ->
        if (firstUs < 0) firstUs = presentationTimeUs
        val gain = fadeGain((presentationTimeUs - firstUs) / 1_000, clip.durationMs, clip.fadeIn, clip.fadeOut)
        floatArrayOf(
            gain, 0f, 0f, 0f,
            0f, gain, 0f, 0f,
            0f, 0f, gain, 0f,
            0f, 0f, 0f, 1f,
        )
    }
}

private fun textOverlay(item: TextItem, scale: Float): TextOverlay {
    val styled = SpannableString(item.text)
    styled.setSpan(ForegroundColorSpan(item.color.argb.toInt()), 0, item.text.length, 0)
    styled.setSpan(AbsoluteSizeSpan((item.size.px * scale).toInt()), 0, item.text.length, 0)
    // Media3 measures from the centre, -1 to 1, with y pointing up.
    val position = StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(item.x * 2 - 1, 1 - item.y * 2)
        .build()
    return TextOverlay.createStaticTextOverlay(styled, position)
}
