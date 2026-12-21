package com.abhishek.pdfiumpro

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

object PdfExporter {

    class PageSnapshot(
        val pageIdx: Int,
        val ptsW: Float,
        val ptsH: Float,
        val isBlank: Boolean,
        val blankStyle: Int,
        val strokes: List<Stroke>,
        val stickers: List<StickerItem>
    )

    fun exportSnapshots(
        pdfView: TiledPdfView,
        snapshots: List<PageSnapshot>,
        outStream: OutputStream,
        cancelled: AtomicBoolean,
        onProgress: (Int, Int) -> Unit
    ): Boolean {
        val doc = PdfDocument()
        val scratchMaxW = 1240
        val scratchMaxH = 1754
        var scratch: Bitmap? = Bitmap.createBitmap(scratchMaxW, scratchMaxH, Bitmap.Config.ARGB_8888)

        val bgPaint = Paint().apply { color = Color.WHITE }
        val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.ROUND
        }
        val hlLayerPaint = Paint().apply { alpha = 95 }
        val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val tmpPath = Path()
        val srcRect = Rect()
        val dstRect = RectF()
        val ovalRect = RectF()

        try {
            val total = snapshots.size
            for ((i, snap) in snapshots.withIndex()) {
                if (cancelled.get()) return false
                onProgress(i + 1, total)

                val pW = snap.ptsW.roundToInt().coerceAtLeast(100)
                val pH = snap.ptsH.roundToInt().coerceAtLeast(100)
                val info = PdfDocument.PageInfo.Builder(pW, pH, i + 1).create()
                val page = doc.startPage(info)
                val c = page.canvas
                c.drawRect(0f, 0f, pW.toFloat(), pH.toFloat(), bgPaint)

                if (snap.isBlank) {
                    StrokeRenderer.drawBlankBackground(c, snap.blankStyle, 0f, 0f, pW.toFloat(), pH.toFloat())
                } else {
                    val aspect = snap.ptsH / snap.ptsW.coerceAtLeast(1f)
                    var rw = scratchMaxW
                    var rh = (rw * aspect).roundToInt().coerceAtLeast(1)
                    if (rh > scratchMaxH) { rh = scratchMaxH; rw = (rh / aspect).roundToInt().coerceAtLeast(1) }
                    val bmp = scratch
                    if (bmp != null && pdfView.renderPageSafe(snap.pageIdx, rw, rh, bmp)) {
                        srcRect.set(0, 0, rw, rh)
                        dstRect.set(0f, 0f, pW.toFloat(), pH.toFloat())
                        c.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
                    }
                }

                for (st in snap.stickers) {
                    val l = st.x * pW; val t = st.y * pH
                    val rW = max(20f, st.w * pW); val rH = max(14f, st.h * pH)
                    if (st.type == AnnotationStore.STICKER_IMAGE) {
                        val img = decodeForExport(st.data)
                        if (img != null) {
                            dstRect.set(l, t, l + rW, t + rH)
                            c.drawBitmap(img, null, dstRect, bmpPaint)
                            if (!img.isRecycled) img.recycle()
                        }
                    } else if (st.data.isNotEmpty()) {
                        val pd = 4f
                        textPaint.color = st.color
                        textPaint.textSize = max(8f, st.textSizeNorm * pW)
                        val innerW = max(30, (rW - pd * 2f).toInt())
                        val sl = StaticLayout.Builder.obtain(st.data, 0, st.data.length, textPaint, innerW)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
                        c.save(); c.translate(l + pd, t + pd); sl.draw(c); c.restore()
                    }
                }

                val hasHL = snap.strokes.any { it.tool == AnnotationStore.TOOL_HIGHLIGHT }
                if (hasHL) {
                    val sv = c.saveLayer(0f, 0f, pW.toFloat(), pH.toFloat(), hlLayerPaint)
                    try {
                        for (st in snap.strokes) {
                            if (st.tool == AnnotationStore.TOOL_HIGHLIGHT) {
                                StrokeRenderer.drawSingleStroke(c, st, 0f, 0f, pW.toFloat(), pH.toFloat(), 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
                            }
                        }
                    } finally { c.restoreToCount(sv) }
                }
                for (st in snap.strokes) {
                    if (st.tool == AnnotationStore.TOOL_HIGHLIGHT || st.tool == AnnotationStore.TOOL_LASER) continue
                    StrokeRenderer.drawSingleStroke(c, st, 0f, 0f, pW.toFloat(), pH.toFloat(), 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
                }

                doc.finishPage(page)
            }
            if (cancelled.get()) return false
            doc.writeTo(outStream)
            outStream.flush()
            return true
        } finally {
            try { doc.close() } catch (_: Throwable) {}
            scratch?.let { if (!it.isRecycled) it.recycle() }
            scratch = null
        }
    }

    private fun decodeForExport(path: String): Bitmap? {
        return try {
            val f = File(path); if (!f.exists() || f.length() == 0L) return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / sample > 1280) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (_: Throwable) { null }
    }
}
