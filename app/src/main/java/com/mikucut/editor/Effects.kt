package com.mikucut.editor

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.util.Pair
import androidx.media3.common.C
import androidx.media3.common.OverlaySettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.TextOverlay
import java.nio.ByteBuffer

/** Constant volume plus linear fade-in / fade-out. Position is counted in frames since the last flush. */
@UnstableApi
class GainFadeAudioProcessor(
    private val volume: Float,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
    private val lengthMs: Long
) : BaseAudioProcessor() {
    private var frameIndex = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val noop = volume == 1f && fadeInMs <= 0L && fadeOutMs <= 0L
        return if (noop) AudioFormat.NOT_SET else inputAudioFormat
    }

    override fun onFlush(streamMetadata: StreamMetadata) { frameIndex = 0L }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val fmt = inputAudioFormat
        val channels = fmt.channelCount
        val rate = fmt.sampleRate
        val is16 = fmt.encoding == C.ENCODING_PCM_16BIT
        val bytesPerSample = if (is16) 2 else 4
        val frames = remaining / (bytesPerSample * channels)
        val out = replaceOutputBuffer(frames * bytesPerSample * channels)
        val fadeInFrames = fadeInMs * rate / 1000L
        val fadeOutFrames = fadeOutMs * rate / 1000L
        val totalFrames = if (lengthMs > 0L) lengthMs * rate / 1000L else Long.MAX_VALUE
        for (f in 0 until frames) {
            var g = volume
            val pos = frameIndex
            if (fadeInFrames > 0L && pos < fadeInFrames) g *= pos.toFloat() / fadeInFrames
            if (fadeOutFrames > 0L && totalFrames != Long.MAX_VALUE) {
                val left = totalFrames - pos
                if (left < fadeOutFrames) g *= left.coerceAtLeast(0L).toFloat() / fadeOutFrames
            }
            for (c in 0 until channels) {
                if (is16) {
                    val s = inputBuffer.getShort().toInt()
                    out.putShort((s * g).toInt().coerceIn(-32768, 32767).toShort())
                } else {
                    val s = inputBuffer.getFloat()
                    out.putFloat((s * g).coerceIn(-1f, 1f))
                }
            }
            frameIndex++
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}

/** Constant-speed provider for EditedMediaItem.Builder.setSpeed. */
@UnstableApi
class ConstantSpeed(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
}

private fun ease(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

/** Two-keyframe scale/pan animation plus slide/zoom intro transitions. Pan is in NDC (-1..1). */
@UnstableApi
class ClipMotion(
    private val clipDurationUs: Long,
    private val s0: Float, private val s1: Float,
    private val x0: Float, private val x1: Float,
    private val y0: Float, private val y1: Float,
    private val transitionType: Int,
    private val transitionInUs: Long
) : MatrixTransformation {
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val t = if (clipDurationUs > 0) (presentationTimeUs.toFloat() / clipDurationUs).coerceIn(0f, 1f) else 0f
        var s = s0 + (s1 - s0) * t
        var x = x0 + (x1 - x0) * t
        val y = y0 + (y1 - y0) * t
        if ((transitionType == 2 || transitionType == 3) && transitionInUs > 0L && presentationTimeUs < transitionInUs) {
            val p = 1f - ease(presentationTimeUs.toFloat() / transitionInUs)
            if (transitionType == 2) x += 2f * p else s *= 1f + 0.6f * p
        }
        return Matrix().apply { postScale(s, s); postTranslate(x, y) }
    }
}

/** Scales RGB towards black at the start and/or end of a clip. */
@UnstableApi
class FadeMatrix(private val durationUs: Long, private val fadeInUs: Long, private val fadeOutUs: Long) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        var f = 1f
        if (fadeInUs > 0L && presentationTimeUs < fadeInUs) f = presentationTimeUs.toFloat() / fadeInUs
        val remain = durationUs - presentationTimeUs
        if (fadeOutUs > 0L && remain < fadeOutUs) f = minOf(f, remain.coerceAtLeast(0L).toFloat() / fadeOutUs)
        f = f.coerceIn(0f, 1f)
        val m = FloatArray(16)
        m[0] = f; m[5] = f; m[10] = f; m[15] = 1f
        return m
    }
}

