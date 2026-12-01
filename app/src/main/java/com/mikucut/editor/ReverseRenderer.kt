package com.mikucut.editor

import android.content.Context
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File

/**
 * Renders [startMs]..[endMs] of a video backwards into an H.264 MP4 (no audio, 30 fps, short side <= [maxShortSide]).
 * Frames are pulled with MediaMetadataRetriever and drawn into the encoder's input surface, so it is slow
 * (roughly real time or slower) but needs no extra libraries. Blocking: call from a background thread.
 */
object ReverseRenderer {
    private const val FPS = 30

    fun render(
        context: Context, uri: Uri, startMs: Long, endMs: Long, out: File,
        maxShortSide: Int = 720, onProgress: (Int) -> Unit = {}
    ) {
        val retriever = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            retriever.setDataSource(context, uri)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val srcW = if (rot == 90 || rot == 270) rawH else rawW
            val srcH = if (rot == 90 || rot == 270) rawW else rawH
            val scale = minOf(1f, maxShortSide.toFloat() / minOf(srcW, srcH))
            val reqW = (srcW * scale).toInt().coerceAtLeast(2)
            val reqH = (srcH * scale).toInt().coerceAtLeast(2)

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            val frameCount = ((endUs - startUs) * FPS / 1_000_000L).toInt().coerceAtLeast(1)
            fun frameAt(i: Int): android.graphics.Bitmap? {
                val t = (endUs - i * 1_000_000L / FPS - 1L).coerceIn(startUs, endUs)
                return retriever.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, reqW, reqH)
            }

            // The first decoded frame fixes the real output size (robust against rotation handling differences).
            val first = frameAt(0) ?: throw IllegalStateException("Cannot decode frames from the clip")
            val w = (first.width and 1.inv()).coerceAtLeast(2)
            val h = (first.height and 1.inv()).coerceAtLeast(2)

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, (w * h * FPS * 0.15).toInt().coerceAtLeast(2_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            val mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            var track = -1
            var written = 0L
            val info = MediaCodec.BufferInfo()
            val dst = Rect(0, 0, w, h)

            fun drain(endOfStream: Boolean) {
                while (true) {
                    val idx = enc.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
                    when {
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!endOfStream) return }
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = mux.addTrack(enc.outputFormat)
                            mux.start(); muxerStarted = true
                        }
                        idx >= 0 -> {
                            val buf = enc.getOutputBuffer(idx)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                            if (info.size > 0 && muxerStarted && buf != null) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                info.presentationTimeUs = written * 1_000_000L / FPS
                                mux.writeSampleData(track, buf, info)
                                written++
                            }
                            val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            enc.releaseOutputBuffer(idx, false)
                            if (eos) return
                        }
                    }
                }
            }

            for (i in 0 until frameCount) {
                val bmp = if (i == 0) first else frameAt(i)
                if (bmp != null) {
                    val canvas = surface.lockHardwareCanvas()
                    try { canvas.drawBitmap(bmp, null, dst, null) } finally { surface.unlockCanvasAndPost(canvas) }
                    bmp.recycle()
                }
                drain(false)
                if (i % 5 == 0) onProgress(((i + 1) * 100L / frameCount).toInt())
            }
            enc.signalEndOfInputStream()
            drain(true)
            onProgress(100)
        } finally {
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}
