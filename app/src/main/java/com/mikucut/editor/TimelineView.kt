package com.mikucut.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.HorizontalScrollView
import kotlin.math.abs

/**
 * Multi-track timeline. Drag video blocks to reorder, drag audio/text blocks to move them in time,
 * drag the right edge of audio/text blocks to resize, pinch to zoom, drag empty space to scroll.
 */
class TimelineView(context: Context) : View(context) {
    var project: Project = Project("", "")
    var selKind = 0
    var selIndex = -1
    var scrollHost: HorizontalScrollView? = null
    var onSelect: ((Int, Int) -> Unit)? = null
    var onDragBegin: (() -> Unit)? = null
    var onDragEnd: ((Int, Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private var dpPerSec = 70f
    private val ppm: Float get() = dpPerSec * d / 1000f
    private val pad = 8f * d
    private val rulerH = 22f * d
    private val videoH = 54f * d
    private val audioH = 34f * d
    private val textH = 30f * d
    private val gap = 4f * d
    private val edgePx = 16f * d
    private val slop = 8f * d

    private val bgPaint = Paint().apply { color = Color.rgb(20, 20, 30) }
    private val tickPaint = Paint().apply { color = Color.rgb(90, 90, 110); strokeWidth = d }
    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(160, 160, 180); textSize = 10f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2f * d }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f * d }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255) }

    private val videoColor = Color.rgb(98, 70, 160)
    private val audioColor = Color.rgb(28, 120, 100)
    private val textColor = Color.rgb(150, 105, 40)

    // drag state
    private var dragKind = -1
    private var dragIdx = -1
    private var dragEdge = false
    private var dragStarted = false
    private var downX = 0f
    private var downY = 0f
    private var lastRawX = 0f
    private var grabDx = 0f
    private var dragLeft = 0f
    private var origA = 0L   // offset / start
    private var origB = 0L   // trimEnd / duration

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            dpPerSec = (dpPerSec * detector.scaleFactor).coerceIn(15f, 400f)
            refresh()
            return true
        }
    })

    fun refresh() { requestLayout(); invalidate() }

    private fun contentMs(): Long {
        var m = project.totalMs()
        project.audios.forEach { m = maxOf(m, it.offsetMs + it.displayLengthMs) }
        project.texts.forEach { m = maxOf(m, it.startMs + it.durationMs) }
        return m + 3000L
    }

    private val videoTop get() = rulerH + gap
    private val audioBase get() = videoTop + videoH + gap
    private val textBase get() = audioBase + project.audios.size * (audioH + gap)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val contentW = (pad * 2 + contentMs() * ppm).toInt()
        val specW = MeasureSpec.getSize(widthMeasureSpec)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) contentW else maxOf(contentW, specW)
        val h = (textBase + project.texts.size * (textH + gap) + gap).toInt()
        setMeasuredDimension(w, h)
    }

    private fun videoStartMs(i: Int): Long { var s = 0L; for (k in 0 until i) s += project.videos[k].lengthMs; return s }

    private fun videoRect(i: Int): RectF {
        val l = pad + videoStartMs(i) * ppm
        return RectF(l, videoTop, l + maxOf(project.videos[i].lengthMs * ppm, 24f * d), videoTop + videoH)
    }

    private fun audioRect(i: Int): RectF {
        val a = project.audios[i]
        val t = audioBase + i * (audioH + gap)
        val l = pad + a.offsetMs * ppm
        return RectF(l, t, l + maxOf(a.displayLengthMs * ppm, 24f * d), t + audioH)
    }

    private fun textRect(i: Int): RectF {
        val x = project.texts[i]
        val t = textBase + i * (textH + gap)
        val l = pad + x.startMs * ppm
        return RectF(l, t, l + maxOf(x.durationMs * ppm, 24f * d), t + textH)
    }

    private fun snapPoints(): List<Long> {
        val pts = mutableListOf(0L)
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

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        drawRuler(canvas)
        project.videos.forEachIndexed { i, c ->
            if (!(dragKind == 0 && dragStarted && i == dragIdx)) {
                val r = videoRect(i)
                block(canvas, r, videoColor, "${i + 1}. ${c.name}  ${fmt(c.lengthMs)}", selKind == 0 && selIndex == i, false)
            }
        }
        if (dragKind == 0 && dragStarted && dragIdx in project.videos.indices) {
            val c = project.videos[dragIdx]
            val r = videoRect(dragIdx)
            r.offsetTo(dragLeft, r.top)
            block(canvas, r, videoColor, "${dragIdx + 1}. ${c.name}  ${fmt(c.lengthMs)}", true, false)
        }
        project.audios.forEachIndexed { i, a ->
            val extra = "  vol ${(a.volume * 100).toInt()}%" +
                (if (a.fadeInMs > 0) "  in ${a.fadeInMs / 100 / 10f}s" else "") +
                (if (a.fadeOutMs > 0) "  out ${a.fadeOutMs / 100 / 10f}s" else "")
            block(canvas, audioRect(i), audioColor, "\u266B ${a.name}$extra", selKind == 1 && selIndex == i, true)
        }
        project.texts.forEachIndexed { i, t ->
            block(canvas, textRect(i), textColor, "T  ${t.text}", selKind == 2 && selIndex == i, true)
        }
        if (project.videos.isEmpty() && project.audios.isEmpty() && project.texts.isEmpty()) {
            canvas.drawText("Add video, audio or text to start", pad, videoTop + videoH / 2f, rulerText)
        }
    }

    private fun drawRuler(canvas: Canvas) {
        val steps = longArrayOf(1, 2, 5, 10, 30, 60, 120, 300)
        val stepS = steps.firstOrNull { it * dpPerSec >= 56f } ?: 300L
        var t = 0L
        val end = contentMs()
        while (t * 1000 <= end) {
            val x = pad + t * 1000 * ppm
            canvas.drawLine(x, rulerH * 0.55f, x, rulerH, tickPaint)
            canvas.drawText("%d:%02d".format(t / 60, t % 60), x + 3f * d, rulerH * 0.62f, rulerText)
            t += stepS
        }
    }

    private fun block(c: Canvas, r: RectF, color: Int, text: String, selected: Boolean, edge: Boolean) {
        fill.color = color
        c.drawRoundRect(r, 6f * d, 6f * d, fill)
        c.save()
        c.clipRect(r)
        c.drawText(text, r.left + 6f * d, r.centerY() + 4f * d, label)
        if (edge) c.drawRect(r.right - 6f * d, r.top + 4f * d, r.right - 3f * d, r.bottom - 4f * d, handle)
        c.restore()
        if (selected) c.drawRoundRect(r, 6f * d, 6f * d, stroke)
    }

    private fun fmt(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    // ---- touch -------------------------------------------------------------------------------

    private fun hit(x: Float, y: Float): Triple<Int, Int, Boolean>? {
        project.texts.indices.reversed().forEach { i -> val r = textRect(i); if (r.contains(x, y)) return Triple(2, i, x > r.right - edgePx) }
        project.audios.indices.reversed().forEach { i -> val r = audioRect(i); if (r.contains(x, y)) return Triple(1, i, x > r.right - edgePx) }
        project.videos.indices.forEach { i -> if (videoRect(i).contains(x, y)) return Triple(0, i, false) }
        return null
    }

    private fun resetDrag() { dragKind = -1; dragIdx = -1; dragStarted = false; dragEdge = false }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (scaleDetector.isInProgress || e.pointerCount > 1) {
            if (dragStarted) onDragEnd?.invoke(selKind, selIndex)
            resetDrag()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastRawX = e.rawX
                resetDrag()
                val h = hit(e.x, e.y)
                if (h != null) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    dragKind = h.first; dragIdx = h.second; dragEdge = h.third
                    selKind = dragKind; selIndex = dragIdx
                    onSelect?.invoke(selKind, selIndex)
                    when (dragKind) {
                        0 -> grabDx = e.x - videoRect(dragIdx).left
                        1 -> { origA = project.audios[dragIdx].offsetMs; origB = project.audios[dragIdx].trimEndMs }
                        2 -> { origA = project.texts[dragIdx].startMs; origB = project.texts[dragIdx].durationMs }
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragKind < 0) {
                    scrollHost?.scrollBy((lastRawX - e.rawX).toInt(), 0)
                    lastRawX = e.rawX
                    return true
                }
                if (!dragStarted) {
                    if (abs(e.x - downX) < slop && abs(e.y - downY) < slop) return true
                    dragStarted = true
                    onDragBegin?.invoke()
                }
                applyDrag(e.x)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragStarted
                resetDrag()
                if (was) { onDragEnd?.invoke(selKind, selIndex); refresh() } else invalidate()
                return true
            }
        }
        return true
    }

    private fun applyDrag(x: Float) {
        val dxMs = ((x - downX) / ppm).toLong()
        when (dragKind) {
            0 -> {
                dragLeft = x - grabDx
                val list = project.videos
                var idx = dragIdx
                val centerPx = { dragLeft + videoRect(idx).width() / 2f }
                while (idx > 0 && centerPx() < videoRect(idx - 1).centerX()) {
                    list.add(idx - 1, list.removeAt(idx)); idx--
                }
                while (idx < list.size - 1 && centerPx() > videoRect(idx + 1).centerX()) {
                    list.add(idx + 1, list.removeAt(idx)); idx++
                }
                dragIdx = idx; selIndex = idx
            }
            1 -> {
                val a = project.audios[dragIdx]
                if (dragEdge) {
                    if (a.durationMs > 0) a.trimEndMs = (origB + dxMs).coerceIn(a.trimStartMs + 500L, a.durationMs)
                } else a.offsetMs = snap((origA + dxMs).coerceAtLeast(0L), a.displayLengthMs)
            }
            2 -> {
                val t = project.texts[dragIdx]
                if (dragEdge) t.durationMs = snap(t.startMs + (origB + dxMs).coerceAtLeast(300L), 0L).minus(t.startMs).coerceAtLeast(300L)
                else t.startMs = snap((origA + dxMs).coerceAtLeast(0L), t.durationMs)
            }
        }
        requestLayout(); invalidate()
    }
}