/** Fixed colour matrix (column-major 4x4). */
@UnstableApi
class StaticRgbMatrix(private val m: FloatArray) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
}

fun sepiaMatrix(): FloatArray {
    val m = FloatArray(16)
    m[0] = 0.393f; m[4] = 0.769f; m[8] = 0.189f
    m[1] = 0.349f; m[5] = 0.686f; m[9] = 0.168f
    m[2] = 0.272f; m[6] = 0.534f; m[10] = 0.131f
    m[15] = 1f
    return m
}

private class FixedOverlaySettings(
    private val alpha: Float, private val x: Float, private val y: Float, private val scale: Float
) : OverlaySettings {
    override fun getAlphaScale(): Float = alpha
    override fun getBackgroundFrameAnchor(): Pair<Float, Float> = Pair.create(x, y)
    override fun getScale(): Pair<Float, Float> = Pair.create(scale, scale)
}

/**
 * Styled caption. presentationTimeUs is relative to the start of the clip this overlay is attached to,
 * so [clipStartUs] maps it back to project time.
 */
@UnstableApi
class StyledCaptionOverlay(private val item: TextItem, private val clipStartUs: Long) : TextOverlay() {
    private val hidden = SpannableString(" ")
    private val cache = HashMap<Int, SpannableString>()
    private val startUs = item.startMs.coerceAtLeast(0L) * 1000L
    private val endUs = startUs + item.durationMs.coerceAtLeast(0L) * 1000L
    private val clean = item.text.replace('\n', ' ')

    private fun visibleChars(projectUs: Long): Int {
        if (item.anim != 4) return clean.length
        val perCharUs = 70_000L
        return (((projectUs - startUs) / perCharUs).toInt() + 1).coerceIn(1, clean.length)
    }

    private fun styled(count: Int): SpannableString = cache.getOrPut(count) {
        val style = (if (item.bold) Typeface.BOLD else 0) or (if (item.italic) Typeface.ITALIC else 0)
        val family = FONT_FAMILIES.getOrElse(item.font) { "sans-serif" }
        SpannableString(clean.substring(0, count)).apply {
            val flags = Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            setSpan(ForegroundColorSpan(item.color), 0, length, flags)
            setSpan(TypefaceSpan(Typeface.create(family, style)), 0, length, flags)
            if (item.box) setSpan(BackgroundColorSpan(Color.argb(170, 0, 0, 0)), 0, length, flags)
        }
    }

    override fun getText(presentationTimeUs: Long): SpannableString {
        val t = clipStartUs + presentationTimeUs
        if (t < startUs || t >= endUs || clean.isBlank()) return hidden
        return styled(visibleChars(t))
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val t = clipStartUs + presentationTimeUs
        if (t < startUs || t >= endUs || clean.isBlank()) return FixedOverlaySettings(0f, 0f, 0f, 1f)
        val sinceStart = (t - startUs) / 1000f
        val untilEnd = (endUs - t) / 1000f
        var alpha = 1f
        var y = item.posY.coerceIn(-0.95f, 0.95f)
        var scale = item.size.coerceIn(0.1f, 4f)
        when (item.anim) {
            1 -> alpha = minOf(ease(sinceStart / 400f), ease(untilEnd / 400f))
            2 -> {
                val p = 1f - ease(sinceStart / 450f)
                y -= 0.18f * p
                alpha = ease(sinceStart / 300f)
            }
            3 -> {
                val p = (sinceStart / 350f).coerceIn(0f, 1f)
                val over = 1f + 0.25f * kotlin.math.sin(p * Math.PI.toFloat())
                scale *= (0.5f + 0.5f * ease(p)) * over
                alpha = ease(sinceStart / 150f)
            }
        }
        return FixedOverlaySettings(alpha, item.posX.coerceIn(-0.95f, 0.95f), y, scale)
    }
}
