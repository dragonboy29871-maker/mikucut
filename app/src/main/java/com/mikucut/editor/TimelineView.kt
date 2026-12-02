package com.mikucut.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.abs

/** Loads small keyframe thumbnails off the UI thread and caches them. */
class ThumbLoader(private val context: Context, private val onLoaded: () -> Unit) {
    private val cache = LruCache<String, Bitmap>(160)
    private val pending = HashSet<String>()
    private val exec = Executors.newSingleThreadExecutor()
    private var retriever: MediaMetadataRetriever? = null
    private var retrieverUri: String? = null

    fun get(uri: Uri, timeMs: Long): Bitmap? {
        val bucket = (timeMs / 1000L) * 1000L
        val key = "$uri@$bucket"
        cache.get(key)?.let { return it }
        val start = synchronized(pending) { pending.add(key) }
        if (start) exec.execute { load(uri, bucket, key) }
        return null
    }

    private fun load(uri: Uri, bucketMs: Long, key: String) {
        try {
            if (retrieverUri != uri.toString()) {
                retriever?.release()
                retriever = MediaMetadataRetriever().apply { setDataSource(context, uri) }
                retrieverUri = uri.toString()
            }
            val full = retriever?.getFrameAtTime(bucketMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (full != null) {
                val h = 96
                val w = (full.width * h / full.height.toFloat()).toInt().coerceAtLeast(1)
                val small = Bitmap.createScaledBitmap(full, w, h, true)
                if (small !== full) full.recycle()
                cache.put(key, small)
            }
        } catch (_: Exception) {
        } finally {
            synchronized(pending) { pending.remove(key) }
            onLoaded()
        }
    }

    fun shutdown() {
        exec.shutdownNow()
        try { retriever?.release() } catch (_: Exception) {}
    }
}

/**
 * Multi-track timeline with a fixed centre playhead. Drag empty space to scrub (horizontal) or scroll
 * (vertical). Drag video blocks to reorder, audio/text blocks to move, right edge of audio/text to resize,
 * handles of the selected video clip to trim. Pinch to zoom. Tap the round marker between clips for transitions.
 */
class TimelineView(context: Context) : View(context) {
    var project: Project = Project("", "")
    var selKind = -1
    var selIndex = -1
    var playheadMs = 0L
    var videoMuted = false
    var onSelect: ((Int, Int) -> Unit)? = null
    var onDragBegin: (() -> Unit)? = null
    var onDragEnd: ((Int, Int) -> Unit)? = null
    var onSeek: ((Long) -> Unit)? = null
    var onAddVideo: (() -> Unit)? = null
    var onAddAudio: (() -> Unit)? = null
    var onAddText: (() -> Unit)? = null
    var onMute: (() -> Unit)? = null
    var onTransition: ((Int) -> Unit)? = null

    val thumbs = ThumbLoader(context) { postInvalidate() }

    private val d = resources.displayMetrics.density
    private var dpPerSec = 60f
    private val ppm: Float get() = dpPerSec * d / 1000f
    private val gutterW = 62f * d
    private val rulerH = 24f * d
    private val videoH = 58f * d
    private val audioH = 34f * d
    private val textH = 32f * d
    private val addH = 32f * d
    private val gap = 5f * d
    private val edgePx = 16f * d
    private val handleW = 12f * d
    private val slop = 8f * d
    private var vOff = 0f

    private var cBg = Color.rgb(14, 21, 37)
    private var cRuler = Color.rgb(11, 17, 30)
    private var cLane = Color.rgb(32, 44, 71)
    private var cVideo = Color.rgb(54, 75, 105)
    private var cAudio = Color.rgb(24, 120, 104)
    private var cText = Color.rgb(160, 110, 40)
    private var cAccent = Color.rgb(93, 225, 215)

