

package com.abhishek.pdfiumpro

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {

    private lateinit var pdfView: TiledPdfView
    private lateinit var row1Scroll: HorizontalScrollView
    private lateinit var row1: LinearLayout
    private lateinit var row2: LinearLayout
    private lateinit var cropBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var spacer: View

    private lateinit var libBtn: ImageButton
    private lateinit var cropBtn: ImageButton
    private lateinit var stylusBtn: ImageButton
    private lateinit var undoBtn: ImageButton
    private lateinit var redoBtn: ImageButton
    private lateinit var moreBtn: ImageButton
    private lateinit var moveBtn: ImageButton
    private lateinit var inkBtn: ImageButton
    private lateinit var hlBtn: ImageButton
    private lateinit var rbBtn: ImageButton
    private lateinit var laserBtn: ImageButton
    private lateinit var shapeBtn: ImageButton
    private lateinit var tapeBtn: ImageButton
    private lateinit var imgBtn: ImageButton
    private lateinit var txtBtn: ImageButton
    private lateinit var erBtn: ImageButton
    private lateinit var clearBtn: ImageButton
    private lateinit var findBtn: ImageButton
    private lateinit var bmBtn: ImageButton
    private lateinit var exportBtn: ImageButton
    private lateinit var pageBtn: TextView
    private lateinit var searchStatus: TextView

    private val colorDots = ArrayList<View>()
    private val allIconBtns = ArrayList<ImageButton>()
    private val toolBtns = ArrayList<ImageButton>()
    private lateinit var libraryDir: File
    private lateinit var stickerDir: File
    private lateinit var crashFile: File
    private lateinit var prefs: SharedPreferences

    // A & B: 3 independent pen slots (color + size + wetness)
    private val slotColors = IntArray(3)
    private val slotSizes = FloatArray(3)
    private val slotWetness = IntArray(3) // 10..100 %
    private var activeSlotIdx = 0

    private var activeEraserTool = AnnotationStore.TOOL_ERASER
    private var lastShapeTool = AnnotationStore.TOOL_LINE
    private var searchHits: List<SearchHit> = emptyList()
    private var activeSearchIdx = -1
    private var activeSearchCancel: AtomicBoolean? = null
    private var activeExportCancel: AtomicBoolean? = null
    private var activeThumbCancel: AtomicBoolean? = null
    private var pendingExportPages: List<Int>? = null
    private var pendingBackupIncludePdfs = false

    // Image vs PDF mode tracking (for Export prompt)
    private var currentIsImageDoc = false
    private val tapeConfig = MainActivityUiExtensions.SlotConfig(
        color = Color.parseColor("#E9DEC3"),
        size = 24f,
        wetness = 1.0f
    )
    private val uiHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("pdfium_prefs", MODE_PRIVATE)
        crashFile = File(filesDir, "last_crash.txt")
        installCrashLogger()
        requestWindowFeature(Window.FEATURE_NO_TITLE)

        // Load saved A/B slot settings individually
        val defaultColors = intArrayOf(Color.BLACK, Color.parseColor("#1D4ED8"), Color.parseColor("#DC2626"))
        for (i in 0 until 3) {
            slotColors[i] = prefs.getInt("qcol_$i", defaultColors[i])
            slotSizes[i] = prefs.getFloat("qsize_$i", 2.0f)
            slotWetness[i] = prefs.getInt("qwet_$i", 100)
        }

        libraryDir = File(filesDir, "library").apply { if (!exists()) mkdirs() }
        stickerDir = File(libraryDir, "stickers").apply { if (!exists()) mkdirs() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        row1Scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#0F172A"))
        }
        row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        libBtn = makeVecBtn("library", "#2563EB") { showLibraryDialog() }
        pageBtn = TextView(this).apply {
            text = "0 / 0"
            setTextColor(Color.WHITE)
            setOnClickListener { showJumpDialog() }
        }
        spacer = View(this)

        laserBtn = makeVecToolBtn("laser") {
            pdfView.clearSelection()
            if (pdfView.currentTool == AnnotationStore.TOOL_LASER) showLaserTimerDialog()
            else {
                pdfView.currentTool = AnnotationStore.TOOL_LASER
                cropBar.visibility = View.GONE
                highlightTool(laserBtn)
            }
        }
        cropBtn = makeVecBtn("crop", "#0284C7") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_CROP
            pdfView.clearCrop()
            cropBar.visibility = View.VISIBLE
            highlightTool(null)
        }
        stylusBtn = makeVecBtn("stylus", "#334155") {
            pdfView.stylusOnlyMode = !pdfView.stylusOnlyMode
            setRoundedBg(stylusBtn, if (pdfView.stylusOnlyMode) "#16A34A" else "#334155")
            Toast.makeText(
                this,
                if (pdfView.stylusOnlyMode) "Stylus ON: Finger=Eraser, 2-Finger=Move" else "Stylus mode OFF",
                Toast.LENGTH_SHORT
            ).show()
        }
        clearBtn = makeVecBtn("trash", "#991B1B") {
            if (pdfView.getPageCount() == 0) return@makeVecBtn
            AlertDialog.Builder(this)
                .setTitle("Current page clear karein?")
                .setMessage("Page ${pdfView.getCurrentPage()} ke saare strokes aur stickers hat jayenge.")
                .setPositiveButton("Clear") { _, _ ->
                    pdfView.clearCurrentPage()
                    updateHistoryButtons()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        undoBtn = makeVecBtn("undo", "#334155") {
            pdfView.undo()
            updateHistoryButtons()
        }
        redoBtn = makeVecBtn("redo", "#334155") {
            pdfView.redo()
            updateHistoryButtons()
        }
        moreBtn = makeVecBtn("more", "#475569") { showMoreMenuDialog() }

        row1Scroll.addView(row1)
        root.addView(row1Scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val hsv = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#1E293B"))
        }
        row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        moveBtn = makeVecToolBtn("move") {
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            cropBar.visibility = View.GONE
            highlightTool(moveBtn)
        }
        inkBtn = makeVecToolBtn("pen") {
            pdfView.clearSelection()
            applySlot(activeSlotIdx)
            pdfView.currentTool = AnnotationStore.TOOL_INK
            cropBar.visibility = View.GONE
            highlightTool(inkBtn)
        }

        // A & B: 3 independent color dots with 300ms hold popup (Color + Size + Wetness)
        for (idx in 0 until 3) {
            val dot = View(this)
            setDotBg(dot, slotColors[idx], idx == activeSlotIdx)
            attach300msHold(
                view = dot,
                onTap = {
                    activeSlotIdx = idx
                    applySlot(idx)
                    pdfView.clearSelection()
                    if (!AnnotationStore.isShapeTool(pdfView.currentTool)) {
                        pdfView.currentTool = AnnotationStore.TOOL_INK
                        highlightTool(inkBtn)
                    }
                    refreshDots()
                },
                onHold = {
                    activeSlotIdx = idx
                    applySlot(idx)
                    refreshDots()
                    showSlotPopup(idx, dot)
                }
            )
            colorDots.add(dot)
        }

        // Eraser moved right next to Pen / Color dots
        erBtn = makeVecToolBtn("eraser") {
            pdfView.clearSelection()
            if (pdfView.currentTool == AnnotationStore.TOOL_ERASER ||
                pdfView.currentTool == AnnotationStore.TOOL_PARTIAL_ERASER
            ) {
                showEraserPickerDialog()
            } else {
                activateEraser(activeEraserTool)
            }
        }
        erBtn.setOnLongClickListener {
            pdfView.clearSelection()
            showEraserPickerDialog()
            true
        }

        hlBtn = makeVecToolBtn("highlighter") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_HIGHLIGHT
            cropBar.visibility = View.GONE
            highlightTool(hlBtn)
        }
        rbBtn = makeVecToolBtn("rainbow") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_RAINBOW
            cropBar.visibility = View.GONE
            highlightTool(rbBtn)
        }
        shapeBtn = makeVecToolBtn("shape") {
            pdfView.clearSelection()
            showShapePickerDialog()
        }

        // D: Paper Tape button (100% opaque cream paper tape + 300ms hold popup)
        tapeBtn = makeVecToolBtn("tape") {}
        attach300msHold(
            view = tapeBtn,
            onTap = {
                pdfView.clearSelection()
                try {
                    pdfView.currentTool = AnnotationStore.TOOL_INK
                    pdfView.inkColor = tapeConfig.color
                    pdfView.tapeWidthMultiplier = 20f
                } catch (_: Throwable) {}
                cropBar.visibility = View.GONE
                highlightTool(tapeBtn); pdfView.tapeWidthMultiplier = 20f
            },
            onHold = {
                MainActivityUiExtensions.showToolConfigPopup(
                    ctx = this,
                    anchor = tapeBtn,
                    title = "Paper Tape (100% Opaque)",
                    config = tapeConfig,
                    isTapeLockedOpaque = true
                ) { updated ->
                    pdfView.currentTool = AnnotationStore.TOOL_INK
                    pdfView.inkColor = updated.color
                    pdfView.tapeWidthMultiplier = 20f
                    highlightTool(tapeBtn); pdfView.tapeWidthMultiplier = 20f
                }
            }
        )

        // C: Img button — Tap = direct paste, 300ms Hold = open & free-crop with ✓ tick
        imgBtn = makeVecBtn("image", "#0F766E") {}
        attach300msHold(
            view = imgBtn,
            onTap = {
                if (pdfView.getPageCount() == 0) {
                    Toast.makeText(this, "Pehle koi PDF ya Image open karein!", Toast.LENGTH_SHORT).show()
                } else {
                    pdfView.currentTool = AnnotationStore.TOOL_MOVE
                    highlightTool(moveBtn)
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }, 102)
                }
            },
            onHold = {
                if (pdfView.getPageCount() == 0) {
                    Toast.makeText(this, "Pehle koi PDF ya Image open karein!", Toast.LENGTH_SHORT).show()
                } else {
                    pdfView.currentTool = AnnotationStore.TOOL_MOVE
                    highlightTool(moveBtn)
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }, 106) // 106 = Free-crop before pasting
                }
            }
        )

        txtBtn = makeVecBtn("text", "#7C3AED") {
            if (pdfView.getPageCount() == 0) {
                Toast.makeText(this, "Pehle koi PDF ya Image open karein!", Toast.LENGTH_SHORT).show()
                return@makeVecBtn
            }
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            highlightTool(moveBtn)
            showTextDialog(null)
        }
        findBtn = makeVecBtn("search", "#334155") { showSearchDialog() }
        bmBtn = makeVecBtn("bookmark", "#334155") {
            if (pdfView.getPageCount() == 0) return@makeVecBtn
            val added = pdfView.toggleBookmarkCurrentPage()
            updateBookmarkIcon()
            Toast.makeText(
                this,
                if (added) "Page ${pdfView.getCurrentPage()} bookmarked" else "Bookmark hataya",
                Toast.LENGTH_SHORT
            ).show()
        }
        bmBtn.setOnLongClickListener { showBookmarksDialog(); true }
        exportBtn = makeVecBtn("export", "#0369A1") { showExportChoiceDialog() }

        hsv.addView(row2)
        root.addView(hsv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        cropBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(14, 8, 14, 8)
            setBackgroundColor(Color.parseColor("#0C4A6E"))
            visibility = View.GONE
        }
        cropBar.addView(makeTextBtn("Cancel", "#475569") {
            pdfView.clearCrop()
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            cropBar.visibility = View.GONE
            highlightTool(moveBtn)
        })
        cropBar.addView(makeTextBtn("✓ Save PNG", "#16A34A") {
            val bmp = pdfView.captureCropBitmap()
            if (bmp == null) {
                Toast.makeText(this, "Pehle drag karke area select karein!", Toast.LENGTH_SHORT).show()
                return@makeTextBtn
            }
            saveBitmapToGallery(bmp)
            pdfView.clearCrop()
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            cropBar.visibility = View.GONE
            highlightTool(moveBtn)
        })
        root.addView(cropBar)

        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 6, 12, 6)
            setBackgroundColor(Color.parseColor("#1E3A5F"))
            visibility = View.GONE
        }
        searchStatus = TextView(this).apply {
            text = "0 / 0"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(14, 0, 14, 0)
        }
        searchBar.addView(makeTextBtn("◀", "#334155") { navigateSearchHit(-1) })
        searchBar.addView(searchStatus)
        searchBar.addView(makeTextBtn("▶", "#334155") { navigateSearchHit(1) })
        searchBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        searchBar.addView(makeTextBtn("New", "#2563EB") { showSearchDialog() })
        searchBar.addView(makeTextBtn("✕", "#991B1B") { clearSearch() })
        root.addView(searchBar)

        pdfView = TiledPdfView(this).apply {
            onPageChanged = { cur, total ->
                if (!isFinishing && !isDestroyed) {
                    pageBtn.text = "$cur / $total"
                    updateBookmarkIcon()
                }
            }
            onEditTextSticker = { item -> showTextDialog(item) }
            onHistoryChanged = {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) updateHistoryButtons()
                }
            }
        }
        root.addView(pdfView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        applyOrientationLayout(resources.configuration.orientation)
        applySlot(activeSlotIdx)
        highlightTool(moveBtn)
        updateHistoryButtons()
        setContentView(root)

        if (!handleIntent(intent)) {
            openInitialPdf()
        }
        showExitReportIfAny()
    }

    // 300ms hold detector helper (for A/B color dots and C image crop button)
    private fun attach300msHold(view: View, onTap: () -> Unit, onHold: () -> Unit) {
        var held = false
        val holdRunnable = Runnable {
            held = true
            onHold()
        }
        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    held = false
                    uiHandler.postDelayed(holdRunnable, 300L)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    uiHandler.removeCallbacks(holdRunnable)
                    if (!held) onTap()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    uiHandler.removeCallbacks(holdRunnable)
                    true
                }
                else -> false
            }
        }
    }

    private fun applySlot(idx: Int) {
        val alpha = (slotWetness[idx] * 255) / 100
        val col = Color.argb(alpha, Color.red(slotColors[idx]), Color.green(slotColors[idx]), Color.blue(slotColors[idx]))
        pdfView.inkColor = col
        pdfView.penThickness = slotSizes[idx]
    }

    private fun refreshDots() {
        for (i in colorDots.indices) {
            setDotBg(colorDots[i], slotColors[i], i == activeSlotIdx)
        }
    }

    // A & B Popup: tight color grid + Pen Size slider + Wetness slider
    private fun showSlotPopup(slotIdx: Int, anchor: View) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#334155"))
            }
        }

        // Tight color palette (satta hua)
        val palette = intArrayOf(
            Color.BLACK, Color.parseColor("#1D4ED8"), Color.parseColor("#DC2626"),
            Color.parseColor("#16A34A"), Color.parseColor("#9333EA"), Color.parseColor("#EA580C"),
            Color.parseColor("#DB2777"), Color.parseColor("#0284C7"), Color.parseColor("#78350F"),
            Color.parseColor("#CA8A04"), Color.parseColor("#334155"), Color.parseColor("#0F766E"),
            Color.WHITE, Color.parseColor("#F59E0B"), Color.parseColor("#10B981"), Color.parseColor("#6366F1")
        )
        val grid = GridLayout(this).apply { columnCount = 8 }
        for (col in palette) {
            val swatch = View(this).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 48; height = 48
                    setMargins(3, 3, 3, 3)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(if (col == slotColors[slotIdx]) 4 else 1, Color.WHITE)
                }
                setOnClickListener {
                    slotColors[slotIdx] = col
                    prefs.edit().putInt("qcol_$slotIdx", col).apply()
                    applySlot(slotIdx)
                    refreshDots()
                }
            }
            grid.addView(swatch)
        }
        panel.addView(grid)

        // Pen Size slider
        val sizeLbl = TextView(this).apply {
            text = "Size: ${String.format(Locale.US, "%.1f", slotSizes[slotIdx])}"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 12f
            setPadding(4, 10, 4, 2)
        }
        val sizeSeek = SeekBar(this).apply {
            max = 45
            progress = ((slotSizes[slotIdx] - 0.5f) * 10f).toInt().coerceIn(0, 45)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = 0.5f + p * 0.1f
                    slotSizes[slotIdx] = v
                    prefs.edit().putFloat("qsize_$slotIdx", v).apply()
                    sizeLbl.text = "Size: ${String.format(Locale.US, "%.1f", v)}"
                    applySlot(slotIdx)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        panel.addView(sizeLbl)
        panel.addView(sizeSeek, LinearLayout.LayoutParams(420, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Wetness / Flow slider
        val wetLbl = TextView(this).apply {
            text = "Wetness: ${slotWetness[slotIdx]}%"
            setTextColor(Color.parseColor("#FACC15"))
            textSize = 12f
            setPadding(4, 6, 4, 2)
        }
        val wetSeek = SeekBar(this).apply {
            max = 90 // 10% to 100%
            progress = (slotWetness[slotIdx] - 10).coerceIn(0, 90)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = 10 + p
                    slotWetness[slotIdx] = v
                    prefs.edit().putInt("qwet_$slotIdx", v).apply()
                    wetLbl.text = "Wetness: $v%"
                    applySlot(slotIdx)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        panel.addView(wetLbl)
        panel.addView(wetSeek, LinearLayout.LayoutParams(420, ViewGroup.LayoutParams.WRAP_CONTENT))

        val pw = PopupWindow(panel, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.elevation = 16f
        pw.showAsDropDown(anchor, 0, 8)
    }

    private fun applyOrientationLayout(orientation: Int) {
        val isLand = orientation == Configuration.ORIENTATION_LANDSCAPE
        row1.removeAllViews()
        row2.removeAllViews()
        val btnSize = if (isLand) 74 else 84
        val dotSize = if (isLand) 38 else 46

        for (b in allIconBtns) {
            b.layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                setMargins(3, 0, 3, 0)
            }
        }
        pageBtn.textSize = if (isLand) 11.5f else 13f
        pageBtn.setPadding(8, 8, 8, 8)
        for (dot in colorDots) {
            dot.layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(3, 0, 3, 0)
            }
        }

        if (isLand) {
            row1Scroll.visibility = View.GONE
            row2.setPadding(6, 4, 6, 4)
            listOf(libBtn, pageBtn, moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(erBtn, hlBtn, rbBtn, shapeBtn, tapeBtn, laserBtn, imgBtn, txtBtn, cropBtn, stylusBtn, undoBtn, redoBtn, clearBtn, findBtn, bmBtn, exportBtn, moreBtn).forEach {
                row2.addView(it)
            }
        } else {
            row1Scroll.visibility = View.VISIBLE
            row1.setPadding(6, 6, 6, 6)
            row2.setPadding(6, 6, 6, 6)
            row1.addView(libBtn)
            row1.addView(pageBtn)
            row1.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            listOf(laserBtn, cropBtn, stylusBtn, undoBtn, redoBtn, clearBtn, moreBtn).forEach {
                row1.addView(it)
            }
            // Eraser is placed right beside Ink & color dots (no X sizeToggleBtn)
            listOf(moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(erBtn, hlBtn, rbBtn, shapeBtn, tapeBtn, imgBtn, txtBtn, findBtn, bmBtn, exportBtn).forEach {
                row2.addView(it)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationLayout(newConfig.orientation)
    }

    override fun onResume() { super.onResume(); pdfView.onHostResume() }
    override fun onPause() { pdfView.onHostPause(); super.onPause() }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) {
            pdfView.onTrimMemoryCritical()
        }
    }
    override fun onDestroy() {
        activeSearchCancel?.set(true)
        activeExportCancel?.set(true)
        activeThumbCancel?.set(true)
        pdfView.release()
        super.onDestroy()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }
        if (uri != null) {
            importAndOpenUri(uri)
            return true
        }
        return false
    }

    private fun isImageUri(uri: Uri): Boolean {
        val mime = try { contentResolver.getType(uri) } catch (_: Throwable) { null }
        if (mime != null && mime.startsWith("image/", ignoreCase = true)) return true
        val raw = getRawDisplayName(uri).lowercase(Locale.US)
        return raw.endsWith(".jpg") || raw.endsWith(".jpeg") || raw.endsWith(".png") ||
            raw.endsWith(".webp") || raw.endsWith(".bmp")
    }

    private fun getRawDisplayName(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: ""
            }
        } catch (_: Throwable) {}
        if (name.isEmpty()) name = uri.lastPathSegment ?: ""
        return name
    }

    private fun openInitialPdf() {
        val lastName = prefs.getString("last_opened_pdf", null)
        if (!lastName.isNullOrEmpty()) {
            val f = File(libraryDir, lastName)
            if (f.exists() && f.length() > 0L) {
                openLibraryPdf(f, prefs.getBoolean("is_img_$lastName", false))
                return
            }
        }
        getSavedPdfs().firstOrNull()?.let { openLibraryPdf(it, prefs.getBoolean("is_img_${it.name}", false)) }
    }

    private fun getSavedPdfs(): Array<File> =
        libraryDir.listFiles { f -> f.isFile && f.name.lowercase(Locale.US).endsWith(".pdf") }
            ?.sortedByDescending { f -> prefs.getLong("opened_${f.name}", f.lastModified()) }
            ?.toTypedArray() ?: emptyArray()

    private fun openLibraryPdf(pdfFile: File, isImageDoc: Boolean = false) {
        try {
            clearSearch()
            currentIsImageDoc = isImageDoc
            val ok = pdfView.openPdfFile(pdfFile, File(libraryDir, pdfFile.name + ".anno"))
            if (ok) {
                prefs.edit()
                    .putString("last_opened_pdf", pdfFile.name)
                    .putLong("opened_${pdfFile.name}", System.currentTimeMillis())
                    .putBoolean("is_img_${pdfFile.name}", isImageDoc)
                    .apply()
                updateBookmarkIcon()
                updateHistoryButtons()
                Toast.makeText(this, "Opened: ${pdfFile.name}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "PDFium open failed", Toast.LENGTH_SHORT).show()
            }
        } catch (t: Throwable) {
            Toast.makeText(this, "Open Error: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Export prompt: if image doc, asks Image (PNG) vs PDF
    private fun showExportChoiceDialog() {
        if (pdfView.getPageCount() == 0) {
            Toast.makeText(this, "Pehle koi PDF ya Image open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        if (currentIsImageDoc) {
            AlertDialog.Builder(this)
                .setTitle("Export Format")
                .setItems(arrayOf("Image (PNG)", "PDF Document")) { _, which ->
                    if (which == 0) exportCurrentPageAsImage()
                    else showExportPdfDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            showExportPdfDialog()
        }
    }

    private fun exportCurrentPageAsImage() {
        pdfView.saveNow(async = false)
        val pIdx = pdfView.getCurrentPage() - 1
        val (pw, ph) = pdfView.getPagePtsSize(pIdx)
        val w = (pw * 2f).toInt().coerceIn(800, 2400)
        val h = (ph * 2f).toInt().coerceIn(800, 2400)
        val bmp = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            Toast.makeText(this, "Memory low", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = try { pdfView.renderPageSafe(pIdx, w, h, bmp) } catch (_: Throwable) { false }
        if (ok) saveBitmapToGallery(bmp)
        else {
            if (!bmp.isRecycled) bmp.recycle()
            Toast.makeText(this, "Image export failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showMoreMenuDialog() {
        val items = arrayOf(
            "Search PDF Text",
            "Chapter Index (TOC)",
            if (pdfView.isCurrentPageBookmarked()) "Remove Bookmark (Page ${pdfView.getCurrentPage()})" else "Bookmark Current Page",
            "View Saved Bookmarks",
            "Thumbnail Grid View",
            "Add Blank / Ruled / Grid Page",
            "Reading Mode",
            "Export",
            "Backup & Restore Notes",
            "Engine Health Stats"
        )
        AlertDialog.Builder(this)
            .setTitle("PDFium Pro")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSearchDialog()
                    1 -> showOutlineDialog()
                    2 -> {
                        if (pdfView.getPageCount() == 0) return@setItems
                        val added = pdfView.toggleBookmarkCurrentPage()
                        updateBookmarkIcon()
                        Toast.makeText(this, if (added) "Bookmarked" else "Bookmark removed", Toast.LENGTH_SHORT).show()
                    }
                    3 -> showBookmarksDialog()
                    4 -> showThumbnailGridDialog()
                    5 -> showAddBlankPageDialog()
                    6 -> showReadingModeDialog()
                    7 -> showExportChoiceDialog()
                    8 -> showBackupDialog()
                    9 -> showStatsDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun activateEraser(tool: Int) {
        activeEraserTool = tool
        pdfView.currentTool = tool
        cropBar.visibility = View.GONE
        highlightTool(erBtn)
    }

    private fun showEraserPickerDialog() {
        val opts = arrayOf("Whole-Stroke Eraser (Fast)", "Partial Area Eraser")
        AlertDialog.Builder(this)
            .setTitle("Eraser Mode")
            .setItems(opts) { _, which ->
                activateEraser(if (which == 1) AnnotationStore.TOOL_PARTIAL_ERASER else AnnotationStore.TOOL_ERASER)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showShapePickerDialog() {
        val names = arrayOf("Line", "Arrow", "Rectangle", "Circle")
        val tools = intArrayOf(
            AnnotationStore.TOOL_LINE,
            AnnotationStore.TOOL_ARROW,
            AnnotationStore.TOOL_RECT,
            AnnotationStore.TOOL_CIRCLE
        )
        AlertDialog.Builder(this)
            .setTitle("Shapes")
            .setItems(names) { _, which ->
                lastShapeTool = tools[which]
                pdfView.currentTool = lastShapeTool
                cropBar.visibility = View.GONE
                highlightTool(shapeBtn)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddBlankPageDialog() {
        if (pdfView.getPageCount() == 0) return
        val names = arrayOf("Plain White Page", "Ruled Lines Page", "Math Grid Page")
        val styles = intArrayOf(AnnotationStore.BLANK_PLAIN, AnnotationStore.BLANK_RULED, AnnotationStore.BLANK_GRID)
        AlertDialog.Builder(this)
            .setTitle("Add Blank Page")
            .setItems(names) { _, which ->
                pdfView.addBlankPage(styles[which])
                pdfView.jumpToPage(pdfView.getPageCount())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showReadingModeDialog() {
        val cur = pdfView.getReadingMode()
        AlertDialog.Builder(this)
            .setTitle("Reading Mode")
            .setSingleChoiceItems(arrayOf("Normal", "Sepia / Eye Care", "Dark / Night"), cur.coerceIn(0, 2)) { dlg, which ->
                pdfView.setReadingMode(which)
                dlg.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBookmarksDialog() {
        if (pdfView.getPageCount() == 0) return
        val bms = pdfView.getBookmarks()
        if (bms.isEmpty()) {
            Toast.makeText(this, "Abhi koi bookmark nahi hai", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(bms.size) { i -> "Page ${bms[i] + 1}" }
        AlertDialog.Builder(this)
            .setTitle("Bookmarks (${bms.size})")
            .setItems(labels) { _, which -> pdfView.jumpToPage(bms[which] + 1) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showOutlineDialog() {
        if (pdfView.getPdfPageCount() == 0) return
        val (dlg, _, _) = showProgressDialog("Chapter Index load ho raha hai...", 0) {}
        Thread {
            val outline = try { pdfView.getOutlineSafe() } catch (_: Throwable) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (outline.isEmpty()) {
                    Toast.makeText(this, "Is PDF me Outline nahi hai", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val labels = Array(outline.size) { i ->
                    val it = outline[i]
                    "${"  ".repeat(it.depth.coerceIn(0, 5))}${it.title} (p.${it.pageIdx + 1})"
                }
                AlertDialog.Builder(this)
                    .setTitle("Chapter Index (${outline.size})")
                    .setItems(labels) { _, which -> pdfView.jumpToPage(outline[which].pageIdx + 1) }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }.start()
    }

    private fun showSearchDialog() {
        if (pdfView.getPdfPageCount() == 0) return
        val et = EditText(this).apply { hint = "Search text..." }
        AlertDialog.Builder(this)
            .setTitle("Search PDF")
            .setView(et)
            .setPositiveButton("Search") { _, _ ->
                val q = et.text.toString().trim()
                if (q.isNotEmpty()) runPdfSearch(q)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runPdfSearch(query: String) {
        activeSearchCancel?.set(true)
        val cancelled = AtomicBoolean(false)
        activeSearchCancel = cancelled
        val total = pdfView.getPdfPageCount()
        val (dlg, pb, status) = showProgressDialog("Searching \"$query\"...", total) { cancelled.set(true) }
        Thread {
            val hits = ArrayList<SearchHit>()
            for (p in 0 until total) {
                if (cancelled.get()) break
                val pageHits = try { pdfView.searchPageSafe(p, query, 20) } catch (_: Throwable) { emptyList() }
                if (pageHits.isNotEmpty()) hits.addAll(pageHits)
                if (p % 5 == 0 || p == total - 1) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            pb.progress = p + 1
                            status.text = "Page ${p + 1} / $total | Found: ${hits.size}"
                        }
                    }
                }
                if (hits.size >= 300) break
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (hits.isEmpty()) {
                    clearSearch()
                    Toast.makeText(this, if (cancelled.get()) "Search cancelled" else "Koi result nahi mila", Toast.LENGTH_SHORT).show()
                } else {
                    searchHits = hits
                    activeSearchIdx = 0
                    pdfView.setSearchHits(searchHits, 0)
                    searchBar.visibility = View.VISIBLE
                    searchStatus.text = "1 / ${searchHits.size}"
                    pdfView.jumpToPage(searchHits[0].pageIdx + 1)
                }
            }
        }.start()
    }

    private fun navigateSearchHit(delta: Int) {
        if (searchHits.isEmpty()) return
        activeSearchIdx = (activeSearchIdx + delta + searchHits.size) % searchHits.size
        pdfView.setSearchHits(searchHits, activeSearchIdx)
        searchStatus.text = "${activeSearchIdx + 1} / ${searchHits.size}"
        pdfView.jumpToPage(searchHits[activeSearchIdx].pageIdx + 1)
    }

    private fun clearSearch() {
        activeSearchCancel?.set(true)
        searchHits = emptyList()
        activeSearchIdx = -1
        if (::pdfView.isInitialized) pdfView.setSearchHits(emptyList(), -1)
        if (::searchBar.isInitialized) searchBar.visibility = View.GONE
    }

    private fun showThumbnailGridDialog(startPageOverride: Int = -1) {
        val total = pdfView.getPageCount()
        if (total == 0) return
        val windowSize = 24
        val anchor = if (startPageOverride >= 0) startPageOverride else (pdfView.getCurrentPage() - 1)
        val startIdx = (anchor / windowSize) * windowSize
        val endIdx = minOf(total, startIdx + windowSize)
        val cols = 3

        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 12, 16, 12) }
        val navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, 12) }
        val grid = GridLayout(this).apply { columnCount = cols }
        val scroll = ScrollView(this).apply { addView(grid) }
        container.addView(navRow)
        container.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.62f).toInt()))

        activeThumbCancel?.set(true)
        val cancelled = AtomicBoolean(false)
        activeThumbCancel = cancelled
        val thumbViews = ArrayList<ImageView>()
        val jobs = ArrayList<Triple<Int, ImageView, Pair<Int, Int>>>()
        val cellW = ((resources.displayMetrics.widthPixels - 140) / cols).coerceIn(140, 260)

        val dlg = AlertDialog.Builder(this).setTitle("Pages ${startIdx + 1}–$endIdx / $total").setView(container).setNegativeButton("Close", null).create()
        if (startIdx > 0) navRow.addView(Button(this).apply { text = "Prev"; isAllCaps = false; setOnClickListener { dlg.dismiss(); showThumbnailGridDialog(startIdx - windowSize) } })
        if (endIdx < total) navRow.addView(Button(this).apply { text = "Next"; isAllCaps = false; setOnClickListener { dlg.dismiss(); showThumbnailGridDialog(endIdx) } })

        for (pIdx in startIdx until endIdx) {
            val (pw, ph) = pdfView.getPagePtsSize(pIdx)
            val aspect = (ph / pw.coerceAtLeast(1f)).coerceIn(0.45f, 2.0f)
            val bw = 160
            val bh = (bw * aspect).toInt().coerceIn(90, 260)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(6, 6, 6, 8)
                background = GradientDrawable().apply {
                    setColor(if (pIdx == pdfView.getCurrentPage() - 1) Color.parseColor("#DBEAFE") else Color.parseColor("#F1F5F9"))
                    cornerRadius = 10f
                    setStroke(if (pIdx == pdfView.getCurrentPage() - 1) 4 else 1, Color.parseColor("#2563EB"))
                }
                layoutParams = GridLayout.LayoutParams().apply { width = cellW; setMargins(6, 6, 6, 6) }
                setOnClickListener { pdfView.jumpToPage(pIdx + 1); dlg.dismiss() }
            }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (cellW * 1.25f).toInt().coerceIn(130, 240)) }
            val lbl = TextView(this).apply { text = "${pIdx + 1}"; setTextColor(Color.parseColor("#0F172A")); textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
            card.addView(iv); card.addView(lbl); grid.addView(card)
            thumbViews.add(iv); jobs.add(Triple(pIdx, iv, bw to bh))
        }
        dlg.setOnDismissListener { cancelled.set(true); for (iv in thumbViews) iv.setImageDrawable(null); thumbViews.clear() }
        dlg.show()
        Thread {
            for ((pIdx, iv, size) in jobs) {
                if (cancelled.get()) break
                val bmp = try { Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888) } catch (_: OutOfMemoryError) { break }
                val ok = try { pdfView.renderPageSafe(pIdx, size.first, size.second, bmp) } catch (_: Throwable) { false }
                if (ok && !cancelled.get()) runOnUiThread { if (!cancelled.get() && dlg.isShowing) iv.setImageBitmap(bmp) }
                else if (!bmp.isRecycled) bmp.recycle()
            }
        }.start()
    }

    private fun showExportPdfDialog() {
        val total = pdfView.getPageCount()
        if (total == 0) return
        pdfView.saveNow(async = false)
        val annoPages = pdfView.getAnnotatedPageIndices()
        val opts = arrayOf("Current Page Only (Page ${pdfView.getCurrentPage()})", "Annotated Pages Only (${annoPages.size})", "All Pages ($total)", "Custom Page Range")
        AlertDialog.Builder(this).setTitle("Export Annotated PDF").setItems(opts) { _, which ->
            when (which) {
                0 -> launchExportPicker(listOf(pdfView.getCurrentPage() - 1))
                1 -> if (annoPages.isEmpty()) Toast.makeText(this, "Koi annotated page nahi mila", Toast.LENGTH_SHORT).show() else launchExportPicker(annoPages)
                2 -> launchExportPicker((0 until total).toList())
                3 -> {
                    val et = EditText(this).apply { hint = "1-10 ya 2, 5, 8 (max $total)" }
                    AlertDialog.Builder(this).setTitle("Custom Page Range").setView(et).setPositiveButton("Export") { _, _ ->
                        val parsed = parsePageRange(et.text.toString(), total)
                        if (parsed.isNotEmpty()) launchExportPicker(parsed)
                    }.setNegativeButton("Cancel", null).show()
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun parsePageRange(spec: String, total: Int): List<Int> {
        val out = LinkedHashSet<Int>()
        for (part in spec.split(",")) {
            val t = part.trim()
            if (t.isEmpty()) continue
            if (t.contains("-")) {
                val bounds = t.split("-")
                if (bounds.size == 2) {
                    val a = bounds[0].trim().toIntOrNull(); val b = bounds[1].trim().toIntOrNull()
                    if (a != null && b != null) for (p in minOf(a, b).coerceIn(1, total)..maxOf(a, b).coerceIn(1, total)) out.add(p - 1)
                }
            } else t.toIntOrNull()?.let { if (it in 1..total) out.add(it - 1) }
        }
        return out.toList()
    }

    private fun launchExportPicker(pages: List<Int>) {
        pendingExportPages = pages
        val base = pdfView.getCurrentPdfName().removeSuffix(".pdf").ifEmpty { "PDFiumPro" }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/pdf"; putExtra(Intent.EXTRA_TITLE, "${base}_annotated.pdf")
        }, 103)
    }

    private fun startExportToUri(uri: Uri) {
        val pages = pendingExportPages ?: pdfView.getAnnotatedPageIndices()
        pendingExportPages = null
        if (pages.isEmpty()) return
        val snapshots = pdfView.buildExportSnapshots(pages)
        val cancelled = AtomicBoolean(false)
        activeExportCancel?.set(true); activeExportCancel = cancelled
        val (dlg, pb, status) = showProgressDialog("Exporting PDF (${snapshots.size} pages)...", snapshots.size) { cancelled.set(true) }
        Thread {
            var ok = false; var errMsg: String? = null
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    ok = PdfExporter.exportSnapshots(pdfView, snapshots, out, cancelled) { done, tot ->
                        runOnUiThread { if (!isFinishing && !isDestroyed) { pb.progress = done; status.text = "Page $done / $tot" } }
                    }
                } ?: throw Exception("Output stream open nahi hua")
            } catch (t: Throwable) { errMsg = t.message }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (ok && !cancelled.get()) {
                    AlertDialog.Builder(this).setTitle("PDF Exported").setMessage("${snapshots.size} pages save ho gaye.")
                        .setPositiveButton("Share") { _, _ ->
                            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }, "Share Annotated PDF"))
                        }.setNegativeButton("Done", null).show()
                } else Toast.makeText(this, if (cancelled.get()) "Export cancelled" else "Export failed: ${errMsg ?: "error"}", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun showBackupDialog() {
        val opts = arrayOf("Backup Notes Only", "Backup Full Library", "Restore from Backup ZIP")
        AlertDialog.Builder(this).setTitle("Backup & Restore").setItems(opts) { _, which ->
            if (which == 2) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 105)
            } else {
                pdfView.saveNow(async = false)
                pendingBackupIncludePdfs = (which == 1)
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, if (pendingBackupIncludePdfs) "PDFiumPro_Full_Backup.zip" else "PDFiumPro_Notes_Backup.zip")
                }, 104)
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun startBackupToUri(uri: Uri) {
        val includePdfs = pendingBackupIncludePdfs
        val (dlg, _, status) = showProgressDialog("Backup ban raha hai...", 0) {}
        Thread {
            var errMsg: String? = null
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    BackupManager.backupToStream(libraryDir, stickerDir, prefs, includePdfs, out) { msg ->
                        runOnUiThread { if (!isFinishing && !isDestroyed) status.text = msg }
                    }
                } ?: throw Exception("File open nahi hui")
            } catch (t: Throwable) { errMsg = t.message }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                Toast.makeText(this, if (errMsg == null) "Backup ZIP saved!" else "Backup Error: $errMsg", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun startRestoreFromUri(uri: Uri) {
        val (dlg, _, _) = showProgressDialog("Restore ho raha hai...", 0) {}
        Thread {
            var count = 0; var errMsg: String? = null
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    count = BackupManager.restoreFromStream(libraryDir, stickerDir, prefs, input)
                } ?: throw Exception("ZIP read nahi hui")
            } catch (t: Throwable) { errMsg = t.message }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (errMsg == null) {
                    Toast.makeText(this, "Restored $count files!", Toast.LENGTH_LONG).show()
                    val cur = pdfView.getCurrentPdfName()
                    if (cur.isNotEmpty() && File(libraryDir, cur).exists()) openLibraryPdf(File(libraryDir, cur)) else openInitialPdf()
                } else Toast.makeText(this, "Restore Error: $errMsg", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun showLibraryDialog() {
        pdfView.saveNow(async = false)
        val pdfs = getSavedPdfs()
        val names = Array(pdfs.size) { i -> (if (File(libraryDir, pdfs[i].name + ".anno").exists()) "* " else "") + pdfs[i].name }
        val b = AlertDialog.Builder(this).setTitle("Saved Library (${pdfs.size})")
        if (pdfs.isEmpty()) b.setMessage("Abhi koi file saved nahi hai.")
        else b.setItems(names) { _, which -> openLibraryPdf(pdfs[which], prefs.getBoolean("is_img_${pdfs[which].name}", false)) }
        b.setPositiveButton("+ Import PDF / Img") { _, _ ->
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*"))
            }, 101)
        }
        if (pdfs.isNotEmpty()) b.setNeutralButton("Manage") { _, _ -> showManageLibraryDialog(pdfs, names) }
        b.setNegativeButton("Close", null).show()
    }

    private fun showManageLibraryDialog(pdfs: Array<File>, names: Array<String>) {
        AlertDialog.Builder(this).setTitle("Rename / Delete").setItems(names) { _, idx ->
            val target = pdfs[idx]
            AlertDialog.Builder(this).setTitle(target.name).setItems(arrayOf("Rename", "Delete")) { _, act ->
                if (act == 1) {
                    val oldName = target.name
                    target.delete(); File(libraryDir, "$oldName.anno").delete(); File(libraryDir, "$oldName.anno.stk").delete()
                    val ed = prefs.edit().remove("opened_$oldName").remove("is_img_$oldName")
                    if (prefs.getString("last_opened_pdf", null) == oldName) ed.remove("last_opened_pdf")
                    ed.apply()
                } else {
                    val oldName = target.name
                    val et = EditText(this).apply { setText(oldName.removeSuffix(".pdf")) }
                    AlertDialog.Builder(this).setTitle("New Name").setView(et).setPositiveButton("Save") { _, _ ->
                        val clean = et.text.toString().trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
                        if (clean.isNotEmpty()) {
                            val newName = if (clean.lowercase(Locale.US).endsWith(".pdf")) clean else "$clean.pdf"
                            if (target.renameTo(File(libraryDir, newName))) {
                                File(libraryDir, "$oldName.anno").takeIf { it.exists() }?.renameTo(File(libraryDir, "$newName.anno"))
                                File(libraryDir, "$oldName.anno.stk").takeIf { it.exists() }?.renameTo(File(libraryDir, "$newName.anno.stk"))
                                val ed = prefs.edit()
                                val ts = prefs.getLong("opened_$oldName", 0L)
                                if (ts > 0L) ed.putLong("opened_$newName", ts).remove("opened_$oldName")
                                if (prefs.getString("last_opened_pdf", null) == oldName) ed.putString("last_opened_pdf", newName)
                                ed.apply()
                            }
                        }
                    }.setNegativeButton("Cancel", null).show()
                }
            }.show()
        }.setNegativeButton("Back", null).show()
    }

    private fun importAndOpenUri(uri: Uri) {
        if (isImageUri(uri)) {
            Toast.makeText(this, "Image load ho rahi hai...", Toast.LENGTH_SHORT).show()
            val fname = getFileNameFromUri(uri)
            val dest = File(libraryDir, fname)
            Thread {
                val tmpImg = File(cacheDir, "share_img_${System.currentTimeMillis()}.tmp")
                val tmpPdf = File(libraryDir, "$fname.part")
                var bmp: Bitmap? = null; var doc: PdfDocument? = null
                try {
                    contentResolver.openInputStream(uri)?.use { ins -> FileOutputStream(tmpImg).use { fos -> ins.copyTo(fos, 32768) } }
                        ?: throw Exception("Image read nahi hui")
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(tmpImg.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) sample *= 2
                    bmp = BitmapFactory.decodeFile(tmpImg.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?: throw Exception("Image decode nahi hui")
                    doc = PdfDocument()
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create())
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bmp, 0f, 0f, null)
                    doc.finishPage(page)
                    FileOutputStream(tmpPdf).use { fos -> doc.writeTo(fos) }
                    if (dest.exists()) dest.delete()
                    if (!tmpPdf.renameTo(dest)) throw Exception("Save failed")
                    runOnUiThread { if (!isFinishing && !isDestroyed) openLibraryPdf(dest, isImageDoc = true) }
                } catch (t: Throwable) {
                    if (tmpPdf.exists()) tmpPdf.delete()
                    runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this, "Image Error: ${t.message}", Toast.LENGTH_LONG).show() }
                } finally {
                    try { doc?.close() } catch (_: Throwable) {}
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    if (tmpImg.exists()) tmpImg.delete()
                }
            }.start()
            return
        }

        val fname = getFileNameFromUri(uri)
        val dest = File(libraryDir, fname)
        Thread {
            try {
                if (!dest.exists() || dest.length() == 0L) {
                    val tmp = File(libraryDir, "$fname.part")
                    contentResolver.openInputStream(uri)?.use { ins -> FileOutputStream(tmp).use { fos -> ins.copyTo(fos, 32768) } }
                        ?: throw Exception("File read nahi hui")
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) throw Exception("Save failed")
                }
                runOnUiThread { if (!isFinishing && !isDestroyed) openLibraryPdf(dest, isImageDoc = false) }
            } catch (t: Throwable) {
                runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this, "Open Error: ${t.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun getFileNameFromUri(uri: Uri): String {
        var name = "PDF_${System.currentTimeMillis()}.pdf"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx)
                }
            }
        } catch (_: Throwable) {}
        val dot = name.lastIndexOf('.')
        if (dot > 0 && name.substring(dot).lowercase(Locale.US) in listOf(".jpg", ".jpeg", ".png", ".webp", ".bmp")) {
            name = name.substring(0, dot) + ".pdf"
        }
        if (!name.lowercase(Locale.US).endsWith(".pdf")) name += ".pdf"
        return name.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            101 -> importAndOpenUri(uri)
            102 -> saveAndPasteSticker(uri, cropFirst = true)
            106 -> saveAndPasteSticker(uri, cropFirst = true)
            103 -> startExportToUri(uri)
            104 -> startBackupToUri(uri)
            105 -> startRestoreFromUri(uri)
        }
    }

    private fun saveAndPasteSticker(uri: Uri, cropFirst: Boolean) {
        Thread {
            val tmp = File(cacheDir, "stk_tmp_${System.currentTimeMillis()}.tmp")
            try {
                contentResolver.openInputStream(uri)?.use { ins: InputStream ->
                    FileOutputStream(tmp).use { fos -> ins.copyTo(fos, 16384); fos.flush() }
                } ?: throw Exception("Image read nahi hui")
                if (!cropFirst) {
                    val imgOut = File(stickerDir, "img_${System.currentTimeMillis()}.img")
                    tmp.renameTo(imgOut)
                    runOnUiThread { if (!isFinishing && !isDestroyed) pdfView.addImageSticker(imgOut.absolutePath) }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(tmp.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                    val bmp = BitmapFactory.decodeFile(tmp.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?: throw Exception("Decode failed")
                    tmp.delete()
                    runOnUiThread { if (!isFinishing && !isDestroyed) showFreeCropStickerDialog(bmp) }
                }
            } catch (t: Throwable) {
                if (tmp.exists()) tmp.delete()
                runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this, "Image Error: ${t.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    // C: Free-crop overlay dialog with a small ✓ tick button to save & paste
    private fun showFreeCropStickerDialog(src: Bitmap) {
        val box = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val cropView = SimpleFreeCropView(this, src)
        box.addView(cropView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.65f).toInt()))

        val dlg = AlertDialog.Builder(this).setTitle("Drag to Crop").setView(box).setNegativeButton("Cancel") { _, _ ->
            if (!src.isRecycled) src.recycle()
        }.create()

        // Small ✓ tick button at bottom-right
        val tickBtn = ImageButton(this).apply {
            setImageDrawable(createVectorIcon("check", Color.WHITE, 48))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#16A34A")) }
            setPadding(16, 16, 16, 16)
            setOnClickListener {
                val cropped = cropView.getCroppedBitmap()
                val out = File(stickerDir, "img_${System.currentTimeMillis()}.png")
                FileOutputStream(out).use { fos -> cropped.compress(Bitmap.CompressFormat.PNG, 100, fos) }
                if (!cropped.isRecycled && cropped !== src) cropped.recycle()
                if (!src.isRecycled) src.recycle()
                pdfView.addImageSticker(out.absolutePath)
                dlg.dismiss()
            }
        }
        box.addView(tickBtn, FrameLayout.LayoutParams(96, 96, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, 20, 20)
        })
        dlg.show()
    }

    private class SimpleFreeCropView(context: Context, private val bmp: Bitmap) : View(context) {
        private var startX = 0f; private var startY = 0f
        private var endX = 0f; private var endY = 0f
        private var hasRect = false
        private val dstRect = RectF()
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private val dimPaint = Paint().apply { color = Color.argb(120, 0, 0, 0) }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val left = (width - dw) / 2f; val top = (height - dh) / 2f
            dstRect.set(left, top, left + dw, top + dh)
            canvas.drawBitmap(bmp, null, dstRect, null)
            if (hasRect) {
                val r = RectF(min(startX, endX), min(startY, endY), max(startX, endX), max(startY, endY))
                canvas.drawRect(dstRect.left, dstRect.top, dstRect.right, r.top, dimPaint)
                canvas.drawRect(dstRect.left, r.bottom, dstRect.right, dstRect.bottom, dimPaint)
                canvas.drawRect(dstRect.left, r.top, r.left, r.bottom, dimPaint)
                canvas.drawRect(r.right, r.top, dstRect.right, r.bottom, dimPaint)
                canvas.drawRect(r, borderPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startX = event.x.coerceIn(dstRect.left, dstRect.right); startY = event.y.coerceIn(dstRect.top, dstRect.bottom); endX = startX; endY = startY; hasRect = true; invalidate() }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> { endX = event.x.coerceIn(dstRect.left, dstRect.right); endY = event.y.coerceIn(dstRect.top, dstRect.bottom); invalidate() }
            }
            return true
        }

        fun getCroppedBitmap(): Bitmap {
            if (!hasRect || dstRect.width() <= 0f || dstRect.height() <= 0f) return bmp
            val l = ((min(startX, endX) - dstRect.left) / dstRect.width() * bmp.width).toInt().coerceIn(0, bmp.width - 1)
            val t = ((min(startY, endY) - dstRect.top) / dstRect.height() * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            val r = ((max(startX, endX) - dstRect.left) / dstRect.width() * bmp.width).toInt().coerceIn(l + 1, bmp.width)
            val b = ((max(startY, endY) - dstRect.top) / dstRect.height() * bmp.height).toInt().coerceIn(t + 1, bmp.height)
            return Bitmap.createBitmap(bmp, l, t, r - l, b - t)
        }
    }

    private fun showTextDialog(existing: StickerItem?) {
        val et = EditText(this).apply {
            hint = "Yahan apna note/text likhein..."
            minLines = 3; gravity = Gravity.TOP or Gravity.START
            if (existing != null) setText(existing.data)
        }
        AlertDialog.Builder(this).setTitle(if (existing == null) "Add Text" else "Edit Text").setView(et)
            .setPositiveButton(if (existing == null) "Paste" else "Update") { _, _ ->
                val txt = et.text.toString().trim()
                if (txt.isNotEmpty()) {
                    if (existing == null) pdfView.addTextSticker(txt, pdfView.inkColor)
                    else { existing.data = txt; existing.cachedLayout = null; pdfView.markTextEdited() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showLaserTimerDialog() {
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText((pdfView.laserDurationMs / 1000L).toString()) }
        AlertDialog.Builder(this).setTitle("Laser Duration (Seconds)").setView(et)
            .setPositiveButton("Set") { _, _ ->
                et.text.toString().trim().toIntOrNull()?.coerceIn(1, 300)?.let { pdfView.laserDurationMs = it * 1000L }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showJumpDialog() {
        val total = pdfView.getPageCount(); if (total == 0) return
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Page 1 to $total" }
        AlertDialog.Builder(this).setTitle("Jump to Page").setView(et)
            .setPositiveButton("Go") { _, _ -> et.text.toString().trim().toIntOrNull()?.let { pdfView.jumpToPage(it) } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showStatsDialog() {
        val rep = pdfView.getHealthReport()
        AlertDialog.Builder(this).setTitle("Engine Health").setMessage(rep).setPositiveButton("OK", null).show()
    }

    private fun showProgressDialog(title: String, maxVal: Int, onCancel: () -> Unit): Triple<AlertDialog, ProgressBar, TextView> {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 28, 40, 12) }
        val status = TextView(this).apply { text = "Please wait..."; textSize = 13f; setPadding(0, 0, 0, 14) }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            if (maxVal <= 0) isIndeterminate = true else { isIndeterminate = false; max = maxVal; progress = 0 }
        }
        box.addView(status); box.addView(pb)
        val dlg = AlertDialog.Builder(this).setTitle(title).setView(box).setCancelable(false).setNegativeButton("Cancel") { _, _ -> onCancel() }.create()
        dlg.show()
        return Triple(dlg, pb, status)
    }

    private fun saveBitmapToGallery(bmp: Bitmap) {
        var os: OutputStream? = null
        try {
            val name = "PDFiumPro_${System.currentTimeMillis()}.png"
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TeachingPDF")
            }
            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)?.let { uri ->
                os = contentResolver.openOutputStream(uri)
                os?.let {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                    Toast.makeText(this, "Saved: Pictures/TeachingPDF/$name", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (t: Throwable) {
            Toast.makeText(this, "Save Error: ${t.message}", Toast.LENGTH_LONG).show()
        } finally {
            try { os?.close() } catch (_: Throwable) {}
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun updateHistoryButtons() {
        if (!::undoBtn.isInitialized || !::redoBtn.isInitialized) return
        val u = pdfView.canUndo(); val r = pdfView.canRedo()
        undoBtn.isEnabled = u; undoBtn.alpha = if (u) 1f else 0.45f
        redoBtn.isEnabled = r; redoBtn.alpha = if (r) 1f else 0.45f
    }

    private fun updateBookmarkIcon() {
        if (!::bmBtn.isInitialized) return
        bmBtn.alpha = if (pdfView.isCurrentPageBookmarked()) 1f else 0.6f
    }

    private fun makeVecBtn(icon: String, hex: String, onClick: () -> Unit): ImageButton = ImageButton(this).apply {
        setImageDrawable(createVectorIcon(icon, Color.WHITE, 46))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(16, 16, 16, 16)
        setRoundedBg(this, hex)
        setOnClickListener { onClick() }
        allIconBtns.add(this)
    }

    private fun makeVecToolBtn(icon: String, onClick: () -> Unit): ImageButton =
        makeVecBtn(icon, "#334155", onClick).also { toolBtns.add(it) }

    private fun makeTextBtn(text: String, hex: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 12f; isAllCaps = false
        setPadding(16, 10, 16, 10); minHeight = 0; minimumHeight = 0
        setRoundedBg(this, hex); setOnClickListener { onClick() }
    }

    private fun setRoundedBg(v: View, hex: String) {
        v.background = GradientDrawable().apply { setColor(Color.parseColor(hex)); cornerRadius = 16f }
    }

    private fun setDotBg(v: View, color: Int, selected: Boolean) {
        v.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(if (selected) 5 else 2, if (selected) Color.parseColor("#38BDF8") else Color.WHITE)
        }
    }

    private fun highlightTool(active: ImageButton?) {
        for (b in toolBtns) setRoundedBg(b, if (b === active) "#2563EB" else "#334155")
    }

    // Crisp vector icons drawn natively (no extra res/drawable XML files needed)
    private fun createVectorIcon(name: String, color: Int, size: Int): BitmapDrawable {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = size * 0.085f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val s = size.toFloat()
        val path = Path()
        when (name) {
            "pen" -> { path.moveTo(s*0.2f, s*0.8f); path.lineTo(s*0.32f, s*0.58f); path.lineTo(s*0.72f, s*0.18f); path.lineTo(s*0.82f, s*0.28f); path.lineTo(s*0.42f, s*0.68f); path.close(); c.drawPath(path, p) }
            "eraser" -> { path.moveTo(s*0.25f, s*0.7f); path.lineTo(s*0.58f, s*0.25f); path.lineTo(s*0.82f, s*0.42f); path.lineTo(s*0.48f, s*0.8f); path.close(); c.drawPath(path, p) }
            "move" -> { c.drawLine(s*0.5f, s*0.18f, s*0.5f, s*0.82f, p); c.drawLine(s*0.18f, s*0.5f, s*0.82f, s*0.5f, p) }
            "highlighter" -> { c.drawRect(s*0.25f, s*0.22f, s*0.75f, s*0.62f, p); c.drawLine(s*0.2f, s*0.78f, s*0.8f, s*0.78f, p) }
            "rainbow" -> { c.drawArc(RectF(s*0.18f, s*0.28f, s*0.82f, s*0.92f), 180f, 180f, false, p); c.drawArc(RectF(s*0.32f, s*0.42f, s*0.68f, s*0.78f), 180f, 180f, false, p) }
            "tape" -> { c.drawRect(s*0.14f, s*0.34f, s*0.86f, s*0.66f, p); c.drawLine(s*0.28f, s*0.34f, s*0.22f, s*0.66f, p); c.drawLine(s*0.78f, s*0.34f, s*0.72f, s*0.66f, p) }
            "image" -> { c.drawRect(s*0.16f, s*0.2f, s*0.84f, s*0.8f, p); c.drawCircle(s*0.35f, s*0.38f, s*0.06f, f); path.moveTo(s*0.22f, s*0.72f); path.lineTo(s*0.46f, s*0.48f); path.lineTo(s*0.62f, s*0.64f); path.lineTo(s*0.76f, s*0.5f); path.lineTo(s*0.82f, s*0.72f); c.drawPath(path, p) }
            "text" -> { c.drawLine(s*0.22f, s*0.24f, s*0.78f, s*0.24f, p); c.drawLine(s*0.5f, s*0.24f, s*0.5f, s*0.78f, p) }
            "shape" -> { c.drawRect(s*0.18f, s*0.18f, s*0.56f, s*0.56f, p); c.drawCircle(s*0.65f, s*0.65f, s*0.2f, p) }
            "laser" -> { c.drawCircle(s*0.5f, s*0.5f, s*0.14f, f); c.drawCircle(s*0.5f, s*0.5f, s*0.32f, p) }
            "crop" -> { path.moveTo(s*0.28f, s*0.14f); path.lineTo(s*0.28f, s*0.72f); path.lineTo(s*0.86f, s*0.72f); path.moveTo(s*0.14f, s*0.28f); path.lineTo(s*0.72f, s*0.28f); path.lineTo(s*0.72f, s*0.86f); c.drawPath(path, p) }
            "stylus" -> { c.drawLine(s*0.2f, s*0.8f, s*0.78f, s*0.22f, p); c.drawCircle(s*0.78f, s*0.22f, s*0.07f, f) }
            "undo" -> { path.moveTo(s*0.42f, s*0.28f); path.lineTo(s*0.2f, s*0.46f); path.lineTo(s*0.42f, s*0.64f); path.moveTo(s*0.22f, s*0.46f); path.lineTo(s*0.62f, s*0.46f); path.lineTo(s*0.78f, s*0.62f); c.drawPath(path, p) }
            "redo" -> { path.moveTo(s*0.58f, s*0.28f); path.lineTo(s*0.8f, s*0.46f); path.lineTo(s*0.58f, s*0.64f); path.moveTo(s*0.78f, s*0.46f); path.lineTo(s*0.38f, s*0.46f); path.lineTo(s*0.22f, s*0.62f); c.drawPath(path, p) }
            "trash" -> { c.drawLine(s*0.22f, s*0.26f, s*0.78f, s*0.26f, p); c.drawRect(s*0.3f, s*0.26f, s*0.7f, s*0.8f, p) }
            "library" -> { c.drawRect(s*0.2f, s*0.2f, s*0.4f, s*0.8f, p); c.drawRect(s*0.46f, s*0.2f, s*0.66f, s*0.8f, p); c.drawLine(s*0.74f, s*0.24f, s*0.82f, s*0.8f, p) }
            "search" -> { c.drawCircle(s*0.44f, s*0.44f, s*0.22f, p); c.drawLine(s*0.6f, s*0.6f, s*0.8f, s*0.8f, p) }
            "bookmark" -> { path.moveTo(s*0.28f, s*0.18f); path.lineTo(s*0.72f, s*0.18f); path.lineTo(s*0.72f, s*0.82f); path.lineTo(s*0.5f, s*0.62f); path.lineTo(s*0.28f, s*0.82f); path.close(); c.drawPath(path, p) }
            "export" -> { c.drawLine(s*0.5f, s*0.66f, s*0.5f, s*0.2f, p); path.moveTo(s*0.32f, s*0.38f); path.lineTo(s*0.5f, s*0.2f); path.lineTo(s*0.68f, s*0.38f); c.drawPath(path, p); c.drawLine(s*0.22f, s*0.78f, s*0.78f, s*0.78f, p) }
            "more" -> { c.drawCircle(s*0.5f, s*0.26f, s*0.07f, f); c.drawCircle(s*0.5f, s*0.5f, s*0.07f, f); c.drawCircle(s*0.5f, s*0.74f, s*0.07f, f) }
            "check" -> { path.moveTo(s*0.2f, s*0.52f); path.lineTo(s*0.42f, s*0.74f); path.lineTo(s*0.82f, s*0.26f); c.drawPath(path, p) }
        }
        return BitmapDrawable(resources, bmp)
    }

    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                crashFile.writeText("Thread: ${t.name}\n$sw")
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    private fun showExitReportIfAny() {
        try {
            val sb = StringBuilder()
            if (crashFile.exists() && crashFile.length() > 0L) sb.append("[JAVA CRASH]\n").append(crashFile.readText().take(5000)).append("\n\n")
            var newTs = prefs.getLong("last_exit_ts", 0L)
            if (Build.VERSION.SDK_INT >= 30) {
                (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)?.// disabled on launch: getHistoricalProcessExitReasons(packageName, 0, 5)?.firstOrNull {
                    val r = it.reason
                    r != ApplicationExitInfo.REASON_USER_REQUESTED && r != ApplicationExitInfo.REASON_EXIT_SELF &&
                        r != 11 && r != 15 && r != 16 && it.timestamp > newTs
                }?.let { info ->
                    newTs = info.timestamp
                    sb.append("[OS EXIT]\nReason: ${info.reason}\nWhen: ${Date(info.timestamp)}\nPSS: ${info.pss / 1024}MB, RSS: ${info.rss / 1024}MB\nDesc: ${info.description}\n")
                }
            }
            if (sb.isEmpty()) return
            val report = sb.toString(); val saveTs = newTs
            val tv = TextView(this).apply { text = report; textSize = 11f; setPadding(24, 16, 24, 16); setTextIsSelectable(true) }
            AlertDialog.Builder(this).setTitle("/* suppressed on launch 
Previous Exit Report").setView(ScrollView(this).apply { addView(tv) })
                .setPositiveButton("Copy") { _, _ ->
                    (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("ExitReport", report))
                    prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete()
                }
                .setNegativeButton("Close") { _, _ ->
                    prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete()
                }.show()
 */ android.util.Log.w("PDFiumPro", "Previous Exit Report suppressed on launch")
        } catch (_: Throwable) {}
    }
}

