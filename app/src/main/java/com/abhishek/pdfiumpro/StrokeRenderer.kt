package com.abhishek.pdfiumpro

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object StrokeRenderer {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1"); strokeWidth = 1.6f
    }
    private val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FCA5A5"); strokeWidth = 2f
    }

    fun drawBlankBackground(canvas: Canvas, style: Int, left: Float, top: Float, pW: Float, pH: Float) {
        if (style == AnnotationStore.BLANK_RULED) {
            val step = pH / 28f
            var y = top + step * 2f
            while (y < top + pH - step * 0.5f) {
                canvas.drawLine(left + pW * 0.04f, y, left + pW * 0.96f, y, linePaint)
                y += step
            }
            canvas.drawLine(left + pW * 0.11f, top + step, left + pW * 0.11f, top + pH - step, marginPaint)
        } else if (style == AnnotationStore.BLANK_GRID) {
            val step = pW / 24f
            var x = left + step
            while (x < left + pW) {
                canvas.drawLine(x, top, x, top + pH, linePaint)
                x += step
            }
            var y = top + step
            while (y < top + pH) {
                canvas.drawLine(left, y, left + pW, y, linePaint)
                y += step
            }
        }
    }

    fun drawSingleStroke(
        canvas: Canvas, st: Stroke, left: Float, top: Float, pW: Float, pH: Float, alpha: Int,
        inkPaint: Paint, hlPaint: Paint, laserGlowPaint: Paint, tmpPath: Path, ovalRect: RectF
    ) {
        val n = st.xs.size
        if (n < 1) return
        val wPx = max(1f, st.widthNorm * pW)

        if (AnnotationStore.isShapeTool(st.tool)) {
            if (n < 2) return
            val x0 = left + st.xs[0] * pW; val y0 = top + st.ys[0] * pH
            val x1 = left + st.xs[n - 1] * pW; val y1 = top + st.ys[n - 1] * pH
            inkPaint.color = st.color; inkPaint.alpha = 255; inkPaint.strokeWidth = wPx * 1.15f
            when (st.tool) {
                AnnotationStore.TOOL_LINE -> canvas.drawLine(x0, y0, x1, y1, inkPaint)
                AnnotationStore.TOOL_ARROW -> {
                    canvas.drawLine(x0, y0, x1, y1, inkPaint)
                    val ang = atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                    val head = max(18f, wPx * 5.2f)
                    val a1 = ang + PI - 0.52; val a2 = ang + PI + 0.52
                    canvas.drawLine(x1, y1, x1 + (cos(a1) * head).toFloat(), y1 + (sin(a1) * head).toFloat(), inkPaint)
                    canvas.drawLine(x1, y1, x1 + (cos(a2) * head).toFloat(), y1 + (sin(a2) * head).toFloat(), inkPaint)
                }
                AnnotationStore.TOOL_RECT -> canvas.drawRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), inkPaint)
                AnnotationStore.TOOL_CIRCLE -> {
                    ovalRect.set(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))
                    canvas.drawOval(ovalRect, inkPaint)
                }
            }
            return
        }

        if (st.tool == AnnotationStore.TOOL_INK || st.tool == AnnotationStore.TOOL_RAINBOW) {
            inkPaint.alpha = 255
            if (n == 1) {
                inkPaint.color = if (st.tool == AnnotationStore.TOOL_RAINBOW && st.segColors.isNotEmpty()) st.segColors[0] else st.color
                inkPaint.strokeWidth = wPx * 1.15f
                canvas.drawPoint(left + st.xs[0] * pW, top + st.ys[0] * pH, inkPaint)
                return
            }
            var p0x = left + st.xs[0] * pW; var p0y = top + st.ys[0] * pH
            var lastMidX = p0x; var lastMidY = p0y
            var curCol = if (st.tool == AnnotationStore.TOOL_RAINBOW && st.segColors.isNotEmpty()) st.segColors[0] else st.color
            var curW = max(1f, wPx * (if (st.ws.isNotEmpty()) st.ws[0] else 1f) * 1.25f)
            var pathOpen = false; var segs = 0
            for (i in 1 until n) {
                val p1x = left + st.xs[i] * pW; val p1y = top + st.ys[i] * pH
                val midX = (p0x + p1x) * 0.5f; val midY = (p0y + p1y) * 0.5f
                var wf = if (i < st.ws.size) st.ws[i] else 1f
                if (i == 1 || i == n - 1) wf *= 0.80f
                val c = if (st.tool == AnnotationStore.TOOL_RAINBOW && i < st.segColors.size) st.segColors[i] else st.color
                val w = max(1f, wPx * wf * 1.25f)
                if (!pathOpen || c != curCol || abs(w - curW) > 0.45f || segs >= 32) {
                    if (pathOpen) { inkPaint.color = curCol; inkPaint.strokeWidth = curW; canvas.drawPath(tmpPath, inkPaint) }
                    tmpPath.reset(); tmpPath.moveTo(lastMidX, lastMidY)
                    curCol = c; curW = w; pathOpen = true; segs = 0
                }
                tmpPath.quadTo(p0x, p0y, midX, midY); segs++
                lastMidX = midX; lastMidY = midY; p0x = p1x; p0y = p1y
            }
            tmpPath.lineTo(p0x, p0y)
            inkPaint.color = curCol; inkPaint.strokeWidth = curW
            canvas.drawPath(tmpPath, inkPaint)
            return
        }

        tmpPath.reset()
        val x0 = left + st.xs[0] * pW; val y0 = top + st.ys[0] * pH
        tmpPath.moveTo(x0, y0)
        if (n == 1) tmpPath.lineTo(x0 + 0.5f, y0 + 0.5f)
        else {
            for (i in 1 until n - 1) {
                val xi = left + st.xs[i] * pW; val yi = top + st.ys[i] * pH
                val xn = left + st.xs[i + 1] * pW; val yn = top + st.ys[i + 1] * pH
                tmpPath.quadTo(xi, yi, (xi + xn) * 0.5f, (yi + yn) * 0.5f)
            }
            tmpPath.lineTo(left + st.xs[n - 1] * pW, top + st.ys[n - 1] * pH)
        }
        if (st.tool == AnnotationStore.TOOL_HIGHLIGHT) {
            hlPaint.color = st.color; hlPaint.alpha = 255; hlPaint.strokeWidth = wPx; canvas.drawPath(tmpPath, hlPaint)
        } else if (st.tool == AnnotationStore.TOOL_LASER) {
            laserGlowPaint.color = Color.parseColor("#FF2E63"); laserGlowPaint.alpha = (alpha * 0.35f).toInt(); laserGlowPaint.strokeWidth = wPx * 2.2f
            canvas.drawPath(tmpPath, laserGlowPaint)
            inkPaint.color = Color.parseColor("#FF2E63"); inkPaint.alpha = alpha; inkPaint.strokeWidth = wPx
            canvas.drawPath(tmpPath, inkPaint)
        }
    }

    // D & E: Real paper masking tape texture (opaque cream base + fiber lines)
    fun drawPaperTape(canvas: Canvas, path: Path, widthPx: Float, basePaint: Paint) {
        val prevColor = basePaint.color
        val prevAlpha = basePaint.alpha
        val prevW = basePaint.strokeWidth
        val prevCap = basePaint.strokeCap
        basePaint.strokeCap = Paint.Cap.BUTT
        basePaint.color = Color.parseColor("#E9DEC3")
        basePaint.alpha = 255
        basePaint.strokeWidth = widthPx
        canvas.drawPath(path, basePaint)
        basePaint.color = Color.parseColor("#D5C7A6")
        basePaint.alpha = 180
        basePaint.strokeWidth = (widthPx * 0.14f).coerceAtLeast(2f)
        canvas.drawPath(path, basePaint)
        basePaint.color = prevColor
        basePaint.alpha = prevAlpha
        basePaint.strokeWidth = prevW
        basePaint.strokeCap = prevCap
    }

}