    fun setThemeColors(background: Int, ruler: Int, lane: Int, video: Int, audio: Int, text: Int, accent: Int) {
        cBg = background; cRuler = ruler; cLane = lane; cVideo = video
        cAudio = audio; cText = text; cAccent = accent
        invalidate()
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2.5f * d }
    private val tick = Paint().apply { color = Color.rgb(110, 110, 125); strokeWidth = d }
    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 170, 185); textSize = 10f * d }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f * d }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 200, 210); textSize = 8.5f * d; textAlign = Paint.Align.CENTER }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f * d; textAlign = Paint.Align.CENTER }
    private val playLine = Paint().apply { color = Color.WHITE; strokeWidth = 2f * d }

    private enum class Mode { NONE, TAP, SCRUB, BLOCK, TRIM_L, TRIM_R }
    private var mode = Mode.NONE
    private var tapAction: (() -> Unit)? = null
    private var dragKind = -1
    private var dragIdx = -1
    private var dragEdge = false
    private var dragStarted = false
    private var axis = 0
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var grabDx = 0f
    private var dragLeft = 0f
    private var origA = 0L
    private var origB = 0L

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            dpPerSec = (dpPerSec * detector.scaleFactor).coerceIn(15f, 400f)
            invalidate()
            return true
        }
    })

    fun refresh() { clampV(); invalidate() }

    override fun onDetachedFromWindow() { thumbs.shutdown(); super.onDetachedFromWindow() }

    // ---- geometry --------------------------------------------------------------------------

    private fun xOf(ms: Long): Float = width / 2f + (ms - playheadMs) * ppm

    private fun contentHeight(): Float =
        rulerH + gap + videoH + gap + project.audios.size * (audioH + gap) + addH + gap +
            project.texts.size * (textH + gap) + addH + gap

    private fun clampV() { vOff = vOff.coerceIn(0f, maxOf(0f, contentHeight() - height)) }

    private val videoY: Float get() = rulerH + gap - vOff
    private val audioY: Float get() = videoY + videoH + gap
    private val addAudioY: Float get() = audioY + project.audios.size * (audioH + gap)
    private val textY: Float get() = addAudioY + addH + gap
    private val addTextY: Float get() = textY + project.texts.size * (textH + gap)

    private fun videoStartMs(i: Int): Long { var s = 0L; for (k in 0 until i) s += project.videos[k].lengthMs; return s }

    private fun videoRect(i: Int): RectF {
        val l = xOf(videoStartMs(i))
        return RectF(l, videoY, l + maxOf(project.videos[i].lengthMs * ppm, 24f * d), videoY + videoH)
    }

    private fun audioRect(i: Int): RectF {
        val a = project.audios[i]
        val t = audioY + i * (audioH + gap)
        val l = xOf(a.offsetMs)
        return RectF(l, t, l + maxOf(a.displayLengthMs * ppm, 24f * d), t + audioH)
    }

    private fun textRect(i: Int): RectF {
        val x = project.texts[i]
        val t = textY + i * (textH + gap)
        val l = xOf(x.startMs)
        return RectF(l, t, l + maxOf(x.durationMs * ppm, 24f * d), t + textH)
    }

    private fun addVideoRect(): RectF {
        val s = 40f * d
        return RectF(width - 8f * d - s, videoY + (videoH - s) / 2f, width - 8f * d, videoY + (videoH + s) / 2f)
    }

    private fun addAudioRect() = RectF(gutterW + 4f * d, addAudioY, width - 4f * d, addAudioY + addH)
    private fun addTextRect() = RectF(gutterW + 4f * d, addTextY, width - 4f * d, addTextY + addH)

    private fun snapPoints(): List<Long> {
        val pts = mutableListOf(0L, playheadMs)
        var s = 0L
        project.videos.forEach { s += it.lengthMs; pts.add(s) }
        return pts
    }

    private fun snap(value: Long, lengthMs: Long): Long {
        val thr = (10f * d / ppm).toLong()
        var best = value
        var bestDist = thr + 1
        for (p in snapPoints()) {
            val d1 = abs(value - p); if (d1 < bestDist) { bestDist = d1; best = p }
            val d2 = abs(value + lengthMs - p); if (d2 < bestDist) { bestDist = d2; best = p - lengthMs }
        }
        return best.coerceAtLeast(0L)
    }

    // ---- drawing ---------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        clampV()
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, Paint().apply { color = cBg })

        // rows (clipped to the area right of the gutter and below the ruler)
        canvas.save()
        canvas.clipRect(gutterW, rulerH, w, h)
        project.videos.forEachIndexed { i, c ->
            if (!(dragKind == 0 && dragStarted && i == dragIdx)) drawVideo(canvas, i, c, videoRect(i))
        }
        if (dragKind == 0 && dragStarted && dragIdx in project.videos.indices) {
            val r = videoRect(dragIdx); r.offsetTo(dragLeft, r.top)
            drawVideo(canvas, dragIdx, project.videos[dragIdx], r)
        }
        project.audios.forEachIndexed { i, a ->
            val extra = "  ${(a.volume * 100).toInt()}%" +
                (if (a.fadeInMs > 0) "  ↗${a.fadeInMs / 100 / 10f}s" else "") +
                (if (a.fadeOutMs > 0) "  ↘${a.fadeOutMs / 100 / 10f}s" else "")
            block(canvas, audioRect(i), cAudio, "\u266B ${a.name}$extra", selKind == 1 && selIndex == i, true)
        }
        project.texts.forEachIndexed { i, t ->
            block(canvas, textRect(i), cText, "T  ${t.text}", selKind == 2 && selIndex == i, true)
        }
        lane(canvas, addAudioRect(), "+ Add audio")
        lane(canvas, addTextRect(), "+ Add text")
        canvas.restore()

        // gutter
        fill.color = cBg
        canvas.drawRect(0f, rulerH, gutterW, h, fill)
        gutterButton(canvas, videoY, videoH, if (videoMuted) "\uD83D\uDD07" else "\uD83D\uDD0A", "Mute clip")
        gutterButton(canvas, addAudioY, addH, "\u266B", null, true)
        gutterButton(canvas, addTextY, addH, "T", null, true)

        drawRuler(canvas)

        // fixed add-video button and playhead
        val a = addVideoRect()
        fill.color = Color.WHITE
        canvas.drawRoundRect(a, 8f * d, 8f * d, fill)
        icon.color = Color.BLACK
        canvas.drawText("+", a.centerX(), a.centerY() + 7f * d, icon)
        icon.color = Color.WHITE
        canvas.drawLine(w / 2f, 0f, w / 2f, h, playLine)
    }

    private fun gutterButton(c: Canvas, top: Float, rowH: Float, glyph: String, caption: String?, compact: Boolean = false) {
        val cx = gutterW / 2f
        val sz = if (compact) 26f * d else 34f * d
        val cy = top + rowH / 2f - (if (caption != null) 5f * d else 0f)
        fill.color = Color.rgb(48, 48, 52)
        c.drawRoundRect(RectF(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2), 8f * d, 8f * d, fill)
        icon.textSize = (if (compact) 14f else 16f) * d
        c.drawText(glyph, cx, cy + 5.5f * d, icon)
        icon.textSize = 20f * d
        if (caption != null) c.drawText(caption, cx, cy + sz / 2 + 10f * d, small)
    }

    private fun lane(c: Canvas, r: RectF, text: String) {
        fill.color = cLane
        c.drawRoundRect(r, 8f * d, 8f * d, fill)
        c.drawText(text, r.left + 10f * d, r.centerY() + 4f * d, label.apply { color = Color.rgb(200, 200, 208) })
        label.color = Color.WHITE
    }

    private fun drawVideo(c: Canvas, i: Int, clip: VideoClip, r: RectF) {
        val selected = selKind == 0 && selIndex == i
        fill.color = cVideo
        c.drawRoundRect(r, 6f * d, 6f * d, fill)
        c.save()
        c.clipRect(r)
        drawThumbs(c, clip, r)
        val tag = (if (clip.speed != 1f) "%.2gx ".format(clip.speed) else "") + (if (clip.reverse) "⟲ " else "") + (if (clip.volume == 0f) "🔇" else "")
        if (tag.isNotBlank()) {
            fill.color = Color.argb(150, 0, 0, 0)
            c.drawRoundRect(RectF(r.left + 4f * d, r.bottom - 17f * d, r.left + 8f * d + label.measureText(tag), r.bottom - 3f * d), 4f * d, 4f * d, fill)
            c.drawText(tag, r.left + 6f * d, r.bottom - 6f * d, label)
        }
        c.restore()
        if (selected) {
            c.drawRoundRect(r, 6f * d, 6f * d, stroke)
            fill.color = Color.WHITE
            c.drawRoundRect(RectF(r.left - 2f * d, r.top, r.left + handleW, r.bottom), 5f * d, 5f * d, fill)
            c.drawRoundRect(RectF(r.right - handleW, r.top, r.right + 2f * d, r.bottom), 5f * d, 5f * d, fill)
            fill.color = Color.rgb(40, 40, 44)
            c.drawRect(r.left + 4f * d, r.centerY() - 8f * d, r.left + 6f * d, r.centerY() + 8f * d, fill)
            c.drawRect(r.right - 6f * d, r.centerY() - 8f * d, r.right - 4f * d, r.centerY() + 8f * d, fill)
        }
        if (i > 0) {
            val cx = r.left
            val cy = r.centerY()
            fill.color = if (clip.transition != 0) cAccent else Color.argb(235, 255, 255, 255)
            c.drawCircle(cx, cy, 11f * d, fill)
            icon.color = Color.BLACK; icon.textSize = 13f * d
            c.drawText("\u21C4", cx, cy + 4.5f * d, icon)
            icon.color = Color.WHITE; icon.textSize = 20f * d
        }
    }

    private fun drawThumbs(c: Canvas, clip: VideoClip, r: RectF) {
        val tileW = videoH * 1.5f
        var k = maxOf(0, ((gutterW - r.left) / tileW).toInt())
        val dstAspect = tileW / r.height()
        while (r.left + k * tileW < minOf(r.right, width.toFloat())) {
            val tl = r.left + k * tileW
            val centerMs = ((k * tileW + tileW / 2f) / ppm * clip.speed).toLong()
            val srcMs = (clip.trimStartMs + centerMs).coerceIn(clip.trimStartMs, maxOf(clip.trimStartMs, clip.trimEndMs - 1L))
            val bmp = thumbs.get(clip.uri, srcMs)
            val dst = RectF(tl, r.top, tl + tileW, r.bottom)
            if (bmp != null) {
                val bw = bmp.width.toFloat(); val bh = bmp.height.toFloat()
                val srcW = if (bw / bh > dstAspect) bh * dstAspect else bw
                val srcH = if (bw / bh > dstAspect) bh else bw / dstAspect
                val sl = ((bw - srcW) / 2f).toInt(); val st = ((bh - srcH) / 2f).toInt()
                c.drawBitmap(bmp, Rect(sl, st, sl + srcW.toInt(), st + srcH.toInt()), dst, null)
            } else {
                fill.color = if (k % 2 == 0) Color.rgb(70, 70, 76) else Color.rgb(62, 62, 68)
                c.drawRect(dst, fill)
            }
            k++
        }
    }

    private fun drawRuler(c: Canvas) {
        fill.color = cRuler
        c.drawRect(0f, 0f, width.toFloat(), rulerH, fill)
        val steps = longArrayOf(1, 2, 5, 10, 30, 60, 120, 300)
        val stepS = steps.firstOrNull { it * dpPerSec >= 64f } ?: 300L
        val stepMs = stepS * 1000L
        val firstMs = playheadMs - ((width / 2f) / ppm).toLong()
        var t = (maxOf(0L, firstMs) / stepMs) * stepMs
        val endMs = playheadMs + ((width / 2f) / ppm).toLong() + stepMs
        while (t <= endMs) {
            val x = xOf(t)
            if (x >= gutterW - 30f * d) {
                val s = t / 1000
                c.drawText("%02d:%02d".format(s / 60, s % 60), x - 14f * d, rulerH * 0.68f, rulerText)
            }
            val dx = xOf(t + stepMs / 2)
            if (dx >= gutterW) { fill.color = Color.rgb(110, 110, 125); c.drawCircle(dx, rulerH * 0.5f, 1.6f * d, fill) }
            t += stepMs
        }
    }

    private fun block(c: Canvas, r: RectF, color: Int, text: String, selected: Boolean, edge: Boolean) {
        fill.color = color
        c.drawRoundRect(r, 6f * d, 6f * d, fill)
        c.save()
        c.clipRect(r)
        c.drawText(text, maxOf(r.left, gutterW) + 6f * d, r.centerY() + 4f * d, label)
        if (edge) {
            fill.color = Color.argb(120, 255, 255, 255)
            c.drawRect(r.right - 6f * d, r.top + 4f * d, r.right - 3f * d, r.bottom - 4f * d, fill)
        }
        c.restore()
        if (selected) c.drawRoundRect(r, 6f * d, 6f * d, stroke)
    }

    // ---- touch -----------------------------------------------------------------------------

    private fun resetDrag() { mode = Mode.NONE; dragKind = -1; dragIdx = -1; dragStarted = false; dragEdge = false; axis = 0; tapAction = null }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (scaleDetector.isInProgress || e.pointerCount > 1) {
            if (dragStarted && mode != Mode.SCRUB) onDragEnd?.invoke(selKind, selIndex)
            resetDrag()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                resetDrag()
                onDown(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val moved = abs(e.x - downX) >= slop || abs(e.y - downY) >= slop
                when (mode) {
                    Mode.TAP -> if (moved) { mode = Mode.NONE; tapAction = null }
                    Mode.SCRUB -> {
                        if (!dragStarted && moved) { dragStarted = true; axis = if (abs(e.x - downX) >= abs(e.y - downY)) 1 else 2 }
                        if (dragStarted) {
                            if (axis == 1) {
                                playheadMs = (playheadMs - ((e.x - lastX) / ppm).toLong()).coerceIn(0L, project.totalMs())
                                onSeek?.invoke(playheadMs)
                            } else { vOff -= (e.y - lastY); clampV() }
                            invalidate()
                        }
                    }
                    Mode.BLOCK, Mode.TRIM_L, Mode.TRIM_R -> {
                        if (!dragStarted && moved) { dragStarted = true; onDragBegin?.invoke() }
                        if (dragStarted) applyDrag(e.x)
                    }
                    Mode.NONE -> {}
                }
                lastX = e.x; lastY = e.y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val m = mode
                val started = dragStarted
                val act = tapAction
                resetDrag()
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    if (m == Mode.TAP) act?.invoke()
                    else if (m == Mode.SCRUB && !started) { selKind = -1; selIndex = -1; onSelect?.invoke(-1, -1) }
                }
                if ((m == Mode.BLOCK || m == Mode.TRIM_L || m == Mode.TRIM_R) && started) onDragEnd?.invoke(selKind, selIndex)
                invalidate()
                return true
            }
        }
        return true
    }

    private fun select(kind: Int, idx: Int) { selKind = kind; selIndex = idx; onSelect?.invoke(kind, idx); invalidate() }

    private fun onDown(x: Float, y: Float) {
        if (addVideoRect().contains(x, y)) { mode = Mode.TAP; tapAction = { onAddVideo?.invoke() }; return }
        if (x < gutterW && y > rulerH) {
            when {
                y >= videoY && y <= videoY + videoH -> { mode = Mode.TAP; tapAction = { onMute?.invoke() } }
                y >= addAudioY && y <= addAudioY + addH -> { mode = Mode.TAP; tapAction = { onAddAudio?.invoke() } }
                y >= addTextY && y <= addTextY + addH -> { mode = Mode.TAP; tapAction = { onAddText?.invoke() } }
                else -> mode = Mode.SCRUB
            }
            return
        }
        if (y < rulerH) { mode = Mode.SCRUB; return }
        val inVideoRow = y >= videoY && y <= videoY + videoH
        // trim handles of the selected video clip
        if (selKind == 0 && selIndex in project.videos.indices && inVideoRow) {
            val r = videoRect(selIndex)
            val hz = 20f * d
            if (x >= r.left - 6f * d && x <= r.left + hz) {
                mode = Mode.TRIM_L; dragKind = 0; dragIdx = selIndex; origA = project.videos[selIndex].trimStartMs; return
            }
            if (x >= r.right - hz && x <= r.right + 6f * d) {
                mode = Mode.TRIM_R; dragKind = 0; dragIdx = selIndex; origB = project.videos[selIndex].trimEndMs; return
            }
        }
        // transition markers
        if (inVideoRow) {
            for (i in 1 until project.videos.size) {
                val cx = xOf(videoStartMs(i))
                if (abs(x - cx) <= 14f * d) { mode = Mode.TAP; tapAction = { onTransition?.invoke(i) }; return }
            }
        }
        // blocks
        for (i in project.texts.indices.reversed()) {
            val r = textRect(i)
            if (r.contains(x, y)) { startBlock(2, i, x > r.right - edgePx, x); return }
        }
        for (i in project.audios.indices.reversed()) {
            val r = audioRect(i)
            if (r.contains(x, y)) { startBlock(1, i, x > r.right - edgePx, x); return }
        }
        for (i in project.videos.indices) {
            if (videoRect(i).contains(x, y)) { startBlock(0, i, false, x); return }
        }
        if (addAudioRect().contains(x, y)) { mode = Mode.TAP; tapAction = { onAddAudio?.invoke() }; return }
        if (addTextRect().contains(x, y)) { mode = Mode.TAP; tapAction = { onAddText?.invoke() }; return }
        mode = Mode.SCRUB
    }

    private fun startBlock(kind: Int, idx: Int, edge: Boolean, x: Float) {
        mode = Mode.BLOCK; dragKind = kind; dragIdx = idx; dragEdge = edge
        when (kind) {
            0 -> grabDx = x - videoRect(idx).left
            1 -> { origA = project.audios[idx].offsetMs; origB = project.audios[idx].trimEndMs }
            2 -> { origA = project.texts[idx].startMs; origB = project.texts[idx].durationMs }
        }
        select(kind, idx)
    }

    private fun applyDrag(x: Float) {
        val dxMs = ((x - downX) / ppm).toLong()
        if (mode == Mode.TRIM_L || mode == Mode.TRIM_R) {
            val clip = project.videos.getOrNull(dragIdx) ?: return
            val dxSrc = (dxMs * clip.speed).toLong()
            if (mode == Mode.TRIM_L) clip.trimStartMs = (origA + dxSrc).coerceIn(0L, maxOf(0L, clip.trimEndMs - 100L))
            else clip.trimEndMs = (origB + dxSrc).coerceIn(clip.trimStartMs + 100L, if (clip.durationMs > 0) clip.durationMs else Long.MAX_VALUE)
            invalidate()
            return
        }
        when (dragKind) {
            0 -> {
                dragLeft = x - grabDx
                val list = project.videos
                var idx = dragIdx
                val centerPx = { dragLeft + videoRect(idx).width() / 2f }
                while (idx > 0 && centerPx() < videoRect(idx - 1).centerX()) { list.add(idx - 1, list.removeAt(idx)); idx-- }
                while (idx < list.size - 1 && centerPx() > videoRect(idx + 1).centerX()) { list.add(idx + 1, list.removeAt(idx)); idx++ }
                dragIdx = idx; selIndex = idx
            }
            1 -> {
                val a = project.audios[dragIdx]
                if (dragEdge) { if (a.durationMs > 0) a.trimEndMs = (origB + dxMs).coerceIn(a.trimStartMs + 500L, a.durationMs) }
                else a.offsetMs = snap((origA + dxMs).coerceAtLeast(0L), a.displayLengthMs)
            }
            2 -> {
                val t = project.texts[dragIdx]
                if (dragEdge) t.durationMs = (snap(t.startMs + (origB + dxMs).coerceAtLeast(300L), 0L) - t.startMs).coerceAtLeast(300L)
                else t.startMs = snap((origA + dxMs).coerceAtLeast(0L), t.durationMs)
            }
        }
        invalidate()
    }
}
