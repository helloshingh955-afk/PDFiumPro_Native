package com.abhishek.pdfiumpro

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Debug
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class TiledPdfView(context: Context) : View(context) {

    var onPageChanged: ((Int, Int) -> Unit)? = null

    private val zoomLevels = floatArrayOf(1.0f, 1.5f, 2.25f, 3.5f, 5.0f)
    private val pool = TileCachePool()
    private val pad = 8f
    private val pageGap = 20f

    @Volatile private var docHandle: Long = 0L
    @Volatile private var openGen: Int = 0
    @Volatile private var pageCount: Int = 0
    private var pagePtsW = FloatArray(0)
    private var pagePtsH = FloatArray(0)
    private var dispW = FloatArray(0)
    private var dispH = FloatArray(0)
    private var pageTop = FloatArray(0)
    private var totalDocH = 0f
    private var lastLayoutW = 0

    private var userScale = 1.0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var frameId = 0L
    private var lastReportedPage = -1

    @Volatile private var visFirst = 0
    @Volatile private var visLast = 0
    @Volatile private var curLevelIdx = 0
    @Volatile private var destroyed = false

    private val queueLock = Object()
    private val pendingThumbs = LinkedHashSet<Int>()
    private data class TileJob(val key: TileKey, val fullW: Int, val fullH: Int, val left: Int, val top: Int, val w: Int, val h: Int)
    private val pendingTiles = LinkedHashMap<TileKey, TileJob>()
    private var workerThread: Thread? = null

    private val scroller = OverScroller(context)
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val old = userScale
            userScale = (userScale * d.scaleFactor).coerceIn(1.0f, 5.0f)
            val ratio = userScale / old
            scrollX = (scrollX + d.focusX) * ratio - d.focusX
            scrollY = (scrollY + d.focusY) * ratio - d.focusY
            clampScroll()
            invalidate()
            return true
        }
    })
    private var velocityTracker: VelocityTracker? = null
    private var lastX = 0f
    private var lastY = 0f
    private var isPanning = false
    private var multiTouchLock = false

    // Left rubber slow-scroll slider
    private var dragLeft = false
    private var leftLastY = 0f
    private var leftThumbY = -1f
    private val leftTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 148, 163, 184) }
    private val leftThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 37, 99, 235) }
    private val leftIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 26f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }

    // Right fast scrollbar
    private var dragRight = false
    private var lastScrollMs = 0L
    private var rightThumbY = 120f
    private val sbTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 148, 163, 184) }
    private val sbThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val sbPillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 15, 23, 42) }
    private val sbPillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 32f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val hideSbRunnable = Runnable { invalidate() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#1E293B") }
    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY; textSize = 38f; textAlign = Paint.Align.CENTER
    }
    private val srcRect = Rect()
    private val dstRect = RectF()

    init {
        startWorker()
    }

    fun openFd(detachedFd: Int): Boolean {
        val handle = PdfiumBridge.nativeOpenFd(detachedFd)
        if (handle == 0L) return false
        val count = PdfiumBridge.nativeGetPageCount(handle)
        val pw = FloatArray(count)
        val ph = FloatArray(count)
        val tmp = FloatArray(2)
        for (i in 0 until count) {
            if (PdfiumBridge.nativeGetPageSize(handle, i, tmp)) {
                pw[i] = tmp[0]; ph[i] = tmp[1]
            } else {
                pw[i] = 595f; ph[i] = 842f
            }
        }
        val oldHandle = docHandle
        synchronized(queueLock) {
            openGen++
            pendingThumbs.clear()
            pendingTiles.clear()
            docHandle = handle
            pageCount = count
            pagePtsW = pw
            pagePtsH = ph
        }
        if (oldHandle != 0L) PdfiumBridge.nativeClose(oldHandle)
        pool.invalidateAll()
        userScale = 1.0f
        scrollX = 0f
        scrollY = 0f
        lastLayoutW = 0
        recomputeLayout(keepPage = 1)
        lastReportedPage = -1
        reportPage()
        invalidate()
        return true
    }

    fun getPageCount(): Int = pageCount

    fun getCurrentPage(): Int {
        if (pageCount == 0 || pageTop.isEmpty()) return 0
        val centerDocY = (scrollY + height * 0.35f) / userScale.coerceAtLeast(0.1f)
        var lo = 0; var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (pageTop[mid] <= centerDocY) lo = mid else hi = mid - 1
        }
        return (lo + 1).coerceIn(1, pageCount)
    }

    fun jumpToPage(page1Based: Int) {
        if (pageCount == 0) return
        val idx = (page1Based - 1).coerceIn(0, pageCount - 1)
        scroller.forceFinished(true)
        scrollY = (pageTop[idx] - pad).coerceAtLeast(0f) * userScale
        clampScroll()
        reportPage()
        invalidate()
    }

    fun onTrimMemoryCritical() {
        val h = docHandle
        if (h != 0L) Thread { PdfiumBridge.nativeReopenDoc(h) }.start()
        pool.invalidateTilesOnly()
        invalidate()
    }

    fun getHealthLine(): String {
        val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
        val reopens = if (docHandle != 0L) PdfiumBridge.nativeGetReopenCount(docHandle) else 0
        return "Native:${nativeMb}MB | ${pool.statsText()} | Reopen:$reopens"
    }

    fun release() {
        destroyed = true
        removeCallbacks(hideSbRunnable)
        synchronized(queueLock) {
            pendingThumbs.clear()
            pendingTiles.clear()
            queueLock.notifyAll()
        }
        try { workerThread?.join(1500) } catch (_: Throwable) {}
        val h = docHandle
        docHandle = 0L
        if (h != 0L) PdfiumBridge.nativeClose(h)
        pool.releaseAll()
    }

    private fun recomputeLayout(keepPage: Int) {
        if (width <= 0 || pageCount == 0) return
        val fitW = (width - pad * 2f).coerceAtLeast(100f)
        val dw = FloatArray(pageCount)
        val dh = FloatArray(pageCount)
        val top = FloatArray(pageCount)
        var y = pad
        for (i in 0 until pageCount) {
            val aspect = (pagePtsH[i] / pagePtsW[i].coerceAtLeast(1f)).coerceIn(0.25f, 4.0f)
            dw[i] = fitW
            dh[i] = fitW * aspect
            top[i] = y
            y += dh[i] + pageGap
        }
        dispW = dw; dispH = dh; pageTop = top; totalDocH = y
        lastLayoutW = width
        if (keepPage in 1..pageCount) {
            scrollY = (pageTop[keepPage - 1] - pad).coerceAtLeast(0f) * userScale
        }
        clampScroll()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastLayoutW && pageCount > 0) {
            val savedPage = getCurrentPage().coerceAtLeast(1)
            pool.invalidateAll()
            recomputeLayout(keepPage = savedPage)
            reportPage()
        }
    }

    private fun pickLevelIndex(): Int {
        for (i in zoomLevels.indices) {
            if (zoomLevels[i] >= userScale * 0.92f) return i
        }
        return zoomLevels.lastIndex
    }

    private fun clampScroll() {
        val maxX = max(0f, width * userScale - width)
        val maxY = max(0f, totalDocH * userScale - height + 100f)
        scrollX = scrollX.coerceIn(0f, maxX)
        scrollY = scrollY.coerceIn(0f, maxY)
    }

    private fun showScrollbar() {
        lastScrollMs = System.currentTimeMillis()
        removeCallbacks(hideSbRunnable)
        postDelayed(hideSbRunnable, 1900)
    }

    private fun reportPage() {
        showScrollbar()
        val cur = getCurrentPage()
        if (cur != lastReportedPage) {
            lastReportedPage = cur
            onPageChanged?.invoke(cur, pageCount)
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollX = scroller.currX.toFloat()
            scrollY = scroller.currY.toFloat()
            clampScroll()
            reportPage()
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        if (pageCount == 0 || pageTop.isEmpty()) {
            canvas.drawText("Tap 'Open PDF' to test PDFium Tiled Engine", width / 2f, height / 2f, hintPaint)
            return
        }

        frameId++
        val nowMs = SystemClock.uptimeMillis()
        val visDocTop = scrollY / userScale
        val visDocBot = (scrollY + height) / userScale
        val visDocLeft = scrollX / userScale
        val visDocRight = (scrollX + width) / userScale

        var first = 0
        var last = pageCount - 1
        var lo = 0; var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (pageTop[mid] <= visDocTop) lo = mid else hi = mid - 1
        }
        first = lo
        var idx = first
        while (idx + 1 < pageCount && pageTop[idx + 1] <= visDocBot) idx++
        last = idx

        val levelIdx = pickLevelIndex()
        val levelScale = zoomLevels[levelIdx]
        visFirst = first; visLast = last; curLevelIdx = levelIdx

        val newThumbs = ArrayList<Int>()
        val newTiles = ArrayList<TileJob>()

        canvas.save()
        canvas.translate(-scrollX, -scrollY)
        canvas.scale(userScale, userScale)

        synchronized(pool.lock) {
            for (p in first..last) {
                val pTop = pageTop[p]
                val pW = dispW[p]
                val pH = dispH[p]
                dstRect.set(pad, pTop, pad + pW, pTop + pH)
                canvas.drawRect(dstRect, pagePaint)

                // Always draw thumbnail first so zooming/scrolling never flashes white
                val th = pool.getThumb(p, frameId, nowMs)
                if (th != null) {
                    srcRect.set(0, 0, th.drawW, th.drawH)
                    canvas.drawBitmap(th.bitmap, srcRect, dstRect, bmpPaint)
                } else {
                    newThumbs.add(p)
                }

                // Draw crisp 512x512 tiles only for visible viewport region
                val fullW = (pW * levelScale).roundToInt().coerceAtLeast(1)
                val fullH = (pH * levelScale).roundToInt().coerceAtLeast(1)
                val pxL = ((visDocLeft - pad) * levelScale).coerceIn(0f, fullW.toFloat())
                val pxT = ((visDocTop - pTop) * levelScale).coerceIn(0f, fullH.toFloat())
                val pxR = ((visDocRight - pad) * levelScale).coerceIn(0f, fullW.toFloat())
                val pxB = ((visDocBot - pTop) * levelScale).coerceIn(0f, fullH.toFloat())

                if (pxR > pxL && pxB > pxT) {
                    val ts = pool.tileSize
                    val tx0 = floor(pxL / ts).toInt().coerceAtLeast(0)
                    val tx1 = ceil(pxR / ts).toInt() - 1
                    val ty0 = floor(pxT / ts).toInt().coerceAtLeast(0)
                    val ty1 = ceil(pxB / ts).toInt() - 1

                    for (ty in ty0..ty1) {
                        for (tx in tx0..tx1) {
                            val tLeft = tx * ts
                            val tTop = ty * ts
                            val tW = min(ts, fullW - tLeft)
                            val tH = min(ts, fullH - tTop)
                            if (tW <= 0 || tH <= 0) continue

                            val key = TileKey(p, levelIdx, tx, ty)
                            val entry = pool.getTile(key, frameId, nowMs)
                            if (entry != null) {
                                srcRect.set(0, 0, entry.drawW, entry.drawH)
                                dstRect.set(
                                    pad + tLeft / levelScale,
                                    pTop + tTop / levelScale,
                                    pad + (tLeft + entry.drawW) / levelScale,
                                    pTop + (tTop + entry.drawH) / levelScale
                                )
                                canvas.drawBitmap(entry.bitmap, srcRect, dstRect, bmpPaint)
                            } else {
                                newTiles.add(TileJob(key, fullW, fullH, tLeft, tTop, tW, tH))
                            }
                        }
                    }
                }
            }
        }
        canvas.restore()

        if (newThumbs.isNotEmpty() || newTiles.isNotEmpty()) {
            synchronized(queueLock) {
                for (p in newThumbs) pendingThumbs.add(p)
                for (j in newTiles) pendingTiles[j.key] = j
                while (pendingTiles.size > 40) {
                    val firstKey = pendingTiles.keys.firstOrNull() ?: break
                    pendingTiles.remove(firstKey)
                }
                queueLock.notifyAll()
            }
        }

        // Left rubber slow-scroll slider
        val lTop = 60f
        val lBot = max(lTop + 20f, height - 60f)
        if (leftThumbY < lTop || leftThumbY > lBot) leftThumbY = height * 0.5f
        canvas.drawRoundRect(RectF(10f, lTop, 18f, lBot), 6f, 6f, leftTrackPaint)
        val th = if (dragLeft) 116f else 94f
        val tw = if (dragLeft) 34f else 26f
        leftThumbPaint.color = if (dragLeft) Color.parseColor("#38BDF8") else Color.argb(220, 37, 99, 235)
        val lRect = RectF(4f, leftThumbY - th / 2f, 4f + tw, leftThumbY + th / 2f)
        canvas.drawRoundRect(lRect, 14f, 14f, leftThumbPaint)
        canvas.drawText("↕", lRect.centerX(), lRect.centerY() + 9f, leftIconPaint)

        // Right fast scrollbar
        if (pageCount > 1 && (dragRight || System.currentTimeMillis() - lastScrollMs < 1800L)) {
            val topPad = 48f
            val botPad = 48f
            val trackH = max(1f, height - topPad - botPad)
            val maxY = max(1f, totalDocH * userScale - height + 100f)
            rightThumbY = topPad + (scrollY / maxY).coerceIn(0f, 1f) * trackH
            val tx = width - 18f
            canvas.drawRoundRect(RectF(tx - 4f, topPad, tx + 4f, height - botPad), 6f, 6f, sbTrackPaint)
            val sbH = if (dragRight) 110f else 86f
            val sbW = if (dragRight) 24f else 18f
            canvas.drawRoundRect(
                RectF(width - sbW - 8f, rightThumbY - sbH / 2f, width - 8f, rightThumbY + sbH / 2f),
                12f, 12f, sbThumbPaint
            )
            val txt = "${getCurrentPage()} / $pageCount"
            val pw = sbPillText.measureText(txt) + 42f
            val ph = 60f
            val pr = width - sbW - 22f
            val pt = (rightThumbY - ph / 2f).coerceIn(16f, height - ph - 16f)
            val pill = RectF(pr - pw, pt, pr, pt + ph)
            canvas.drawRoundRect(pill, 30f, 30f, sbPillBg)
            canvas.drawText(txt, pill.centerX(), pill.centerY() + 11f, sbPillText)
        }
    }

    private fun startWorker() {
        workerThread = Thread({
            while (!destroyed) {
                var thumbPage: Int? = null
                var tileJob: TileJob? = null
                var myGen = 0
                var myHandle = 0L

                synchronized(queueLock) {
                    while (!destroyed && pendingThumbs.isEmpty() && pendingTiles.isEmpty()) {
                        try { queueLock.wait() } catch (_: InterruptedException) {}
                    }
                    if (destroyed) return@Thread
                    myGen = openGen
                    myHandle = docHandle
                    val f = visFirst; val l = visLast; val lvl = curLevelIdx

                    val thIt = pendingThumbs.iterator()
                    while (thIt.hasNext()) {
                        val cand = thIt.next()
                        thIt.remove()
                        if (cand in (f - 1)..(l + 1) && !pool.hasThumb(cand)) {
                            thumbPage = cand
                            break
                        }
                    }
                    if (thumbPage == null) {
                        val tIt = pendingTiles.entries.iterator()
                        while (tIt.hasNext()) {
                            val j = tIt.next().value
                            tIt.remove()
                            if (j.key.page in f..l && j.key.level == lvl && !pool.hasTile(j.key)) {
                                tileJob = j
                                break
                            }
                        }
                    }
                }

                if (myHandle == 0L || myGen != openGen) continue

                if (thumbPage != null) {
                    val p = thumbPage!!
                    if (p in 0 until pageCount) {
                        val aspect = (pagePtsH[p] / pagePtsW[p].coerceAtLeast(1f)).coerceIn(0.25f, 4.0f)
                        var tw = pool.thumbW
                        var th = (tw * aspect).roundToInt().coerceAtLeast(1)
                        if (th > pool.thumbH) {
                            th = pool.thumbH
                            tw = (th / aspect).roundToInt().coerceAtLeast(1)
                        }
                        val bmp = pool.borrowThumbBitmap(frameId, visFirst, visLast)
                        if (bmp != null) {
                            val ok = PdfiumBridge.nativeRenderTile(myHandle, p, tw, th, 0, 0, tw, th, bmp)
                            if (ok && myGen == openGen) {
                                pool.commitThumb(p, bmp, tw, th, frameId)
                                postInvalidate()
                            } else {
                                pool.returnThumbBitmap(bmp)
                            }
                        }
                    }
                } else if (tileJob != null) {
                    val j = tileJob!!
                    val bmp = pool.borrowTileBitmap(frameId, visFirst, visLast)
                    if (bmp != null) {
                        val ok = PdfiumBridge.nativeRenderTile(
                            myHandle, j.key.page, j.fullW, j.fullH,
                            j.left, j.top, j.w, j.h, bmp
                        )
                        if (ok && myGen == openGen && j.key.level == curLevelIdx) {
                            pool.commitTile(j.key, bmp, j.w, j.h, frameId)
                            postInvalidate()
                        } else {
                            pool.returnTileBitmap(bmp)
                        }
                    }
                }
            }
        }, "pdfium-tile-worker").apply { start() }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        val action = e.actionMasked

        if (e.pointerCount >= 2) {
            multiTouchLock = true
            isPanning = true
            dragLeft = false
            dragRight = false
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                lastX = (e.getX(0) + e.getX(1)) * 0.5f
                lastY = (e.getY(0) + e.getY(1)) * 0.5f
            } else if (action == MotionEvent.ACTION_MOVE && !scaleDetector.isInProgress) {
                val cx = (e.getX(0) + e.getX(1)) * 0.5f
                val cy = (e.getY(0) + e.getY(1)) * 0.5f
                scrollX -= (cx - lastX); scrollY -= (cy - lastY)
                lastX = cx; lastY = cy
                clampScroll(); reportPage(); invalidate()
            }
            return true
        }
        if (multiTouchLock) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                multiTouchLock = false; isPanning = false
            }
            return true
        }

        if (dragLeft) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - leftLastY; leftLastY = e.y
                    leftThumbY = e.y.coerceIn(70f, max(70f, height - 70f))
                    val avgH = if (pageCount > 0) (totalDocH / pageCount) else height.toFloat()
                    val fineSpeed = (1.5f * avgH * userScale) / max(400f, height.toFloat())
                    scroller.forceFinished(true)
                    scrollY += dy * fineSpeed
                    clampScroll(); reportPage(); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragLeft = false
                    leftThumbY = height * 0.5f
                    invalidate()
                }
            }
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && pageCount > 0 && e.x <= 68f) {
            dragLeft = true; leftLastY = e.y
            leftThumbY = e.y.coerceIn(70f, max(70f, height - 70f))
            scroller.forceFinished(true); invalidate()
            return true
        }

        if (dragRight) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    val frac = ((e.y - 48f) / max(1f, height - 96f)).coerceIn(0f, 1f)
                    val maxY = max(1f, totalDocH * userScale - height + 100f)
                    scroller.forceFinished(true)
                    scrollY = frac * maxY
                    clampScroll(); reportPage(); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragRight = false; showScrollbar(); invalidate()
                }
            }
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && pageCount > 1 && e.x >= width - 58f) {
            dragRight = true; scroller.forceFinished(true)
            val frac = ((e.y - 48f) / max(1f, height - 96f)).coerceIn(0f, 1f)
            val maxY = max(1f, totalDocH * userScale - height + 100f)
            scrollY = frac * maxY
            clampScroll(); reportPage(); invalidate()
            return true
        }

        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(e)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                lastX = e.x; lastY = e.y; isPanning = true
            }
            MotionEvent.ACTION_MOVE -> if (isPanning) {
                val dx = e.x - lastX; val dy = e.y - lastY
                if (hypot(dx, dy) > 0.5f) {
                    scrollX -= dx; scrollY -= dy
                    lastX = e.x; lastY = e.y
                    clampScroll(); reportPage(); invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPanning = false
                velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000)
                    val maxX = max(0f, width * userScale - width)
                    val maxY = max(0f, totalDocH * userScale - height + 100f)
                    scroller.fling(
                        scrollX.toInt(), scrollY.toInt(),
                        (-vt.xVelocity).toInt(), (-vt.yVelocity).toInt(),
                        0, maxX.toInt(), 0, maxY.toInt()
                    )
                    vt.recycle()
                }
                velocityTracker = null
                postInvalidateOnAnimation()
            }
        }
        return true
    }
}
