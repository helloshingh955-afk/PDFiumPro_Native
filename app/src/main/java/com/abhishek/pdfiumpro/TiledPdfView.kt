package com.abhishek.pdfiumpro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class TiledPdfView(context: Context) : View(context) {

    var onPageChanged: ((Int, Int) -> Unit)? = null
    var onEditTextSticker: ((StickerItem) -> Unit)? = null
    var onHistoryChanged: (() -> Unit)? = null

    var currentTool = AnnotationStore.TOOL_MOVE
    var inkColor = Color.BLACK
    var hlColor = Color.parseColor("#FFEB3B")
    var penThickness = 2.0f
    var hlThickness = 30f
    var laserDurationMs = 5000L
    var stylusOnlyMode = false

    val rainbowColors = intArrayOf(
        Color.parseColor("#E11D48"), Color.parseColor("#2563EB"),
        Color.parseColor("#16A34A"), Color.parseColor("#D97706"),
        Color.parseColor("#9333EA")
    )
    private var rainbowIdx = 0
    private var rainbowDistPx = 0f
    private val tenCmPx: Float

    private var readingMode = 0 // 0=Normal, 1=Sepia, 2=Dark
    private val sepiaFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
        0.95f, 0.04f, 0f, 0f, 4f,
        0.02f, 0.89f, 0f, 0f, 2f,
        0f, 0.03f, 0.76f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )))
    private val darkFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
        -0.90f, 0f, 0f, 0f, 240f,
        0f, -0.90f, 0f, 0f, 242f,
        0f, 0f, -0.88f, 0f, 248f,
        0f, 0f, 0f, 1f, 0f
    )))

    private val zoomLevels = floatArrayOf(1.0f, 1.5f, 2.25f, 3.5f, 5.0f)
    private val pool = TileCachePool()
    private val pad = 8f
    private val pageGap = 20f

    private val docLifetimeLock = Any()
    @Volatile private var docHandle = 0L
    @Volatile private var openGen = 0
    @Volatile private var pdfPageCount = 0
    @Volatile private var pageCount = 0
    private var docMeta = DocMeta()
    private var currentPdfName = ""
    private var currentAnnoFile: File? = null
    private var currentStkFile: File? = null
    private var pagePtsW = FloatArray(0)
    private var pagePtsH = FloatArray(0)
    private var dispW = FloatArray(0)
    private var dispH = FloatArray(0)
    private var pageTop = FloatArray(0)
    private var totalDocH = 0f
    private var lastLayoutW = 0
    private var pendingJumpPage = 0

    private var userScale = 1.0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var frameId = 0L
    private var lastReportedPage = -1

    @Volatile private var visFirst = 0
    @Volatile private var visLast = 0
    @Volatile private var curLevelIdx = 0
    @Volatile private var destroyed = false
    @Volatile private var hostActive = true
    private var isCapturingCrop = false
    private var dirty = false
    private var scrollDirty = false
    private val appStartMs = System.currentTimeMillis()

    private val pageStrokes = HashMap<Int, ArrayList<Stroke>>()
    private val pageStickers = HashMap<Int, ArrayList<StickerItem>>()
    private val undoStack = ArrayList<UndoOp>()
    private val redoStack = ArrayList<UndoOp>()
    private val failedImages = HashSet<String>()
    private val retiredBitmaps = ArrayList<Pair<Bitmap, Long>>()

    // 3-slot LRU stroke bake pool (max ~15-18MB total)
    private class BakedLayer(val bmp: Bitmap, val strokeCount: Int, var lastFrame: Long)
    private val bakedPages = LinkedHashMap<Int, BakedLayer>(4, 0.75f, true)
    private val maxBakedPages = 3

    private var searchHits: List<SearchHit> = emptyList()
    private var activeSearchIdx = -1

    private var selectedSticker: StickerItem? = null
    private var selectedStickerPage = -1
    private var dragMode = 0
    private var tapMoved = 0f

    private var activeStroke: Stroke? = null
    private var activeStrokePage = -1
    private var activeBeforeSnap: ArrayList<Stroke>? = null
    private var eraserSnap: ArrayList<Stroke>? = null
    private var eraserSnapPage = -1
    private var eraserChanged = false

    private var hoverActive = false
    private var hoverX = 0f
    private var hoverY = 0f

    private var smoothX = 0f
    private var smoothY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTouchMs = 0L
    var tapeWidthMultiplier = 1.0f
    private var lastWidthFactor = 1.0f
    private var isPanning = false
    private var multiTouchLock = false

    private val cropRect = RectF()
    private var hasCropBox = false
    private var cropStartX = 0f
    private var cropStartY = 0f

    private val queueLock = Object()
    private val pendingThumbs = LinkedHashSet<Int>()
    private data class TileJob(val key: TileKey, val fullW: Int, val fullH: Int, val left: Int, val top: Int, val w: Int, val h: Int)
    private val pendingTiles = LinkedHashMap<TileKey, TileJob>()
    private var workerThread: Thread? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val scrollSaveTask = Runnable {
        if (!destroyed && scrollDirty && pageCount > 0) {
            scrollDirty = false
            saveNow(async = true)
        }
    }
    private val maintTask = object : Runnable {
        override fun run() {
            if (destroyed || !hostActive) return
            try {
                if (dirty) saveNow(async = true)
                trimOffscreenStickers()
                flushRetiredBitmaps(2600L)
            } catch (_: Throwable) {}
            if (!destroyed && hostActive) uiHandler.postDelayed(this, 6000L)
        }
    }

    private val scroller = OverScroller(context)
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val old = userScale
            userScale = (userScale * d.scaleFactor).coerceIn(0.5f, 5.0f)
            val ratio = userScale / old
            scrollX = (scrollX + d.focusX) * ratio - d.focusX
            scrollY = (scrollY + d.focusY) * ratio - d.focusY
            clampScroll(); invalidate(); return true
        }
    })
    private var velocityTracker: VelocityTracker? = null

    private var dragLeft = false
    private var leftLastY = 0f
    private var leftThumbY = -1f
    private var dragRight = false
    private var lastScrollMs = 0L
    private var rightThumbY = 120f
    private val hideSbRunnable = Runnable { invalidate() }

    private val bgPaint = Paint().apply { color = Color.parseColor("#1E293B") }
    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val pdfBmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.ROUND
    }
    private val hlLayerPaint = Paint().apply { alpha = 95 }
    private val laserGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val searchHitPaint = Paint().apply { color = Color.argb(95, 250, 204, 21) }
    private val searchActivePaint = Paint().apply { color = Color.argb(145, 249, 115, 22) }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
    private val stickerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val selBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0284C7"); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 24f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val cropDimPaint = Paint().apply { color = Color.argb(120, 0, 0, 0) }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8"); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val leftTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 148, 163, 184) }
    private val leftThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 37, 99, 235) }
    private val leftIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 26f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val sbTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 148, 163, 184) }
    private val sbThumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    private val sbPillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 15, 23, 42) }
    private val sbPillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 32f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY; textSize = 38f; textAlign = Paint.Align.CENTER
    }
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val ovalRect = RectF()
    private val tmpPath = Path()

    init {
        val dm = context.resources.displayMetrics
        tenCmPx = (10f / 2.54f) * (if (dm.xdpi > 50f) dm.xdpi else dm.densityDpi.toFloat())
        startWorker()
        uiHandler.postDelayed(maintTask, 6000L)
    }

    fun openPdfFile(pdfFile: File, annoFile: File): Boolean {
        if (!pdfFile.exists() || pdfFile.length() == 0L) return false
        saveNow(async = false)
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val newHandle = PdfiumBridge.nativeOpenFd(pfd.detachFd())
        if (newHandle == 0L) return false
        val pCount = PdfiumBridge.nativeGetPageCount(newHandle)
        if (pCount <= 0) { PdfiumBridge.nativeClose(newHandle); return false }

        val stkFile = File(annoFile.absolutePath + ".stk")
        val newStrokes = HashMap<Int, ArrayList<Stroke>>()
        val newStickers = HashMap<Int, ArrayList<StickerItem>>()
        val loadedMeta = AnnotationStore.loadStrokesV2(annoFile, newStrokes)
        AnnotationStore.loadStickers(stkFile, newStickers)

        val total = pCount + loadedMeta.extraBlankPages
        val pw = FloatArray(total); val ph = FloatArray(total); val tmp = FloatArray(2)
        for (i in 0 until pCount) {
            if (PdfiumBridge.nativeGetPageSize(newHandle, i, tmp)) { pw[i] = tmp[0]; ph[i] = tmp[1] }
            else { pw[i] = 595f; ph[i] = 842f }
        }
        val bW = if (pCount > 0) pw[pCount - 1] else 595f
        val bH = if (pCount > 0) ph[pCount - 1] else 842f
        for (i in pCount until total) { pw[i] = bW; ph[i] = bH }

        val oldHandle: Long
        synchronized(docLifetimeLock) {
            synchronized(queueLock) {
                openGen++; pendingThumbs.clear(); pendingTiles.clear()
                oldHandle = docHandle
                docHandle = newHandle
                pdfPageCount = pCount
                pageCount = total
                pagePtsW = pw; pagePtsH = ph
            }
            if (oldHandle != 0L) PdfiumBridge.nativeClose(oldHandle)
        }

        docMeta = loadedMeta
        currentPdfName = pdfFile.name
        currentAnnoFile = annoFile; currentStkFile = stkFile
        pageStrokes.clear(); pageStrokes.putAll(newStrokes)
        pageStickers.clear(); pageStickers.putAll(newStickers)
        undoStack.clear(); redoStack.clear(); failedImages.clear()
        searchHits = emptyList(); activeSearchIdx = -1
        clearBakedPages()
        selectedSticker = null; selectedStickerPage = -1
        activeStroke = null; activeStrokePage = -1
        dirty = false; scrollDirty = false

        val savedPage = docMeta.lastPage.coerceIn(1, total)
        pool.invalidateAll()
        userScale = 1.0f; scrollX = 0f; scrollY = 0f
        pendingJumpPage = savedPage; lastLayoutW = 0
        if (width > 0) { recomputeLayout(keepPage = savedPage); pendingJumpPage = 0 }
        lastReportedPage = -1
        onPageChanged?.invoke(savedPage, total)
        onHistoryChanged?.invoke()
        invalidate()
        return true
    }

    fun addBlankPage(style: Int) {
        if (pdfPageCount == 0) return
        val keep = getCurrentPage().coerceAtLeast(1)
        docMeta.extraBlankPages++
        docMeta.blankStyle = style
        val newTotal = pdfPageCount + docMeta.extraBlankPages
        val pw = pagePtsW.copyOf(newTotal); val ph = pagePtsH.copyOf(newTotal)
        pw[newTotal - 1] = pw[pdfPageCount - 1]; ph[newTotal - 1] = ph[pdfPageCount - 1]
        pagePtsW = pw; pagePtsH = ph; pageCount = newTotal
        recomputeLayout(keepPage = keep)
        jumpToPage(newTotal)
        dirty = true; saveNow(async = true)
    }

    fun setReadingMode(mode: Int) {
        readingMode = mode.coerceIn(0, 2)
        bgPaint.color = when (readingMode) { 1 -> Color.parseColor("#292524"); 2 -> Color.parseColor("#09090B"); else -> Color.parseColor("#1E293B") }
        pagePaint.color = when (readingMode) { 1 -> Color.parseColor("#F5EEDC"); 2 -> Color.parseColor("#18181B"); else -> Color.WHITE }
        pdfBmpPaint.colorFilter = when (readingMode) { 1 -> sepiaFilter; 2 -> darkFilter; else -> null }
        invalidate()
    }
    fun getReadingMode(): Int = readingMode

    fun toggleBookmarkCurrentPage(): Boolean {
        val idx = getCurrentPage() - 1; if (idx < 0) return false
        val added = if (docMeta.bookmarks.contains(idx)) { docMeta.bookmarks.remove(idx); false } else { docMeta.bookmarks.add(idx); true }
        dirty = true; saveNow(async = true); return added
    }
    fun isCurrentPageBookmarked(): Boolean = docMeta.bookmarks.contains(getCurrentPage() - 1)
    fun getBookmarks(): List<Int> = docMeta.bookmarks.sorted()

    fun setSearchHits(hits: List<SearchHit>, activeIdx: Int) {
        searchHits = hits; activeSearchIdx = activeIdx; invalidate()
    }

    fun searchPageSafe(pageIdx: Int, query: String, maxHits: Int): List<SearchHit> {
        synchronized(docLifetimeLock) {
            val h = docHandle
            if (h == 0L || pageIdx !in 0 until pdfPageCount) return emptyList()
            val raw = PdfiumBridge.nativeSearchPage(h, pageIdx, query, maxHits) ?: return emptyList()
            return raw.mapNotNull { line ->
                val p = line.split(",")
                if (p.size == 4) {
                    val l = p[0].toFloatOrNull(); val t = p[1].toFloatOrNull()
                    val r = p[2].toFloatOrNull(); val b = p[3].toFloatOrNull()
                    if (l != null && t != null && r != null && b != null) SearchHit(pageIdx, l, t, r, b) else null
                } else null
            }
        }
    }

    fun getOutlineSafe(): List<OutlineItem> {
        synchronized(docLifetimeLock) {
            val h = docHandle; if (h == 0L) return emptyList()
            val raw = PdfiumBridge.nativeGetOutline(h) ?: return emptyList()
            return raw.mapNotNull { line ->
                val i1 = line.indexOf('|'); if (i1 <= 0) return@mapNotNull null
                val i2 = line.indexOf('|', i1 + 1); if (i2 <= i1) return@mapNotNull null
                val d = line.substring(0, i1).toIntOrNull() ?: 0
                val p = line.substring(i1 + 1, i2).toIntOrNull() ?: -1
                val title = line.substring(i2 + 1).trim()
                if (title.isNotEmpty() && p >= 0) OutlineItem(d, p, title) else null
            }
        }
    }

    fun renderPageSafe(pageIdx: Int, fullW: Int, fullH: Int, bmp: Bitmap): Boolean {
        synchronized(docLifetimeLock) {
            val h = docHandle
            if (h == 0L || pageIdx !in 0 until pdfPageCount) return false
            return PdfiumBridge.nativeRenderTile(h, pageIdx, fullW, fullH, 0, 0, fullW, fullH, bmp)
        }
    }

    fun getPagePtsSize(pageIdx: Int): Pair<Float, Float> =
        if (pageIdx in pagePtsW.indices) pagePtsW[pageIdx] to pagePtsH[pageIdx] else 595f to 842f

    fun getPdfPageCount(): Int = pdfPageCount
    fun getExtraBlankPages(): Int = docMeta.extraBlankPages
    fun getCurrentPdfName(): String = currentPdfName
    fun getPageCount(): Int = pageCount

    fun getAnnotatedPageIndices(): List<Int> {
        val set = sortedSetOf<Int>()
        for ((p, l) in pageStrokes) if (l.any { it.tool != AnnotationStore.TOOL_LASER } && p in 0 until pageCount) set.add(p)
        for ((p, l) in pageStickers) if (l.isNotEmpty() && p in 0 until pageCount) set.add(p)
        for (p in pdfPageCount until pageCount) set.add(p)
        return set.toList()
    }

    fun buildExportSnapshots(pages: List<Int>): List<PdfExporter.PageSnapshot> = pages.map { p ->
        val (pw, ph) = getPagePtsSize(p)
        val strokesCopy = pageStrokes[p]?.filter { it.tool != AnnotationStore.TOOL_LASER } ?: emptyList()
        val stickersCopy = pageStickers[p]?.map { it.copyDataOnly() } ?: emptyList()
        PdfExporter.PageSnapshot(p, pw, ph, p >= pdfPageCount, docMeta.blankStyle, strokesCopy, stickersCopy)
    }

    // PART5B_MARKER

    fun getCurrentPage(): Int {
        if (pageCount == 0 || pageTop.isEmpty()) return if (pendingJumpPage > 0) pendingJumpPage else 0
        val centerDocY = (scrollY + height * 0.35f) / userScale.coerceAtLeast(0.1f)
        var lo = 0; var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (pageTop[mid] <= centerDocY) lo = mid else hi = mid - 1
        }
        return (lo + 1).coerceIn(1, pageCount)
    }

    fun jumpToPage(page1Based: Int) {
        if (pageCount == 0 || pageTop.isEmpty()) return
        val idx = (page1Based - 1).coerceIn(0, pageCount - 1)
        scroller.forceFinished(true)
        scrollY = (pageTop[idx] - pad).coerceAtLeast(0f) * userScale
        clampScroll(); reportPage(); invalidate()
    }

    fun saveNow(async: Boolean) {
        val af = currentAnnoFile ?: return; val sf = currentStkFile ?: return
        if (pageCount == 0) return
        docMeta.lastPage = getCurrentPage()
        val annoBytes = AnnotationStore.serializeStrokesV2(docMeta, pageStrokes)
        val stkBytes = AnnotationStore.serializeStickers(pageStickers)
        dirty = false; scrollDirty = false
        if (async) AnnotationStore.saveAsync(af, annoBytes, sf, stkBytes)
        else AnnotationStore.saveSync(af, annoBytes, sf, stkBytes)
    }

    fun markTextEdited() { dirty = true; saveNow(async = true); invalidate() }
    fun clearSelection() { if (selectedSticker != null) { selectedSticker = null; selectedStickerPage = -1; invalidate() } }
    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    private fun pushHistory(op: UndoOp) {
        undoStack.add(op)
        if (undoStack.size > 80) undoStack.removeAt(0)
        redoStack.clear()
        dirty = true
        onHistoryChanged?.invoke()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val op = undoStack.removeAt(undoStack.lastIndex)
        pageStrokes[op.pageIdx] = ArrayList(op.before)
        redoStack.add(op)
        invalidateBakedPage(op.pageIdx)
        dirty = true; onHistoryChanged?.invoke(); invalidate()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val op = redoStack.removeAt(redoStack.lastIndex)
        pageStrokes[op.pageIdx] = ArrayList(op.after)
        undoStack.add(op)
        invalidateBakedPage(op.pageIdx)
        dirty = true; onHistoryChanged?.invoke(); invalidate()
    }

    fun clearCurrentPage() {
        val idx = getCurrentPage() - 1; if (idx < 0) return
        val prev = pageStrokes[idx]
        if (prev != null && prev.isNotEmpty()) {
            pushHistory(UndoOp(idx, ArrayList(prev), ArrayList()))
        }
        pageStrokes.remove(idx); pageStickers.remove(idx)
        invalidateBakedPage(idx)
        if (selectedStickerPage == idx) { selectedSticker = null; selectedStickerPage = -1 }
        dirty = true; saveNow(async = true); invalidate()
    }

    fun clearCrop() { hasCropBox = false; cropRect.setEmpty(); invalidate() }
    fun captureCropBitmap(): Bitmap? {
        if (!hasCropBox || cropRect.width() < 20f || cropRect.height() < 20f) return null
        val prevSel = selectedSticker; val prevMode = readingMode
        selectedSticker = null; isCapturingCrop = true; pdfBmpPaint.colorFilter = null
        val cw = cropRect.width().toInt().coerceIn(1, 2000)
        val ch = cropRect.height().toInt().coerceIn(1, 2000)
        return try {
            val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            val c = Canvas(out); c.drawColor(Color.WHITE)
            c.translate(-cropRect.left, -cropRect.top)
            drawDocument(c, allowAsync = false)
            out
        } catch (_: OutOfMemoryError) {
            pool.invalidateTilesOnly(); clearBakedPages(); System.gc(); null
        } finally {
            selectedSticker = prevSel; isCapturingCrop = false; setReadingMode(prevMode)
        }
    }

    fun addImageSticker(filePath: String) {
        if (pageCount == 0 || dispW.isEmpty()) return
        failedImages.remove(filePath)
        val bmp = decodeSafeBitmap(filePath) ?: return
        val pIdx = (getCurrentPage() - 1).coerceIn(0, pageCount - 1)
        val aspect = bmp.height.toFloat() / bmp.width.coerceAtLeast(1)
        val w = 0.45f
        val h = ((w * dispW[pIdx] * aspect) / dispH[pIdx].coerceAtLeast(1f)).coerceIn(0.10f, 0.65f)
        val item = StickerItem(AnnotationStore.STICKER_IMAGE, 0.25f, 0.25f, w, h, filePath, Color.BLACK, 0.034f, bmp)
        pageStickers.getOrPut(pIdx) { ArrayList() }.add(item)
        selectedSticker = item; selectedStickerPage = pIdx
        dirty = true; saveNow(async = true); invalidate()
    }

    fun addTextSticker(text: String, color: Int) {
        if (pageCount == 0 || text.trim().isEmpty()) return
        val pIdx = (getCurrentPage() - 1).coerceIn(0, pageCount - 1)
        val item = StickerItem(AnnotationStore.STICKER_TEXT, 0.20f, 0.25f, 0.55f, 0.10f, text, color, 0.034f)
        pageStickers.getOrPut(pIdx) { ArrayList() }.add(item)
        selectedSticker = item; selectedStickerPage = pIdx
        dirty = true; saveNow(async = true); invalidate()
    }

    private fun decodeSafeBitmap(path: String): Bitmap? {
        if (path.isEmpty() || failedImages.contains(path)) return null
        return try {
            val f = File(path); if (!f.exists() || f.length() == 0L) { failedImages.add(path); return null }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) { failedImages.add(path); return null }
            var sample = 1
            while (max(opts.outWidth, opts.outHeight) / sample > 1024) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
                .also { if (it == null) failedImages.add(path) }
        } catch (_: OutOfMemoryError) {
            pool.invalidateTilesOnly(); clearBakedPages(); System.gc(); null
        } catch (_: Throwable) { failedImages.add(path); null }
    }

    private fun retireBitmap(b: Bitmap) {
        if (!b.isRecycled) retiredBitmaps.add(b to System.currentTimeMillis())
    }

    private fun invalidateBakedPage(pageIdx: Int) {
        bakedPages.remove(pageIdx)?.let { retireBitmap(it.bmp) }
    }

    private fun clearBakedPages() {
        for (v in bakedPages.values) retireBitmap(v.bmp)
        bakedPages.clear()
    }

    private fun trimOffscreenStickers() {
        for ((p, list) in pageStickers) {
            if (p in (visFirst - 2)..(visLast + 2)) continue
            for (st in list) {
                if (st.type == AnnotationStore.STICKER_IMAGE && st.bitmap != null) {
                    retireBitmap(st.bitmap!!); st.bitmap = null
                }
            }
        }
    }

    private fun flushRetiredBitmaps(minAgeMs: Long) {
        val now = System.currentTimeMillis()
        val it = retiredBitmaps.iterator()
        while (it.hasNext()) {
            val (bmp, atMs) = it.next()
            if (now - atMs >= minAgeMs) {
                if (!bmp.isRecycled) try { bmp.recycle() } catch (_: Throwable) {}
                it.remove()
            }
        }
    }

    fun onHostResume() {
        hostActive = true
        uiHandler.removeCallbacks(maintTask)
        uiHandler.postDelayed(maintTask, 4000L)
    }

    fun onHostPause() {
        hostActive = false
        uiHandler.removeCallbacks(maintTask)
        uiHandler.removeCallbacks(scrollSaveTask)
        saveNow(async = false)
        flushRetiredBitmaps(2000L)
    }

    fun onTrimMemoryCritical() {
        val h = docHandle
        if (h != 0L) Thread { synchronized(docLifetimeLock) { if (docHandle == h) PdfiumBridge.nativeReopenDoc(h) } }.start()
        pool.invalidateTilesOnly(); clearBakedPages(); trimOffscreenStickers(); flushRetiredBitmaps(0L); invalidate()
    }

    fun getHealthReport(): String {
        val rt = Runtime.getRuntime()
        val jUsed = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val jMax = rt.maxMemory() / (1024 * 1024)
        val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
        val reopens = synchronized(docLifetimeLock) { if (docHandle != 0L) PdfiumBridge.nativeGetReopenCount(docHandle) else 0 }
        val upMin = (System.currentTimeMillis() - appStartMs) / 60000L
        return "Engine: PDFium C++ NDK v3.0-pro\nUptime: ${upMin} min\nPage: ${getCurrentPage()} / $pageCount (Blank: ${docMeta.extraBlankPages})\nJava RAM: $jUsed / $jMax MB\nNative RAM: $nativeMb MB\nPool: ${pool.statsText()} | Baked: ${bakedPages.size}/$maxBakedPages\nAuto-Reopens: $reopens"
    }

    fun release() {
        destroyed = true
        uiHandler.removeCallbacks(maintTask); uiHandler.removeCallbacks(scrollSaveTask); removeCallbacks(hideSbRunnable)
        saveNow(async = false)
        synchronized(queueLock) { pendingThumbs.clear(); pendingTiles.clear(); queueLock.notifyAll() }
        try { workerThread?.join(1500) } catch (_: Throwable) {}
        synchronized(docLifetimeLock) {
            val h = docHandle; docHandle = 0L
            if (h != 0L) PdfiumBridge.nativeClose(h)
        }
        clearBakedPages(); pool.releaseAll(); flushRetiredBitmaps(0L)
    }

    private fun recomputeLayout(keepPage: Int) {
        if (width <= 0 || pageCount == 0) return
        val fitW = (width - pad * 2f).coerceAtLeast(100f)
        val dw = FloatArray(pageCount); val dh = FloatArray(pageCount); val top = FloatArray(pageCount)
        var y = pad
        for (i in 0 until pageCount) {
            val aspect = (pagePtsH[i] / pagePtsW[i].coerceAtLeast(1f)).coerceIn(0.25f, 4.0f)
            dw[i] = fitW; dh[i] = fitW * aspect; top[i] = y; y += dh[i] + pageGap
        }
        dispW = dw; dispH = dh; pageTop = top; totalDocH = y; lastLayoutW = width
        if (keepPage in 1..pageCount) { scrollX = 0f; scrollY = (pageTop[keepPage - 1] - pad).coerceAtLeast(0f) * userScale }
        clampScroll()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastLayoutW && pageCount > 0) {
            val keep = if (pendingJumpPage > 0) { val p = pendingJumpPage; pendingJumpPage = 0; p } else getCurrentPage().coerceAtLeast(1)
            pool.invalidateAll(); recomputeLayout(keepPage = keep); reportPage()
        }
    }

    private fun pickLevelIndex(): Int {
        for (i in zoomLevels.indices) if (zoomLevels[i] >= userScale * 0.92f) return i
        return zoomLevels.lastIndex
    }

    private fun clampScroll() {
        scrollX = scrollX.coerceIn(0f, max(0f, width * userScale - width))
        scrollY = scrollY.coerceIn(0f, max(0f, totalDocH * userScale - height + 120f))
    }

    private fun showScrollbar() {
        lastScrollMs = System.currentTimeMillis()
        removeCallbacks(hideSbRunnable); postDelayed(hideSbRunnable, 1900)
    }

    private fun reportPage() {
        showScrollbar()
        val cur = getCurrentPage()
        if (cur != lastReportedPage) {
            lastReportedPage = cur; onPageChanged?.invoke(cur, pageCount)
            scrollDirty = true
            uiHandler.removeCallbacks(scrollSaveTask)
            uiHandler.postDelayed(scrollSaveTask, 4000L)
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollX = scroller.currX.toFloat(); scrollY = scroller.currY.toFloat()
            clampScroll(); reportPage(); postInvalidateOnAnimation()
        }
    }

    private fun pageIndexAtDocY(docY: Float): Int {
        var lo = 0; var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (pageTop[mid] <= docY) lo = mid else hi = mid - 1
        }
        return lo.coerceIn(0, pageCount - 1)
    }

    override fun onDraw(canvas: Canvas) {
        try {
            if (width <= 0 || height <= 0) return
            val hasLaser = drawDocument(canvas, allowAsync = true)

            if (currentTool == AnnotationStore.TOOL_CROP && hasCropBox) {
                canvas.drawRect(0f, 0f, width.toFloat(), cropRect.top, cropDimPaint)
                canvas.drawRect(0f, cropRect.bottom, width.toFloat(), height.toFloat(), cropDimPaint)
                canvas.drawRect(0f, cropRect.top, cropRect.left, cropRect.bottom, cropDimPaint)
                canvas.drawRect(cropRect.right, cropRect.top, width.toFloat(), cropRect.bottom, cropDimPaint)
                canvas.drawRect(cropRect, cropBorderPaint)
            }

            if (hoverActive && currentTool != AnnotationStore.TOOL_MOVE && currentTool != AnnotationStore.TOOL_CROP) {
                val isEr = currentTool == AnnotationStore.TOOL_ERASER || currentTool == AnnotationStore.TOOL_PARTIAL_ERASER
                hoverPaint.color = if (isEr) Color.parseColor("#EF4444") else inkColor
                val r = if (isEr) 24f else max(6f, penThickness * 2.5f)
                canvas.drawCircle(hoverX, hoverY, r, hoverPaint)
            }

            if (pageCount > 0 && currentTool != AnnotationStore.TOOL_CROP) {
                val lTop = 60f; val lBot = max(lTop + 20f, height - 60f)
                if (leftThumbY < lTop || leftThumbY > lBot) leftThumbY = height * 0.5f
                canvas.drawRoundRect(RectF(10f, lTop, 18f, lBot), 6f, 6f, leftTrackPaint)
                val th = if (dragLeft) 116f else 94f; val tw = if (dragLeft) 34f else 26f
                leftThumbPaint.color = if (dragLeft) Color.parseColor("#38BDF8") else Color.argb(220, 37, 99, 235)
                val lRect = RectF(4f, leftThumbY - th / 2f, 4f + tw, leftThumbY + th / 2f)
                canvas.drawRoundRect(lRect, 14f, 14f, leftThumbPaint)
                canvas.drawText("↕", lRect.centerX(), lRect.centerY() + 9f, leftIconPaint)
            }

            if (pageCount > 1 && currentTool != AnnotationStore.TOOL_CROP && (dragRight || System.currentTimeMillis() - lastScrollMs < 1800L)) {
                val topPad = 48f; val botPad = 48f; val trackH = max(1f, height - topPad - botPad)
                val maxY = max(1f, totalDocH * userScale - height + 120f)
                rightThumbY = topPad + (scrollY / maxY).coerceIn(0f, 1f) * trackH
                val tx = width - 18f
                canvas.drawRoundRect(RectF(tx - 4f, topPad, tx + 4f, height - botPad), 6f, 6f, sbTrackPaint)
                val sbH = if (dragRight) 110f else 86f; val sbW = if (dragRight) 24f else 18f
                canvas.drawRoundRect(RectF(width - sbW - 8f, rightThumbY - sbH / 2f, width - 8f, rightThumbY + sbH / 2f), 12f, 12f, sbThumbPaint)
                val txt = "${getCurrentPage()} / $pageCount"
                val pw = sbPillText.measureText(txt) + 42f; val ph = 60f
                val pr = width - sbW - 22f; val pt = (rightThumbY - ph / 2f).coerceIn(16f, height - ph - 16f)
                val pill = RectF(pr - pw, pt, pr, pt + ph)
                canvas.drawRoundRect(pill, 30f, 30f, sbPillBg)
                canvas.drawText(txt, pill.centerX(), pill.centerY() + 11f, sbPillText)
            }
            if (hasLaser) postInvalidateOnAnimation()
        } catch (_: OutOfMemoryError) {
            pool.invalidateTilesOnly(); clearBakedPages(); System.gc()
        } catch (_: Throwable) {}
    }

    private fun drawDocument(canvas: Canvas, allowAsync: Boolean): Boolean {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        if (pageCount == 0 || pageTop.isEmpty()) {
            canvas.drawText("Tap '📚' to Open or Import PDF", width / 2f, height / 2f, hintPaint); return false
        }
        frameId++
        val nowMs = SystemClock.uptimeMillis(); val nowWall = System.currentTimeMillis()
        val safeScale = userScale.coerceAtLeast(0.1f)
        val visDocTop = scrollY / safeScale; val visDocBot = (scrollY + height) / safeScale
        val visDocLeft = scrollX / safeScale; val visDocRight = (scrollX + width) / safeScale
        val first = pageIndexAtDocY(visDocTop)
        var last = first; while (last + 1 < pageCount && pageTop[last + 1] <= visDocBot) last++
        val levelIdx = pickLevelIndex(); val levelScale = zoomLevels[levelIdx]
        visFirst = first; visLast = last; curLevelIdx = levelIdx

        val newThumbs = ArrayList<Int>(); val newTiles = ArrayList<TileJob>()
        var hasLaser = false

        canvas.save(); canvas.translate(-scrollX, -scrollY); canvas.scale(userScale, userScale)
        for (p in first..last) {
            val pTop = pageTop[p]; val pW = dispW[p]; val pH = dispH[p]
            dstRect.set(pad, pTop, pad + pW, pTop + pH)
            canvas.drawRect(dstRect, pagePaint)

            if (p >= pdfPageCount) {
                StrokeRenderer.drawBlankBackground(canvas, docMeta.blankStyle, pad, pTop, pW, pH)
            } else {
                synchronized(pool.lock) {
                    val th = pool.getThumb(p, frameId, nowMs)
                    if (th != null && !th.bitmap.isRecycled) {
                        srcRect.set(0, 0, th.drawW, th.drawH)
                        canvas.drawBitmap(th.bitmap, srcRect, dstRect, pdfBmpPaint)
                    } else if (allowAsync) newThumbs.add(p)

                    val fullW = (pW * levelScale).roundToInt().coerceAtLeast(1)
                    val fullH = (pH * levelScale).roundToInt().coerceAtLeast(1)
                    val pxL = ((visDocLeft - pad) * levelScale).coerceIn(0f, fullW.toFloat())
                    val pxT = ((visDocTop - pTop) * levelScale).coerceIn(0f, fullH.toFloat())
                    val pxR = ((visDocRight - pad) * levelScale).coerceIn(0f, fullW.toFloat())
                    val pxB = ((visDocBot - pTop) * levelScale).coerceIn(0f, fullH.toFloat())
                    if (pxR > pxL && pxB > pxT) {
                        val ts = pool.tileSize
                        val tx0 = floor(pxL / ts).toInt().coerceAtLeast(0); val tx1 = ceil(pxR / ts).toInt() - 1
                        val ty0 = floor(pxT / ts).toInt().coerceAtLeast(0); val ty1 = ceil(pxB / ts).toInt() - 1
                        for (ty in ty0..ty1) for (tx in tx0..tx1) {
                            val tLeft = tx * ts; val tTop = ty * ts
                            val tW = min(ts, fullW - tLeft); val tH = min(ts, fullH - tTop)
                            if (tW <= 0 || tH <= 0) continue
                            val key = TileKey(p, levelIdx, tx, ty)
                            val entry = pool.getTile(key, frameId, nowMs)
                            if (entry != null && !entry.bitmap.isRecycled) {
                                srcRect.set(0, 0, entry.drawW, entry.drawH)
                                dstRect.set(pad + tLeft / levelScale, pTop + tTop / levelScale, pad + (tLeft + entry.drawW) / levelScale, pTop + (tTop + entry.drawH) / levelScale)
                                canvas.drawBitmap(entry.bitmap, srcRect, dstRect, pdfBmpPaint)
                            } else if (allowAsync) newTiles.add(TileJob(key, fullW, fullH, tLeft, tTop, tW, tH))
                        }
                    }
                }
            }

            if (searchHits.isNotEmpty()) {
                for ((idx, hit) in searchHits.withIndex()) {
                    if (hit.pageIdx != p) continue
                    dstRect.set(pad + hit.l * pW, pTop + hit.t * pH, pad + hit.r * pW, pTop + hit.b * pH)
                    canvas.drawRect(dstRect, if (idx == activeSearchIdx) searchActivePaint else searchHitPaint)
                }
            }

            val activeHere = if (activeStrokePage == p) activeStroke else null
            val list = pageStrokes[p]
            if ((list != null && list.isNotEmpty()) || activeHere != null) {
                if (drawStrokesForPage(canvas, p, list, activeHere, pad, pTop, pW, pH, nowWall)) hasLaser = true
            }
            pageStickers[p]?.let { for (st in it) drawSticker(canvas, st, pad, pTop, pW, pH) }
        }
        canvas.restore()

        if (allowAsync && (newThumbs.isNotEmpty() || newTiles.isNotEmpty())) {
            synchronized(queueLock) {
                for (p in newThumbs) pendingThumbs.add(p)
                for (j in newTiles) pendingTiles[j.key] = j
                while (pendingTiles.size > 48) { val fk = pendingTiles.keys.firstOrNull() ?: break; pendingTiles.remove(fk) }
                queueLock.notifyAll()
            }
        }
        return hasLaser
    }

    private fun getOrBakePageLayer(pageIdx: Int, strokes: List<Stroke>, pW: Float, pH: Float): Bitmap? {
        val staticCount = strokes.count { it.tool != AnnotationStore.TOOL_LASER }
        if (staticCount == 0) return null
        val existing = bakedPages[pageIdx]
        if (existing != null && existing.strokeCount == staticCount && !existing.bmp.isRecycled) {
            existing.lastFrame = frameId; return existing.bmp
        }
        existing?.let { retireBitmap(it.bmp); bakedPages.remove(pageIdx) }
        val aspect = pH / pW.coerceAtLeast(1f)
        var bw = min(1024, pW.roundToInt().coerceAtLeast(120))
        var bh = (bw * aspect).roundToInt().coerceAtLeast(120)
        if (bh > 1448) { bh = 1448; bw = (bh / aspect).roundToInt().coerceAtLeast(120) }
        return try {
            while (bakedPages.size >= maxBakedPages) {
                val oldest = bakedPages.entries.firstOrNull() ?: break
                retireBitmap(oldest.value.bmp); bakedPages.remove(oldest.key)
            }
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val hasHL = strokes.any { it.tool == AnnotationStore.TOOL_HIGHLIGHT }
            if (hasHL) {
                val sv = c.saveLayer(0f, 0f, bw.toFloat(), bh.toFloat(), hlLayerPaint)
                try {
                    for (st in strokes) if (st.tool == AnnotationStore.TOOL_HIGHLIGHT) {
                        StrokeRenderer.drawSingleStroke(c, st, 0f, 0f, bw.toFloat(), bh.toFloat(), 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
                    }
                } finally { c.restoreToCount(sv) }
            }
            for (st in strokes) if (st.tool != AnnotationStore.TOOL_HIGHLIGHT && st.tool != AnnotationStore.TOOL_LASER) {
                StrokeRenderer.drawSingleStroke(c, st, 0f, 0f, bw.toFloat(), bh.toFloat(), 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
            }
            bakedPages[pageIdx] = BakedLayer(bmp, staticCount, frameId)
            bmp
        } catch (_: OutOfMemoryError) { clearBakedPages(); null }
    }

    private fun drawStrokesForPage(canvas: Canvas, pIdx: Int, strokes: ArrayList<Stroke>?, activeHere: Stroke?, left: Float, top: Float, pW: Float, pH: Float, now: Long): Boolean {
        var hasLaser = false
        val totalPts = strokes?.sumOf { it.xs.size } ?: 0
        val useBake = false
        if (useBake) {
            val baked = getOrBakePageLayer(pIdx, strokes!!, pW, pH)
            if (baked != null && !baked.isRecycled) {
                dstRect.set(left, top, left + pW, top + pH)
                canvas.drawBitmap(baked, null, dstRect, bmpPaint)
            }
        } else {
            val hasHL = (activeHere?.tool == AnnotationStore.TOOL_HIGHLIGHT) || (strokes?.any { it.tool == AnnotationStore.TOOL_HIGHLIGHT } == true)
            if (hasHL) {
                val s = userScale.coerceAtLeast(0.1f)
                val lL = max(left, scrollX / s); val lT = max(top, scrollY / s)
                val lR = min(left + pW, (scrollX + width) / s); val lB = min(top + pH, (scrollY + height) / s)
                if (lR > lL && lB > lT) {
                    val sv = canvas.saveLayer(lL, lT, lR, lB, hlLayerPaint)
                    try {
                        strokes?.forEach { if (it.tool == AnnotationStore.TOOL_HIGHLIGHT) StrokeRenderer.drawSingleStroke(canvas, it, left, top, pW, pH, 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect) }
                        if (activeHere?.tool == AnnotationStore.TOOL_HIGHLIGHT) StrokeRenderer.drawSingleStroke(canvas, activeHere, left, top, pW, pH, 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
                    } finally { canvas.restoreToCount(sv) }
                }
            }
            strokes?.forEach { if (it.tool != AnnotationStore.TOOL_HIGHLIGHT && it.tool != AnnotationStore.TOOL_LASER) StrokeRenderer.drawSingleStroke(canvas, it, left, top, pW, pH, 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect) }
        }

        if (strokes != null) {
            val it = strokes.iterator()
            while (it.hasNext()) {
                val st = it.next(); if (st.tool != AnnotationStore.TOOL_LASER) continue
                val age = now - st.createdAt
                if (age >= st.durationMs) { it.remove(); continue }
                val alpha = (255 * (1f - age.toFloat() / max(1L, st.durationMs))).toInt().coerceIn(0, 255)
                StrokeRenderer.drawSingleStroke(canvas, st, left, top, pW, pH, alpha, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
                hasLaser = true
            }
        }
        if (activeHere != null && !(activeHere.tool == AnnotationStore.TOOL_HIGHLIGHT && !useBake)) {
            if (activeHere.tool == AnnotationStore.TOOL_HIGHLIGHT) {
                val sv = canvas.saveLayer(left, top, left + pW, top + pH, hlLayerPaint)
                try { StrokeRenderer.drawSingleStroke(canvas, activeHere, left, top, pW, pH, 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect) } finally { canvas.restoreToCount(sv) }
            } else {
                StrokeRenderer.drawSingleStroke(canvas, activeHere, left, top, pW, pH, 255, inkPaint, hlPaint, laserGlowPaint, tmpPath, ovalRect)
            }
            if (activeHere.tool == AnnotationStore.TOOL_LASER) hasLaser = true
        }
        return hasLaser
    }

    private fun stickerRect(st: StickerItem, left: Float, top: Float, pW: Float, pH: Float): RectF {
        val l = left + st.x * pW; val t = top + st.y * pH
        return RectF(l, t, l + max(50f, st.w * pW), t + max(30f, st.h * pH))
    }

    private fun drawSticker(canvas: Canvas, st: StickerItem, left: Float, top: Float, pW: Float, pH: Float) {
        val r = stickerRect(st, left, top, pW, pH)
        if (st.type == AnnotationStore.STICKER_IMAGE) {
            if (st.bitmap == null || st.bitmap!!.isRecycled) st.bitmap = decodeSafeBitmap(st.data)
            st.bitmap?.let { if (!it.isRecycled) canvas.drawBitmap(it, null, r, bmpPaint) }
        } else if (st.data.isNotEmpty()) {
            val pd = 6f; val tSize = max(10f, st.textSizeNorm * pW); val innerW = max(40, (r.width() - pd * 2f).toInt())
            if (st.cachedLayout == null || st.cachedText != st.data || st.cachedInnerW != innerW || abs(st.cachedTextSize - tSize) > 0.5f || st.cachedColor != st.color) {
                stickerTextPaint.color = st.color; stickerTextPaint.textSize = tSize
                st.cachedLayout = StaticLayout.Builder.obtain(st.data, 0, st.data.length, stickerTextPaint, innerW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
                st.cachedText = st.data; st.cachedInnerW = innerW; st.cachedTextSize = tSize; st.cachedColor = st.color
            }
            val sl = st.cachedLayout!!; r.bottom = r.top + max(24f, sl.height + pd * 2f); st.h = r.height() / max(1f, pH)
            canvas.save(); canvas.translate(r.left + pd, r.top + pd); sl.draw(canvas); canvas.restore()
        }
        if (!isCapturingCrop && currentTool != AnnotationStore.TOOL_CROP && st === selectedSticker) {
            val inv = 1f / max(0.5f, userScale); val hr = 22f * inv
            selBorderPaint.strokeWidth = 3.5f * inv; canvas.drawRect(r, selBorderPaint)
            handleTextPaint.textSize = 24f * inv
            handlePaint.color = Color.parseColor("#DC2626"); canvas.drawCircle(r.right, r.top, hr, handlePaint); canvas.drawText("✕", r.right, r.top + 8f * inv, handleTextPaint)
            if (st.type == AnnotationStore.STICKER_TEXT) { handlePaint.color = Color.parseColor("#2563EB"); canvas.drawCircle(r.left, r.top, hr, handlePaint); canvas.drawText("✎", r.left, r.top + 8f * inv, handleTextPaint) }
            handlePaint.color = Color.parseColor("#0284C7"); canvas.drawCircle(r.right, r.centerY(), hr * 0.85f, handlePaint); canvas.drawText("↔", r.right, r.centerY() + 8f * inv, handleTextPaint)
            handlePaint.color = Color.parseColor("#16A34A"); canvas.drawCircle(r.centerX(), r.bottom, hr * 0.85f, handlePaint); canvas.drawText("↕", r.centerX(), r.bottom + 8f * inv, handleTextPaint)
            handlePaint.color = Color.parseColor("#D97706"); canvas.drawCircle(r.right, r.bottom, hr * 0.9f, handlePaint); canvas.drawText("⤡", r.right, r.bottom + 8f * inv, handleTextPaint)
        }
    }

    private fun startWorker() {
        workerThread = Thread({
            while (!destroyed) {
                var thumbPage: Int? = null; var tileJob: TileJob? = null; var myGen = 0
                synchronized(queueLock) {
                    while (!destroyed && pendingThumbs.isEmpty() && pendingTiles.isEmpty()) { try { queueLock.wait() } catch (_: InterruptedException) {} }
                    if (destroyed) return@Thread
                    myGen = openGen
                    val f = visFirst; val l = visLast; val lvl = curLevelIdx
                    val thIt = pendingThumbs.iterator()
                    while (thIt.hasNext()) { val c = thIt.next(); thIt.remove(); if (c in (f - 1)..(l + 1) && c < pdfPageCount && !pool.hasThumb(c)) { thumbPage = c; break } }
                    if (thumbPage == null) {
                        val tIt = pendingTiles.entries.iterator()
                        while (tIt.hasNext()) { val j = tIt.next().value; tIt.remove(); if (j.key.page in f..l && j.key.page < pdfPageCount && j.key.level == lvl && !pool.hasTile(j.key)) { tileJob = j; break } }
                    }
                }
                if (myGen != openGen) continue
                if (thumbPage != null) {
                    val p = thumbPage!!
                    if (p in 0 until pdfPageCount) {
                        val aspect = (pagePtsH[p] / pagePtsW[p].coerceAtLeast(1f)).coerceIn(0.25f, 4.0f)
                        var tw = pool.thumbW; var th = (tw * aspect).roundToInt().coerceAtLeast(1)
                        if (th > pool.thumbH) { th = pool.thumbH; tw = (th / aspect).roundToInt().coerceAtLeast(1) }
                        val bmp = pool.borrowThumbBitmap(frameId, visFirst, visLast) ?: continue
                        val ok = synchronized(docLifetimeLock) { if (docHandle != 0L && myGen == openGen) PdfiumBridge.nativeRenderTile(docHandle, p, tw, th, 0, 0, tw, th, bmp) else false }
                        if (ok && myGen == openGen) { pool.commitThumb(p, bmp, tw, th, frameId); postInvalidate() } else pool.returnThumbBitmap(bmp)
                    }
                } else if (tileJob != null) {
                    val j = tileJob!!
                    val bmp = pool.borrowTileBitmap(frameId, visFirst, visLast) ?: continue
                    val ok = synchronized(docLifetimeLock) { if (docHandle != 0L && myGen == openGen) PdfiumBridge.nativeRenderTile(docHandle, j.key.page, j.fullW, j.fullH, j.left, j.top, j.w, j.h, bmp) else false }
                    if (ok && myGen == openGen && j.key.level == curLevelIdx) { pool.commitTile(j.key, bmp, j.w, j.h, frameId); postInvalidate() } else pool.returnTileBitmap(bmp)
                }
            }
        }, "pdfium-tile-worker").apply { start() }
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> { hoverActive = true; hoverX = event.x; hoverY = event.y; invalidate(); return true }
                MotionEvent.ACTION_HOVER_EXIT -> { hoverActive = false; invalidate(); return true }
            }
        }
        return super.onHoverEvent(event)
    }

    private fun hitCircle(x: Float, y: Float, cx: Float, cy: Float, r: Float): Boolean = (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r

    private fun segDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1; val dy = y2 - y1; val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-8f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }

    private fun isShapeHit(st: Stroke, nx: Float, ny: Float, aspect: Float, r: Float): Boolean {
        if (st.xs.size < 2) return false
        val x0 = st.xs[0]; val y0 = st.ys[0] * aspect; val x1 = st.xs.last(); val y1 = st.ys.last() * aspect
        val py = ny * aspect
        return when (st.tool) {
            AnnotationStore.TOOL_LINE, AnnotationStore.TOOL_ARROW -> segDist(nx, py, x0, y0, x1, y1) <= r
            AnnotationStore.TOOL_RECT -> segDist(nx, py, x0, y0, x1, y0) <= r || segDist(nx, py, x1, y0, x1, y1) <= r || segDist(nx, py, x1, y1, x0, y1) <= r || segDist(nx, py, x0, y1, x0, y0) <= r
            AnnotationStore.TOOL_CIRCLE -> {
                val cx = (x0 + x1) * 0.5f; val cy = (y0 + y1) * 0.5f
                val rx = abs(x1 - x0) * 0.5f; val ry = abs(y1 - y0) * 0.5f
                if (rx < 0.01f || ry < 0.01f) segDist(nx, py, x0, y0, x1, y1) <= r
                else abs(hypot((nx - cx) / rx, (py - cy) / ry) - 1f) <= r / min(rx, ry)
            }
            else -> false
        }
    }

    private fun eraseAt(pIdx: Int, nx: Float, ny: Float, partial: Boolean) {
        val list = pageStrokes[pIdx] ?: return
        val aspect = dispH[pIdx] / dispW[pIdx].coerceAtLeast(1f)
        val rNorm = 0.026f; val rSq = rNorm * rNorm
        val next = ArrayList<Stroke>(list.size); var changed = false
        for (st in list) {
            if (st.tool == AnnotationStore.TOOL_LASER) { next.add(st); continue }
            if (AnnotationStore.isShapeTool(st.tool)) {
                if (isShapeHit(st, nx, ny, aspect, rNorm)) changed = true else next.add(st)
                continue
            }
            var hit = false
            for (i in st.xs.indices) {
                val dx = st.xs[i] - nx; val dy = (st.ys[i] - ny) * aspect
                if (dx * dx + dy * dy <= rSq) { hit = true; break }
            }
            if (!hit) { next.add(st); continue }
            changed = true
            if (!partial) continue
            var chunk: Stroke? = null
            for (i in st.xs.indices) {
                val dx = st.xs[i] - nx; val dy = (st.ys[i] - ny) * aspect
                if (dx * dx + dy * dy > rSq) {
                    if (chunk == null) chunk = Stroke(st.tool, st.color, st.widthNorm)
                    chunk.xs.add(st.xs[i]); chunk.ys.add(st.ys[i])
                    chunk.ws.add(if (i < st.ws.size) st.ws[i] else 1f)
                    if (st.tool == AnnotationStore.TOOL_RAINBOW && i < st.segColors.size) chunk.segColors.add(st.segColors[i])
                } else if (chunk != null) {
                    if (chunk.xs.size >= 2) next.add(chunk)
                    chunk = null
                }
            }
            if (chunk != null && chunk.xs.size >= 2) next.add(chunk)
        }
        if (changed) {
            pageStrokes[pIdx] = next; eraserChanged = true; invalidateBakedPage(pIdx); dirty = true; invalidate()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean = try { onTouchSafe(e) } catch (_: Throwable) { true }

    private fun onTouchSafe(e: MotionEvent): Boolean {
        if (e.pointerCount <= 0) return true
        hoverActive = false
        scaleDetector.onTouchEvent(e)
        val action = e.actionMasked

        if (e.pointerCount >= 2) {
            activeStroke = null; activeStrokePage = -1; dragMode = 0; dragLeft = false; dragRight = false
            multiTouchLock = true; isPanning = true
            if (action == MotionEvent.ACTION_POINTER_DOWN) { lastX = (e.getX(0) + e.getX(1)) * 0.5f; lastY = (e.getY(0) + e.getY(1)) * 0.5f }
            else if (action == MotionEvent.ACTION_MOVE && !scaleDetector.isInProgress) {
                val cx = (e.getX(0) + e.getX(1)) * 0.5f; val cy = (e.getY(0) + e.getY(1)) * 0.5f
                scrollX -= (cx - lastX); scrollY -= (cy - lastY); lastX = cx; lastY = cy; clampScroll(); reportPage(); invalidate()
            }
            return true
        }
        if (multiTouchLock) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) { multiTouchLock = false; isPanning = false }
            return true
        }

        val sel = selectedSticker
        if (sel != null && selectedStickerPage in 0 until pageCount && pageTop.isNotEmpty() && currentTool != AnnotationStore.TOOL_CROP) {
            val docX = (scrollX + e.x) / userScale; val docY = (scrollY + e.y) / userScale
            val pW = dispW[selectedStickerPage]; val pH = dispH[selectedStickerPage]
            val r = stickerRect(sel, pad, pageTop[selectedStickerPage], pW, pH); val hitR = 44f / max(0.5f, userScale)
            if (action == MotionEvent.ACTION_DOWN) {
                when {
                    hitCircle(docX, docY, r.right, r.top, hitR) -> { pageStickers[selectedStickerPage]?.remove(sel); selectedSticker = null; selectedStickerPage = -1; dirty = true; saveNow(async = true); invalidate(); return true }
                    sel.type == AnnotationStore.STICKER_TEXT && hitCircle(docX, docY, r.left, r.top, hitR) -> { onEditTextSticker?.invoke(sel); return true }
                    hitCircle(docX, docY, r.right, r.bottom, hitR) -> { dragMode = 4; lastX = docX; lastY = docY; return true }
                    hitCircle(docX, docY, r.right, r.centerY(), hitR) -> { dragMode = 2; lastX = docX; lastY = docY; return true }
                    hitCircle(docX, docY, r.centerX(), r.bottom, hitR) -> { dragMode = 3; lastX = docX; lastY = docY; return true }
                    r.contains(docX, docY) -> { dragMode = 1; lastX = docX; lastY = docY; return true }
                    else -> { selectedSticker = null; selectedStickerPage = -1; dragMode = 0; invalidate() }
                }
            } else if (action == MotionEvent.ACTION_MOVE && dragMode != 0) {
                val dx = (docX - lastX) / pW; val dy = (docY - lastY) / pH
                when (dragMode) {
                    1 -> { sel.x += dx; sel.y += dy }
                    2 -> sel.w = max(0.08f, sel.w + dx)
                    3 -> { val nh = max(0.04f, sel.h + dy); sel.h = nh; if (sel.type == AnnotationStore.STICKER_TEXT) sel.cachedLayout = null }
                    4 -> { val ow = max(0.08f, sel.w); val nw = max(0.08f, sel.w + dx); if (sel.type == AnnotationStore.STICKER_TEXT) sel.textSizeNorm = (sel.textSizeNorm * (nw / ow)).coerceIn(0.010f, 0.14f); sel.w = nw; sel.h = max(0.02f, sel.h + dy) }
                }
                lastX = docX; lastY = docY; dirty = true; invalidate(); return true
            } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && dragMode != 0) {
                dragMode = 0; saveNow(async = true); return true
            }
        }

        if (dragLeft) {
            if (action == MotionEvent.ACTION_MOVE) {
                val dy = e.y - leftLastY; leftLastY = e.y; leftThumbY = e.y.coerceIn(70f, max(70f, height - 70f))
                val avgH = if (pageCount > 0) totalDocH / pageCount else height.toFloat()
                scroller.forceFinished(true); scrollY += dy * ((1.5f * avgH * userScale) / max(400f, height.toFloat()))
                clampScroll(); reportPage(); invalidate()
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) { dragLeft = false; leftThumbY = height * 0.5f; invalidate() }
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && pageCount > 0 && currentTool != AnnotationStore.TOOL_CROP && e.x <= 68f) {
            dragLeft = true; leftLastY = e.y; leftThumbY = e.y.coerceIn(70f, max(70f, height - 70f)); scroller.forceFinished(true); invalidate(); return true
        }
        if (dragRight) {
            if (action == MotionEvent.ACTION_MOVE) {
                scroller.forceFinished(true); scrollY = ((e.y - 48f) / max(1f, height - 96f)).coerceIn(0f, 1f) * max(1f, totalDocH * userScale - height + 120f)
                clampScroll(); reportPage(); invalidate()
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) { dragRight = false; showScrollbar(); invalidate() }
            return true
        }
        if (action == MotionEvent.ACTION_DOWN && pageCount > 1 && currentTool != AnnotationStore.TOOL_CROP) {
            val nearThumb = (System.currentTimeMillis() - lastScrollMs < 1800L) && e.x >= width - 95f && abs(e.y - rightThumbY) <= 95f
            if (nearThumb || (currentTool == AnnotationStore.TOOL_MOVE && e.x >= width - 55f)) {
                dragRight = true; scroller.forceFinished(true)
                scrollY = ((e.y - 48f) / max(1f, height - 96f)).coerceIn(0f, 1f) * max(1f, totalDocH * userScale - height + 120f)
                clampScroll(); reportPage(); invalidate(); return true
            }
        }

        if (currentTool == AnnotationStore.TOOL_CROP) {
            if (action == MotionEvent.ACTION_DOWN) { cropStartX = e.x; cropStartY = e.y; cropRect.set(cropStartX, cropStartY, cropStartX, cropStartY); hasCropBox = true; invalidate() }
            else if (action == MotionEvent.ACTION_MOVE) { cropRect.set(min(cropStartX, e.x), min(cropStartY, e.y), max(cropStartX, e.x), max(cropStartY, e.y)); invalidate() }
            return true
        }

        val isStylus = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
        if (stylusOnlyMode && !isStylus && pageCount > 0 && pageTop.isNotEmpty()) {
            val docX = (scrollX + e.x) / userScale; val docY = (scrollY + e.y) / userScale
            val pIdx = pageIndexAtDocY(docY); val pW = dispW[pIdx]; val pH = dispH[pIdx]
            val nx = (docX - pad) / pW; val ny = (docY - pageTop[pIdx]) / pH
            if (action == MotionEvent.ACTION_DOWN) {
                eraserSnapPage = pIdx; eraserSnap = ArrayList(pageStrokes[pIdx] ?: emptyList()); eraserChanged = false
                eraseAt(pIdx, nx, ny, false)
            } else if (action == MotionEvent.ACTION_MOVE) {
                eraseAt(pIdx, nx, ny, false)
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (eraserChanged && eraserSnapPage >= 0 && eraserSnap != null) {
                    pushHistory(UndoOp(eraserSnapPage, eraserSnap!!, ArrayList(pageStrokes[eraserSnapPage] ?: emptyList())))
                }
                eraserSnap = null; eraserSnapPage = -1; eraserChanged = false
            }
            return true
        }
        if (currentTool == AnnotationStore.TOOL_MOVE) {
            if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
            velocityTracker?.addMovement(e)
            when (action) {
                MotionEvent.ACTION_DOWN -> { scroller.forceFinished(true); lastX = e.x; lastY = e.y; tapMoved = 0f; isPanning = true }
                MotionEvent.ACTION_MOVE -> if (isPanning) {
                    val dx = e.x - lastX; val dy = e.y - lastY; tapMoved += hypot(dx, dy)
                    scrollX -= dx; scrollY -= dy; lastX = e.x; lastY = e.y; clampScroll(); reportPage(); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isPanning = false
                    if (action == MotionEvent.ACTION_UP && tapMoved < 16f && pageCount > 0 && pageTop.isNotEmpty()) {
                        val docX = (scrollX + e.x) / userScale; val docY = (scrollY + e.y) / userScale
                        val pIdx = pageIndexAtDocY(docY)
                        pageStickers[pIdx]?.let { list ->
                            for (i in list.indices.reversed()) {
                                val st = list[i]
                                if (stickerRect(st, pad, pageTop[pIdx], dispW[pIdx], dispH[pIdx]).contains(docX, docY)) {
                                    selectedSticker = st; selectedStickerPage = pIdx; invalidate()
                                    velocityTracker?.recycle(); velocityTracker = null; return true
                                }
                            }
                        }
                    }
                    velocityTracker?.let { vt ->
                        vt.computeCurrentVelocity(1000)
                        scroller.fling(scrollX.toInt(), scrollY.toInt(), (-vt.xVelocity).toInt(), (-vt.yVelocity).toInt(), 0, max(0f, width * userScale - width).toInt(), 0, max(0f, totalDocH * userScale - height + 120f).toInt())
                        vt.recycle()
                    }
                    velocityTracker = null; postInvalidateOnAnimation()
                }
            }
            return true
        }

        if (pageCount == 0 || pageTop.isEmpty()) return true
        if (action == MotionEvent.ACTION_DOWN) { smoothX = e.x; smoothY = e.y }
        else { smoothX = smoothX * 0.45f + e.x * 0.55f; smoothY = smoothY * 0.45f + e.y * 0.55f }
        val docX = (scrollX + smoothX) / userScale; val docY = (scrollY + smoothY) / userScale
        val pIdx = pageIndexAtDocY(docY); val pW = dispW[pIdx]; val pH = dispH[pIdx]
        val nx = (docX - pad) / pW; val ny = (docY - pageTop[pIdx]) / pH

        if (currentTool == AnnotationStore.TOOL_ERASER || currentTool == AnnotationStore.TOOL_PARTIAL_ERASER) {
            val partial = currentTool == AnnotationStore.TOOL_PARTIAL_ERASER
            if (action == MotionEvent.ACTION_DOWN) {
                eraserSnapPage = pIdx; eraserSnap = ArrayList(pageStrokes[pIdx] ?: emptyList()); eraserChanged = false
                eraseAt(pIdx, nx, ny, partial)
            } else if (action == MotionEvent.ACTION_MOVE) {
                eraseAt(pIdx, nx, ny, partial)
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (eraserChanged && eraserSnapPage >= 0 && eraserSnap != null) {
                    pushHistory(UndoOp(eraserSnapPage, eraserSnap!!, ArrayList(pageStrokes[eraserSnapPage] ?: emptyList())))
                }
                eraserSnap = null; eraserSnapPage = -1; eraserChanged = false
            }
            return true
        }

        val nowMs = SystemClock.uptimeMillis()
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val st = Stroke(
                    tool = currentTool,
                    color = if (currentTool == AnnotationStore.TOOL_HIGHLIGHT) hlColor else inkColor,
                    widthNorm = if (currentTool == AnnotationStore.TOOL_HIGHLIGHT) (hlThickness / pW) else ((penThickness * 2.2f) / pW),
                    createdAt = System.currentTimeMillis(), durationMs = laserDurationMs
                )
                val pr = e.pressure
                lastWidthFactor = if (isStylus && pr in 0.05f..0.98f) (0.35f + pr * 1.45f).coerceIn(0.45f, 1.8f) else 0.95f
                st.xs.add(nx); st.ys.add(ny); st.ws.add(lastWidthFactor * tapeWidthMultiplier)
                if (currentTool == AnnotationStore.TOOL_RAINBOW) st.segColors.add(rainbowColors[rainbowIdx])
                if (AnnotationStore.isShapeTool(currentTool)) { st.xs.add(nx); st.ys.add(ny); st.ws.add(1f) }
                activeBeforeSnap = if (currentTool != AnnotationStore.TOOL_LASER) ArrayList(pageStrokes[pIdx] ?: emptyList()) else null
                activeStroke = st; activeStrokePage = pIdx; lastX = smoothX; lastY = smoothY; lastTouchMs = nowMs; invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val st = activeStroke
                if (st != null && activeStrokePage == pIdx) {
                    if (AnnotationStore.isShapeTool(st.tool)) {
                        st.xs[1] = nx; st.ys[1] = ny; invalidate()
                    } else {
                        val dist = hypot(smoothX - lastX, smoothY - lastY)
                        if (dist >= 3.2f && st.xs.size < 4000) {
                            val pr = e.pressure
                            val targetW = if (isStylus && pr in 0.05f..0.98f) (0.35f + pr * 1.45f).coerceIn(0.45f, 1.8f)
                            else (1.35f - (dist / max(1L, nowMs - lastTouchMs)) * 0.28f).coerceIn(0.50f, 1.35f)
                            lastWidthFactor = lastWidthFactor * 0.72f + targetW * 0.28f
                            st.xs.add(nx); st.ys.add(ny); st.ws.add(lastWidthFactor * tapeWidthMultiplier)
                            if (currentTool == AnnotationStore.TOOL_RAINBOW) {
                                rainbowDistPx += dist
                                if (rainbowDistPx >= tenCmPx) { rainbowDistPx -= tenCmPx; rainbowIdx = (rainbowIdx + 1) % rainbowColors.size }
                                st.segColors.add(rainbowColors[rainbowIdx])
                            }
                            lastX = smoothX; lastY = smoothY; lastTouchMs = nowMs; invalidate()
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val st = activeStroke
                if (st != null && activeStrokePage >= 0) {
                    val targetPage = activeStrokePage
                    pageStrokes.getOrPut(targetPage) { ArrayList() }.add(st)
                    if (st.tool != AnnotationStore.TOOL_LASER && activeBeforeSnap != null) {
                        pushHistory(UndoOp(targetPage, activeBeforeSnap!!, ArrayList(pageStrokes[targetPage] ?: emptyList())))
                    }
                    activeBeforeSnap = null; activeStroke = null; activeStrokePage = -1; invalidate()
                }
            }
        }
        return true
    }

    fun trimCache() {
        try {
            invalidate()
        } catch (_: Throwable) {}
    }
}
