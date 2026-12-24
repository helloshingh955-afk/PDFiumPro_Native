package com.abhishek.pdfiumpro

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import kotlin.math.abs

/**
 * Zero-allocation + viewport culling helpers for TiledPdfView.
 * Reuses Paint, Path, and RectF objects across 60–120fps frames so the GC never stutters.
 */
class FastRenderHelper {

    // Reusable drawing primitives (zero allocation inside onDraw)
    val tempRect = RectF()
    val strokeBounds = RectF()
    val viewportBounds = RectF()
    val tempPath = Path()
    val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * Captures the currently visible document area into viewportBounds.
     * Call once per page inside onDraw before looping over strokes.
     */
    fun updateViewportBounds(canvas: Canvas, marginPx: Float = 24f) {
        val clip = canvas.clipBounds
        viewportBounds.set(
            clip.left - marginPx,
            clip.top - marginPx,
            clip.right + marginPx,
            clip.bottom + marginPx
        )
    }

    /**
     * Fast AABB (bounding-box) check. Returns false if the stroke is completely off-screen.
     */
    fun isVisible(
        minX: Float, minY: Float, maxX: Float, maxY: Float,
        pad: Float, pTop: Float, pW: Float, pH: Float
    ): Boolean {
        strokeBounds.set(
            pad + minX * pW,
            pTop + minY * pH,
            pad + maxX * pW,
            pTop + maxY * pH
        )
        return RectF.intersects(viewportBounds, strokeBounds)
    }

    /**
     * Reuses tempPath to build a smooth quadratic curve from normalized point arrays.
     */
    fun buildSmoothPath(
        xs: FloatArray,
        ys: FloatArray,
        count: Int,
        pad: Float,
        pTop: Float,
        pW: Float,
        pH: Float
    ): Path {
        tempPath.rewind()
        if (count <= 0) return tempPath

        var prevX = pad + xs[0] * pW
        var prevY = pTop + ys[0] * pH
        tempPath.moveTo(prevX, prevY)

        if (count == 1) {
            tempPath.lineTo(prevX + 0.1f, prevY + 0.1f)
            return tempPath
        }

        for (i in 1 until count) {
            val cx = pad + xs[i] * pW
            val cy = pTop + ys[i] * pH
            val mx = (prevX + cx) * 0.5f
            val my = (prevY + cy) * 0.5f
            tempPath.quadTo(prevX, prevY, mx, my)
            prevX = cx
            prevY = cy
        }
        tempPath.lineTo(prevX, prevY)
        return tempPath
    }

    /**
     * Filters out jitter/duplicate points closer than minDistPx while keeping smooth curves.
     */
    fun shouldAcceptPoint(
        lastX: Float, lastY: Float,
        newX: Float, newY: Float,
        minDistPx: Float = 1.5f
    ): Boolean {
        return abs(newX - lastX) >= minDistPx || abs(newY - lastY) >= minDistPx
    }

    /**
     * Feeds historical touch samples from ACTION_MOVE into your stroke callback for buttery stylus ink.
     */
    inline fun forEachHistoricalPoint(
        ev: MotionEvent,
        onPoint: (x: Float, y: Float, pressure: Float) -> Unit
    ) {
        val hCount = ev.historySize
        for (i in 0 until hCount) {
            onPoint(ev.getHistoricalX(i), ev.getHistoricalY(i), ev.getHistoricalPressure(i))
        }
        onPoint(ev.x, ev.y, ev.pressure)
    }
}
