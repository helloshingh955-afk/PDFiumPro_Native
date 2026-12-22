package com.abhishek.pdfiumpro

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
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

class MainActivity : Activity() {

    private lateinit var pdfView: TiledPdfView
    private lateinit var row1Scroll: HorizontalScrollView
    private lateinit var row1: LinearLayout
    private lateinit var row2: LinearLayout
    private lateinit var sizePanel: LinearLayout
    private lateinit var cropBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var spacer: View

    private lateinit var libBtn: Button
    private lateinit var cropBtn: Button
    private lateinit var stylusBtn: Button
    private lateinit var undoBtn: Button
    private lateinit var redoBtn: Button
    private lateinit var moreBtn: Button
    private lateinit var moveBtn: Button
    private lateinit var inkBtn: Button
    private lateinit var sizeToggleBtn: Button
    private lateinit var hlBtn: Button
    private lateinit var rbBtn: Button
    private lateinit var laserBtn: Button
    private lateinit var shapeBtn: Button
    private lateinit var imgBtn: Button
    private lateinit var txtBtn: Button
    private lateinit var erBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var findBtn: Button
    private lateinit var bmBtn: Button
    private lateinit var exportBtn: Button
    private lateinit var pageBtn: TextView
    private lateinit var sizeVal: TextView
    private lateinit var searchStatus: TextView
    private lateinit var sizeSeek: SeekBar

    private val colorDots = ArrayList<View>()
    private val allBtns = ArrayList<Button>()
    private val toolBtns = ArrayList<Button>()
    private lateinit var libraryDir: File
    private lateinit var stickerDir: File
    private lateinit var crashFile: File
    private lateinit var prefs: SharedPreferences

    private var activeEraserTool = AnnotationStore.TOOL_ERASER
    private var lastShapeTool = AnnotationStore.TOOL_LINE
    private var searchHits: List<SearchHit> = emptyList()
    private var activeSearchIdx = -1
    private var activeSearchCancel: AtomicBoolean? = null
    private var activeExportCancel: AtomicBoolean? = null
    private var activeThumbCancel: AtomicBoolean? = null
    private var pendingExportPages: List<Int>? = null
    private var pendingBackupIncludePdfs = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("pdfium_prefs", MODE_PRIVATE)
        crashFile = File(filesDir, "last_crash.txt")
        installCrashLogger()
        requestWindowFeature(Window.FEATURE_NO_TITLE)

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

        libBtn = makeTopBtn("📚", "#2563EB") { showLibraryDialog() }
        pageBtn = TextView(this).apply {
            text = "0 / 0"
            setTextColor(Color.WHITE)
            setOnClickListener { showJumpDialog() }
        }
        spacer = View(this)

        laserBtn = makeToolBtn("✨") {
            pdfView.clearSelection()
            if (pdfView.currentTool == AnnotationStore.TOOL_LASER) showLaserTimerDialog()
            else {
                pdfView.currentTool = AnnotationStore.TOOL_LASER
                cropBar.visibility = View.GONE
                syncSlider()
                highlightTool(laserBtn)
            }
        }
        cropBtn = makeTopBtn("✂️", "#0284C7") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_CROP
            pdfView.clearCrop()
            sizePanel.visibility = View.GONE
            cropBar.visibility = View.VISIBLE
            highlightTool(null)
        }
        stylusBtn = makeTopBtn("✏️", "#334155") {
            pdfView.stylusOnlyMode = !pdfView.stylusOnlyMode
            stylusBtn.text = if (pdfView.stylusOnlyMode) "✏️ON" else "✏️"
            setRoundedBg(stylusBtn, if (pdfView.stylusOnlyMode) "#16A34A" else "#334155")
        }
        erBtn = makeToolBtn("🧹") {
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
        clearBtn = makeTopBtn("🗑️", "#991B1B") {
            if (pdfView.getPageCount() == 0) return@makeTopBtn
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
        undoBtn = makeTopBtn("↩️", "#334155") {
            pdfView.undo()
            updateHistoryButtons()
        }
        redoBtn = makeTopBtn("↪️", "#334155") {
            pdfView.redo()
            updateHistoryButtons()
        }
        moreBtn = makeTopBtn("⋮", "#475569") { showMoreMenuDialog() }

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

        moveBtn = makeToolBtn("✋ Move") {
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            cropBar.visibility = View.GONE
            sizePanel.visibility = View.GONE
            highlightTool(moveBtn)
        }
        inkBtn = makeToolBtn("✒️ Ink") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_INK
            cropBar.visibility = View.GONE
            syncSlider()
            highlightTool(inkBtn)
        }

        val quickColors = intArrayOf(
            prefs.getInt("qcol_0", Color.BLACK),
            prefs.getInt("qcol_1", Color.parseColor("#1D4ED8")),
            prefs.getInt("qcol_2", Color.parseColor("#DC2626"))
        )
        for (idx in 0 until 3) {
            val dot = View(this)
            setDotBg(dot, quickColors[idx])
            dot.setOnClickListener {
                if ((pdfView.currentTool == AnnotationStore.TOOL_INK || AnnotationStore.isShapeTool(pdfView.currentTool)) &&
                    pdfView.inkColor == quickColors[idx]
                ) {
                    showColorPickerDialog(idx, dot, quickColors)
                } else {
                    pdfView.inkColor = quickColors[idx]
                    pdfView.clearSelection()
                    if (!AnnotationStore.isShapeTool(pdfView.currentTool)) {
                        pdfView.currentTool = AnnotationStore.TOOL_INK
                        highlightTool(inkBtn)
                    }
                    syncSlider()
                }
            }
            dot.setOnLongClickListener { showColorPickerDialog(idx, dot, quickColors); true }
            colorDots.add(dot)
        }

        sizeToggleBtn = makeTopBtn("● 2.0", "#475569") {
            syncSlider()
            sizePanel.visibility = if (sizePanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        hlBtn = makeToolBtn("🖍️ HL") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_HIGHLIGHT
            cropBar.visibility = View.GONE
            syncSlider()
            highlightTool(hlBtn)
        }
        rbBtn = makeToolBtn("🌈 10cm") {
            pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_RAINBOW
            cropBar.visibility = View.GONE
            syncSlider()
            highlightTool(rbBtn)
        }
        shapeBtn = makeToolBtn("📐") {
            pdfView.clearSelection()
            showShapePickerDialog()
        }
        imgBtn = makeTopBtn("🖼️ Img", "#0F766E") {
            if (pdfView.getPageCount() == 0) {
                Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
                return@makeTopBtn
            }
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            highlightTool(moveBtn)
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }, 102)
        }
        txtBtn = makeTopBtn("📝 Text", "#7C3AED") {
            if (pdfView.getPageCount() == 0) {
                Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
                return@makeTopBtn
            }
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            highlightTool(moveBtn)
            showTextDialog(null)
        }
        findBtn = makeTopBtn("🔍", "#334155") { showSearchDialog() }
        bmBtn = makeTopBtn("☆", "#334155") {
            if (pdfView.getPageCount() == 0) return@makeTopBtn
            val added = pdfView.toggleBookmarkCurrentPage()
            updateBookmarkIcon()
            Toast.makeText(
                this,
                if (added) "Page ${pdfView.getCurrentPage()} bookmarked" else "Bookmark hataya",
                Toast.LENGTH_SHORT
            ).show()
        }
        bmBtn.setOnLongClickListener { showBookmarksDialog(); true }
        exportBtn = makeTopBtn("📤 PDF", "#0369A1") { showExportPdfDialog() }

        hsv.addView(row2)
        root.addView(hsv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        sizePanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 10, 18, 10)
            setBackgroundColor(Color.parseColor("#0F172A"))
            visibility = View.GONE
        }
        sizeVal = TextView(this).apply {
            text = "2.0"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 14f
            setPadding(0, 0, 14, 0)
        }
        sizeSeek = SeekBar(this).apply { max = 45; progress = 15 }
        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (pdfView.currentTool == AnnotationStore.TOOL_HIGHLIGHT) {
                    pdfView.hlThickness = 14f + p
                    val txt = "${pdfView.hlThickness.toInt()}px"
                    sizeVal.text = txt
                    sizeToggleBtn.text = "● $txt"
                } else {
                    pdfView.penThickness = 0.5f + p * 0.1f
                    val txt = String.format(Locale.US, "%.1f", pdfView.penThickness)
                    sizeVal.text = txt
                    sizeToggleBtn.text = "● $txt"
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        sizePanel.addView(sizeVal)
        sizePanel.addView(sizeSeek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sizePanel.addView(makeTopBtn("✓ Done", "#2563EB") { sizePanel.visibility = View.GONE })
        root.addView(sizePanel)

        cropBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(14, 8, 14, 8)
            setBackgroundColor(Color.parseColor("#0C4A6E"))
            visibility = View.GONE
        }
        cropBar.addView(makeTopBtn("Cancel", "#475569") {
            pdfView.clearCrop()
            pdfView.currentTool = AnnotationStore.TOOL_MOVE
            cropBar.visibility = View.GONE
            highlightTool(moveBtn)
        })
        cropBar.addView(makeTopBtn("💾 Save PNG", "#16A34A") {
            val bmp = pdfView.captureCropBitmap()
            if (bmp == null) {
                Toast.makeText(this, "Pehle drag karke area select karein!", Toast.LENGTH_SHORT).show()
                return@makeTopBtn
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
        searchBar.addView(makeTopBtn("◀", "#334155") { navigateSearchHit(-1) })
        searchBar.addView(searchStatus)
        searchBar.addView(makeTopBtn("▶", "#334155") { navigateSearchHit(1) })
        searchBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        searchBar.addView(makeTopBtn("New", "#2563EB") { showSearchDialog() })
        searchBar.addView(makeTopBtn("✕", "#991B1B") { clearSearch() })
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
        highlightTool(moveBtn)
        updateHistoryButtons()
        setContentView(root)

        if (!handleIntent(intent)) {
            openInitialPdf()
        }
        showExitReportIfAny()
    }

    private fun applyOrientationLayout(orientation: Int) {
        val isLand = orientation == Configuration.ORIENTATION_LANDSCAPE
        row1.removeAllViews()
        row2.removeAllViews()
        val padH = if (isLand) 10 else 12
        val padV = if (isLand) 6 else 10
        val dotSize = if (isLand) 40 else 50
        val txtSp = if (isLand) 11f else 12.5f

        for (b in allBtns) {
            b.setPadding(padH, padV, padH, padV)
            b.textSize = txtSp
        }
        pageBtn.textSize = if (isLand) 11.5f else 13f
        pageBtn.setPadding(if (isLand) 8 else 8, padV, if (isLand) 8 else 8, padV)
        for (dot in colorDots) {
            dot.layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(if (isLand) 4 else 6, 0, if (isLand) 4 else 6, 0)
            }
        }

        if (isLand) {
            row1Scroll.visibility = View.GONE
            row2.setPadding(8, 4, 8, 4)
            listOf(libBtn, pageBtn, moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(sizeToggleBtn, hlBtn, rbBtn, shapeBtn, laserBtn, imgBtn, txtBtn, erBtn, cropBtn, stylusBtn, undoBtn, redoBtn, clearBtn, findBtn, bmBtn, exportBtn, moreBtn).forEach {
                row2.addView(it)
            }
        } else {
            row1Scroll.visibility = View.VISIBLE
            row1.setPadding(6, 8, 6, 8)
            row2.setPadding(6, 6, 6, 6)
            row1.addView(libBtn)
            row1.addView(pageBtn)
            row1.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            listOf(laserBtn, cropBtn, stylusBtn, erBtn, undoBtn, redoBtn, clearBtn, moreBtn).forEach {
                row1.addView(it)
            }
            listOf(moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(sizeToggleBtn, hlBtn, rbBtn, shapeBtn, imgBtn, txtBtn, findBtn, bmBtn, exportBtn).forEach {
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

    // PART2_MARKER — Share (ACTION_SEND) + Open With (ACTION_VIEW) + Image Support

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
                openLibraryPdf(f)
                return
            }
        }
        getSavedPdfs().firstOrNull()?.let { openLibraryPdf(it) }
    }

    private fun getSavedPdfs(): Array<File> =
        libraryDir.listFiles { f -> f.isFile && f.name.lowercase(Locale.US).endsWith(".pdf") }
            ?.sortedByDescending { f -> prefs.getLong("opened_${f.name}", f.lastModified()) }
            ?.toTypedArray() ?: emptyArray()

    private fun openLibraryPdf(pdfFile: File) {
        try {
            clearSearch()
            val ok = pdfView.openPdfFile(pdfFile, File(libraryDir, pdfFile.name + ".anno"))
            if (ok) {
                prefs.edit()
                    .putString("last_opened_pdf", pdfFile.name)
                    .putLong("opened_${pdfFile.name}", System.currentTimeMillis())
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

    private fun showMoreMenuDialog() {
        val items = arrayOf(
            "🔍 Search PDF Text",
            "📑 Chapter Index (TOC)",
            if (pdfView.isCurrentPageBookmarked()) "★ Remove Bookmark (Page ${pdfView.getCurrentPage()})" else "☆ Bookmark Current Page",
            "📌 View Saved Bookmarks",
            "🗂️ Thumbnail Grid View",
            "➕ Add Blank / Ruled / Grid Page",
            "🌗 Reading Mode",
            "📤 Export Annotated PDF",
            "💾 Backup & Restore Notes",
            "📊 Engine Health Stats"
        )
        AlertDialog.Builder(this)
            .setTitle("PDFium Pro v3.0")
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
                    7 -> showExportPdfDialog()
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
        erBtn.text = if (tool == AnnotationStore.TOOL_PARTIAL_ERASER) "🧹✂" else "🧹"
        cropBar.visibility = View.GONE
        sizePanel.visibility = View.GONE
        highlightTool(erBtn)
    }

    private fun showEraserPickerDialog() {
        val opts = arrayOf("🧹 Whole-Stroke Eraser (Fast)", "🧹✂ Partial Area Eraser")
        AlertDialog.Builder(this)
            .setTitle("Eraser Mode")
            .setItems(opts) { _, which ->
                activateEraser(if (which == 1) AnnotationStore.TOOL_PARTIAL_ERASER else AnnotationStore.TOOL_ERASER)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showShapePickerDialog() {
        val names = arrayOf("━ Line", "➔ Arrow", "▭ Rectangle", "◯ Circle")
        val tools = intArrayOf(
            AnnotationStore.TOOL_LINE,
            AnnotationStore.TOOL_ARROW,
            AnnotationStore.TOOL_RECT,
            AnnotationStore.TOOL_CIRCLE
        )
        val icons = arrayOf("━", "➔", "▭", "◯")
        AlertDialog.Builder(this)
            .setTitle("📐 Shapes")
            .setItems(names) { _, which ->
                lastShapeTool = tools[which]
                pdfView.currentTool = lastShapeTool
                shapeBtn.text = icons[which]
                cropBar.visibility = View.GONE
                syncSlider()
                highlightTool(shapeBtn)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddBlankPageDialog() {
        if (pdfView.getPageCount() == 0) {
            Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val names = arrayOf("⬜ Plain White Page", "📝 Ruled Lines Page", "🧮 Math Grid Page")
        val styles = intArrayOf(
            AnnotationStore.BLANK_PLAIN,
            AnnotationStore.BLANK_RULED,
            AnnotationStore.BLANK_GRID
        )
        AlertDialog.Builder(this)
            .setTitle("➕ Add Blank Page (at End)")
            .setItems(names) { _, which ->
                pdfView.addBlankPage(styles[which])
                pdfView.jumpToPage(pdfView.getPageCount())
                Toast.makeText(this, "Blank page added (${pdfView.getExtraBlankPages()} total)", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showReadingModeDialog() {
        val cur = pdfView.getReadingMode()
        val names = arrayOf("☀️ Normal", "📜 Sepia / Eye Care", "🌙 Dark / Night")
        AlertDialog.Builder(this)
            .setTitle("🌗 Reading Mode")
            .setSingleChoiceItems(names, cur.coerceIn(0, 2)) { dlg, which ->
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
        val labels = Array(bms.size) { i -> "★ Page ${bms[i] + 1}" }
        AlertDialog.Builder(this)
            .setTitle("📌 Bookmarks (${bms.size})")
            .setItems(labels) { _, which -> pdfView.jumpToPage(bms[which] + 1) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showOutlineDialog() {
        if (pdfView.getPdfPageCount() == 0) {
            Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val (dlg, _, _) = showProgressDialog("Chapter Index load ho raha hai...", 0) {}
        Thread {
            val outline = try { pdfView.getOutlineSafe() } catch (_: Throwable) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (outline.isEmpty()) {
                    Toast.makeText(this, "Is PDF me clickable Index (Outline) nahi hai", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val labels = Array(outline.size) { i ->
                    val it = outline[i]
                    "${"  ".repeat(it.depth.coerceIn(0, 5))}${it.title}  (p.${it.pageIdx + 1})"
                }
                AlertDialog.Builder(this)
                    .setTitle("📑 Chapter Index (${outline.size})")
                    .setItems(labels) { _, which -> pdfView.jumpToPage(outline[which].pageIdx + 1) }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }.start()
    }

    private fun showSearchDialog() {
        if (pdfView.getPdfPageCount() == 0) {
            Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val et = EditText(this).apply { hint = "Search text..." }
        AlertDialog.Builder(this)
            .setTitle("🔍 Search PDF")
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
        val (dlg, pb, status) = showProgressDialog("Searching \"$query\"...", total) {
            cancelled.set(true)
        }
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
                            status.text = "Page ${p + 1} / $total  |  Found: ${hits.size}"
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
        if (total == 0) {
            Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val windowSize = 24
        val anchor = if (startPageOverride >= 0) startPageOverride else (pdfView.getCurrentPage() - 1)
        val startIdx = (anchor / windowSize) * windowSize
        val endIdx = minOf(total, startIdx + windowSize)
        val cols = 3

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
        }
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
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

        val dlg = AlertDialog.Builder(this)
            .setTitle("🗂️ Pages ${startIdx + 1}–$endIdx / $total")
            .setView(container)
            .setNegativeButton("Close", null)
            .create()

        if (startIdx > 0) {
            navRow.addView(Button(this).apply {
                text = "◀ Prev"; isAllCaps = false
                setOnClickListener { dlg.dismiss(); showThumbnailGridDialog(startIdx - windowSize) }
            })
        }
        if (endIdx < total) {
            navRow.addView(Button(this).apply {
                text = "Next ▶"; isAllCaps = false
                setOnClickListener { dlg.dismiss(); showThumbnailGridDialog(endIdx) }
            })
        }

        for (pIdx in startIdx until endIdx) {
            val (pw, ph) = pdfView.getPagePtsSize(pIdx)
            val aspect = (ph / pw.coerceAtLeast(1f)).coerceIn(0.45f, 2.0f)
            val bw = 160
            val bh = (bw * aspect).toInt().coerceIn(90, 260)

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(6, 6, 6, 8)
                background = GradientDrawable().apply {
                    setColor(if (pIdx == pdfView.getCurrentPage() - 1) Color.parseColor("#DBEAFE") else Color.parseColor("#F1F5F9"))
                    cornerRadius = 10f
                    setStroke(if (pIdx == pdfView.getCurrentPage() - 1) 4 else 1, Color.parseColor("#2563EB"))
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cellW
                    setMargins(6, 6, 6, 6)
                }
                setOnClickListener {
                    pdfView.jumpToPage(pIdx + 1)
                    dlg.dismiss()
                }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (cellW * 1.25f).toInt().coerceIn(130, 240))
            }
            val lbl = TextView(this).apply {
                text = "${pIdx + 1}"
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            card.addView(iv)
            card.addView(lbl)
            grid.addView(card)
            thumbViews.add(iv)
            jobs.add(Triple(pIdx, iv, bw to bh))
        }

        dlg.setOnDismissListener {
            cancelled.set(true)
            for (iv in thumbViews) iv.setImageDrawable(null)
            thumbViews.clear()
        }
        dlg.show()

        Thread {
            for ((pIdx, iv, size) in jobs) {
                if (cancelled.get()) break
                val bmp = try {
                    Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) { break }
                val ok = try {
                    pdfView.renderPageSafe(pIdx, size.first, size.second, bmp)
                } catch (_: Throwable) { false }
                if (ok && !cancelled.get()) {
                    runOnUiThread {
                        if (!cancelled.get() && dlg.isShowing) iv.setImageBitmap(bmp)
                    }
                } else {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
        }.start()
    }

    private fun showExportPdfDialog() {
        val total = pdfView.getPageCount()
        if (total == 0) {
            Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show()
            return
        }
        pdfView.saveNow(async = false)
        val annoPages = pdfView.getAnnotatedPageIndices()
        val opts = arrayOf(
            "Current Page Only (Page ${pdfView.getCurrentPage()})",
            "Annotated Pages Only (${annoPages.size} pages)",
            "All Pages ($total pages)",
            "Custom Page Range (e.g. 1-10)"
        )
        AlertDialog.Builder(this)
            .setTitle("📤 Export Annotated PDF")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> launchExportPicker(listOf(pdfView.getCurrentPage() - 1))
                    1 -> {
                        if (annoPages.isEmpty()) Toast.makeText(this, "Koi annotated page nahi mila", Toast.LENGTH_SHORT).show()
                        else launchExportPicker(annoPages)
                    }
                    2 -> launchExportPicker((0 until total).toList())
                    3 -> {
                        val et = EditText(this).apply { hint = "1-10 ya 2, 5, 8 (max $total)" }
                        AlertDialog.Builder(this)
                            .setTitle("Custom Page Range")
                            .setView(et)
                            .setPositiveButton("Export") { _, _ ->
                                val parsed = parsePageRange(et.text.toString(), total)
                                if (parsed.isEmpty()) Toast.makeText(this, "Valid page range daalein", Toast.LENGTH_SHORT).show()
                                else launchExportPicker(parsed)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun parsePageRange(spec: String, total: Int): List<Int> {
        val out = LinkedHashSet<Int>()
        for (part in spec.split(",")) {
            val t = part.trim()
            if (t.isEmpty()) continue
            if (t.contains("-")) {
                val bounds = t.split("-")
                if (bounds.size == 2) {
                    val a = bounds[0].trim().toIntOrNull()
                    val b = bounds[1].trim().toIntOrNull()
                    if (a != null && b != null) {
                        val lo = minOf(a, b).coerceIn(1, total)
                        val hi = maxOf(a, b).coerceIn(1, total)
                        for (p in lo..hi) out.add(p - 1)
                    }
                }
            } else {
                t.toIntOrNull()?.let { if (it in 1..total) out.add(it - 1) }
            }
        }
        return out.toList()
    }

    private fun launchExportPicker(pages: List<Int>) {
        pendingExportPages = pages
        val base = pdfView.getCurrentPdfName().removeSuffix(".pdf").ifEmpty { "PDFiumPro" }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            putExtra(Intent.EXTRA_TITLE, "${base}_annotated.pdf")
        }, 103)
    }

    private fun startExportToUri(uri: Uri) {
        val pages = pendingExportPages ?: pdfView.getAnnotatedPageIndices()
        pendingExportPages = null
        if (pages.isEmpty()) return
        val snapshots = pdfView.buildExportSnapshots(pages)
        val cancelled = AtomicBoolean(false)
        activeExportCancel?.set(true)
        activeExportCancel = cancelled
        val (dlg, pb, status) = showProgressDialog("Exporting PDF (${snapshots.size} pages)...", snapshots.size) {
            cancelled.set(true)
        }
        Thread {
            var ok = false
            var errMsg: String? = null
            try {
                val os = contentResolver.openOutputStream(uri) ?: throw Exception("Output stream open nahi hua")
                os.use { out ->
                    ok = PdfExporter.exportSnapshots(pdfView, snapshots, out, cancelled) { done, tot ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                pb.progress = done
                                status.text = "Page $done / $tot"
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                errMsg = t.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (ok && !cancelled.get()) {
                    AlertDialog.Builder(this)
                        .setTitle("✅ PDF Exported")
                        .setMessage("${snapshots.size} pages save ho gaye.")
                        .setPositiveButton("Share") { _, _ ->
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(share, "Share Annotated PDF"))
                        }
                        .setNegativeButton("Done", null)
                        .show()
                } else {
                    Toast.makeText(
                        this,
                        if (cancelled.get()) "Export cancelled" else "Export failed: ${errMsg ?: "error"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun showBackupDialog() {
        val opts = arrayOf(
            "💾 Backup Notes Only (.anno / .stk / colors)",
            "📦 Backup Full Library (PDFs + Notes + Stickers)",
            "♻️ Restore from Backup ZIP"
        )
        AlertDialog.Builder(this)
            .setTitle("💾 Backup & Restore")
            .setItems(opts) { _, which ->
                if (which == 2) {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }, 105)
                } else {
                    pdfView.saveNow(async = false)
                    pendingBackupIncludePdfs = (which == 1)
                    val title = if (pendingBackupIncludePdfs) "PDFiumPro_Full_Backup.zip" else "PDFiumPro_Notes_Backup.zip"
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, title)
                    }, 104)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startBackupToUri(uri: Uri) {
        val includePdfs = pendingBackupIncludePdfs
        val (dlg, _, status) = showProgressDialog(if (includePdfs) "Full backup ban raha hai..." else "Notes backup ban raha hai...", 0) {}
        Thread {
            var errMsg: String? = null
            try {
                val os = contentResolver.openOutputStream(uri) ?: throw Exception("File open nahi hui")
                os.use { out ->
                    BackupManager.backupToStream(libraryDir, stickerDir, prefs, includePdfs, out) { msg ->
                        runOnUiThread { if (!isFinishing && !isDestroyed) status.text = msg }
                    }
                }
            } catch (t: Throwable) {
                errMsg = t.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                Toast.makeText(
                    this,
                    if (errMsg == null) "✅ Backup ZIP saved!" else "Backup Error: $errMsg",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun startRestoreFromUri(uri: Uri) {
        val (dlg, _, _) = showProgressDialog("Restore ho raha hai...", 0) {}
        Thread {
            var count = 0
            var errMsg: String? = null
            try {
                val ins = contentResolver.openInputStream(uri) ?: throw Exception("ZIP read nahi hui")
                ins.use { input ->
                    count = BackupManager.restoreFromStream(libraryDir, stickerDir, prefs, input)
                }
            } catch (t: Throwable) {
                errMsg = t.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (errMsg == null) {
                    Toast.makeText(this, "✅ Restored $count files!", Toast.LENGTH_LONG).show()
                    val cur = pdfView.getCurrentPdfName()
                    if (cur.isNotEmpty() && File(libraryDir, cur).exists()) {
                        openLibraryPdf(File(libraryDir, cur))
                    } else {
                        openInitialPdf()
                    }
                } else {
                    Toast.makeText(this, "Restore Error: $errMsg", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showLibraryDialog() {
        pdfView.saveNow(async = false)
        val pdfs = getSavedPdfs()
        val names = Array(pdfs.size) { i ->
            (if (File(libraryDir, pdfs[i].name + ".anno").exists()) "📝 " else "📄 ") + pdfs[i].name
        }
        val b = AlertDialog.Builder(this).setTitle("📚 Saved PDF Library (${pdfs.size})")
        if (pdfs.isEmpty()) b.setMessage("Abhi koi PDF saved nahi hai. '+ Import PDF / Image' dabayein.")
        else b.setItems(names) { _, which -> openLibraryPdf(pdfs[which]) }
        b.setPositiveButton("+ Import PDF / Img") { _, _ ->
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*"))
            }, 101)
        }
        if (pdfs.isNotEmpty()) b.setNeutralButton("Manage") { _, _ -> showManageLibraryDialog(pdfs, names) }
        b.setNegativeButton("Close", null).show()
    }

    private fun showManageLibraryDialog(pdfs: Array<File>, names: Array<String>) {
        AlertDialog.Builder(this).setTitle("Rename / Delete PDF").setItems(names) { _, idx ->
            val target = pdfs[idx]
            AlertDialog.Builder(this).setTitle(target.name)
                .setItems(arrayOf("✏️ Rename", "🗑️ Delete")) { _, act ->
                    if (act == 1) {
                        val oldName = target.name
                        target.delete()
                        File(libraryDir, "$oldName.anno").delete()
                        File(libraryDir, "$oldName.anno.stk").delete()
                        val ed = prefs.edit().remove("opened_$oldName")
                        if (prefs.getString("last_opened_pdf", null) == oldName) ed.remove("last_opened_pdf")
                        ed.apply()
                        Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    } else {
                        val oldName = target.name
                        val et = EditText(this).apply { setText(oldName.removeSuffix(".pdf")) }
                        AlertDialog.Builder(this).setTitle("New PDF Name").setView(et)
                            .setPositiveButton("Save") { _, _ ->
                                val clean = et.text.toString().trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
                                if (clean.isNotEmpty()) {
                                    val newName = if (clean.lowercase(Locale.US).endsWith(".pdf")) clean else "$clean.pdf"
                                    val dst = File(libraryDir, newName)
                                    if (target.renameTo(dst)) {
                                        val oldA = File(libraryDir, "$oldName.anno")
                                        val oldS = File(libraryDir, "$oldName.anno.stk")
                                        if (oldA.exists()) oldA.renameTo(File(libraryDir, "$newName.anno"))
                                        if (oldS.exists()) oldS.renameTo(File(libraryDir, "$newName.anno.stk"))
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

    // PDF ya Image dono ko handle karta hai: Image ko high-quality PDF page bana kar TiledPdfView me kholta hai
    private fun importAndOpenUri(uri: Uri) {
        if (isImageUri(uri)) {
            Toast.makeText(this, "Image load ho rahi hai (edit & annotate ready)...", Toast.LENGTH_SHORT).show()
            val fname = getFileNameFromUri(uri)
            val dest = File(libraryDir, fname)
            Thread {
                val tmpImg = File(cacheDir, "share_img_${System.currentTimeMillis()}.tmp")
                val tmpPdf = File(libraryDir, "$fname.part")
                var bmp: Bitmap? = null
                var doc: PdfDocument? = null
                try {
                    contentResolver.openInputStream(uri)?.use { ins ->
                        FileOutputStream(tmpImg).use { fos -> ins.copyTo(fos, 32768); fos.flush() }
                    } ?: throw Exception("Image read nahi hui")

                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(tmpImg.absolutePath, bounds)
                    var sample = 1
                    val maxDim = 2400
                    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                        sample *= 2
                    }
                    bmp = BitmapFactory.decodeFile(
                        tmpImg.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    ) ?: throw Exception("Image decode nahi hui")

                    doc = PdfDocument()
                    val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create()
                    val page = doc.startPage(pageInfo)
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bmp, 0f, 0f, null)
                    doc.finishPage(page)

                    FileOutputStream(tmpPdf).use { fos -> doc.writeTo(fos); fos.flush() }
                    if (dest.exists()) dest.delete()
                    if (!tmpPdf.renameTo(dest)) throw Exception("Save failed")

                    runOnUiThread { if (!isFinishing && !isDestroyed) openLibraryPdf(dest) }
                } catch (t: Throwable) {
                    if (tmpPdf.exists()) tmpPdf.delete()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) Toast.makeText(this, "Image Error: ${t.message}", Toast.LENGTH_LONG).show()
                    }
                } finally {
                    try { doc?.close() } catch (_: Throwable) {}
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    if (tmpImg.exists()) tmpImg.delete()
                }
            }.start()
            return
        }

        Toast.makeText(this, "PDF import ho raha hai...", Toast.LENGTH_SHORT).show()
        val fname = getFileNameFromUri(uri)
        val dest = File(libraryDir, fname)
        Thread {
            try {
                if (!dest.exists() || dest.length() == 0L) {
                    val tmp = File(libraryDir, "$fname.part")
                    contentResolver.openInputStream(uri)?.use { ins ->
                        FileOutputStream(tmp).use { fos -> ins.copyTo(fos, 32768); fos.flush() }
                    } ?: throw Exception("File read nahi hui")
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) throw Exception("Save failed")
                }
                runOnUiThread { if (!isFinishing && !isDestroyed) openLibraryPdf(dest) }
            } catch (t: Throwable) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) Toast.makeText(this, "Open Error: ${t.message}", Toast.LENGTH_LONG).show()
                }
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
        if (dot > 0) {
            val ext = name.substring(dot).lowercase(Locale.US)
            if (ext in listOf(".jpg", ".jpeg", ".png", ".webp", ".bmp")) {
                name = name.substring(0, dot) + ".pdf"
            }
        }
        if (!name.lowercase(Locale.US).endsWith(".pdf")) name += ".pdf"
        return name.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            101 -> importAndOpenUri(uri)
            102 -> {
                Thread {
                    val imgOut = File(stickerDir, "img_${System.currentTimeMillis()}.img")
                    val tmp = File(stickerDir, "img_tmp_${System.currentTimeMillis()}.part")
                    try {
                        contentResolver.openInputStream(uri)?.use { ins: InputStream ->
                            FileOutputStream(tmp).use { fos -> ins.copyTo(fos, 16384); fos.flush() }
                        } ?: throw Exception("Image read nahi hui")
                        if (!tmp.renameTo(imgOut)) throw Exception("Image save failed")
                        runOnUiThread { if (!isFinishing && !isDestroyed) pdfView.addImageSticker(imgOut.absolutePath) }
                    } catch (t: Throwable) {
                        if (tmp.exists()) tmp.delete()
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) Toast.makeText(this, "Image Error: ${t.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            103 -> startExportToUri(uri)
            104 -> startBackupToUri(uri)
            105 -> startRestoreFromUri(uri)
        }
    }

    private fun showTextDialog(existing: StickerItem?) {
        val et = EditText(this).apply {
            hint = "Yahan apna note/text likhein..."
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            if (existing != null) setText(existing.data)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "📝 Add Text on PDF" else "✎ Edit Text")
            .setView(et)
            .setPositiveButton(if (existing == null) "Paste" else "Update") { _, _ ->
                val txt = et.text.toString().trim()
                if (txt.isNotEmpty()) {
                    if (existing == null) pdfView.addTextSticker(txt, pdfView.inkColor)
                    else { existing.data = txt; existing.cachedLayout = null; pdfView.markTextEdited() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showColorPickerDialog(slotIdx: Int, dotView: View, quickColors: IntArray) {
        val names = arrayOf("⬛ Black", "🔵 Royal Blue", "🔴 Red", "🟢 Green", "🟣 Purple", "🟠 Orange", "🩷 Pink", "🩵 Cyan / Sky", "🟤 Brown", "🟡 Gold / Yellow", "⚫ Dark Gray", "🟩 Teal")
        val vals = intArrayOf(Color.BLACK, Color.parseColor("#1D4ED8"), Color.parseColor("#DC2626"), Color.parseColor("#16A34A"), Color.parseColor("#9333EA"), Color.parseColor("#EA580C"), Color.parseColor("#DB2777"), Color.parseColor("#0284C7"), Color.parseColor("#78350F"), Color.parseColor("#CA8A04"), Color.parseColor("#334155"), Color.parseColor("#0F766E"))
        AlertDialog.Builder(this).setTitle("🎨 Color Choose Karein (Slot ${slotIdx + 1})").setItems(names) { _, w ->
            val chosen = vals[w]
            quickColors[slotIdx] = chosen
            prefs.edit().putInt("qcol_$slotIdx", chosen).apply()
            setDotBg(dotView, chosen)
            pdfView.inkColor = chosen
            pdfView.clearSelection()
            if (!AnnotationStore.isShapeTool(pdfView.currentTool)) {
                pdfView.currentTool = AnnotationStore.TOOL_INK
                highlightTool(inkBtn)
            }
            syncSlider()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showLaserTimerDialog() {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Seconds (1 to 300)"
            setText((pdfView.laserDurationMs / 1000L).toString())
        }
        AlertDialog.Builder(this).setTitle("Laser Duration (Seconds)").setView(et)
            .setPositiveButton("Set") { _, _ ->
                et.text.toString().trim().toIntOrNull()?.coerceIn(1, 300)?.let { sec ->
                    pdfView.laserDurationMs = sec * 1000L
                    Toast.makeText(this, "Laser: ${sec}s", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showJumpDialog() {
        val total = pdfView.getPageCount()
        if (total == 0) return
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Page 1 to $total" }
        AlertDialog.Builder(this).setTitle("Jump to Page").setView(et)
            .setPositiveButton("Go") { _, _ -> et.text.toString().trim().toIntOrNull()?.let { pdfView.jumpToPage(it) } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showStatsDialog() {
        val rep = pdfView.getHealthReport()
        AlertDialog.Builder(this)
            .setTitle("📊 Engine Health (Live)")
            .setMessage(rep)
            .setPositiveButton("OK", null)
            .setNeutralButton("Copy") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("HealthReport", rep))
            }
            .show()
    }

    private fun showProgressDialog(title: String, maxVal: Int, onCancel: () -> Unit): Triple<AlertDialog, ProgressBar, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 28, 40, 12)
        }
        val status = TextView(this).apply {
            text = "Please wait..."
            textSize = 13f
            setPadding(0, 0, 0, 14)
        }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            if (maxVal <= 0) isIndeterminate = true else { isIndeterminate = false; max = maxVal; progress = 0 }
        }
        box.addView(status)
        box.addView(pb)
        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> onCancel() }
            .create()
        dlg.show()
        return Triple(dlg, pb, status)
    }

    private fun saveBitmapToGallery(bmp: Bitmap) {
        var os: OutputStream? = null
        try {
            val name = "TeachingCrop_${System.currentTimeMillis()}.png"
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TeachingPDF")
            }
            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)?.let { uri ->
                os = contentResolver.openOutputStream(uri)
                os?.let {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                    Toast.makeText(this, "✅ Saved: Pictures/TeachingPDF/$name", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (t: Throwable) {
            Toast.makeText(this, "❌ Save Error: ${t.message}", Toast.LENGTH_LONG).show()
        } finally {
            try { os?.close() } catch (_: Throwable) {}
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun syncSlider() {
        if (pdfView.currentTool == AnnotationStore.TOOL_HIGHLIGHT) {
            sizeSeek.progress = (pdfView.hlThickness - 14f).toInt().coerceIn(0, 45)
            val txt = "${pdfView.hlThickness.toInt()}px"
            sizeVal.text = txt
            sizeToggleBtn.text = "● $txt"
        } else {
            sizeSeek.progress = ((pdfView.penThickness - 0.5f) * 10f).toInt().coerceIn(0, 45)
            val txt = String.format(Locale.US, "%.1f", pdfView.penThickness)
            sizeVal.text = txt
            sizeToggleBtn.text = "● $txt"
        }
    }

    private fun updateHistoryButtons() {
        if (!::undoBtn.isInitialized || !::redoBtn.isInitialized) return
        val u = pdfView.canUndo()
        val r = pdfView.canRedo()
        undoBtn.isEnabled = u; undoBtn.alpha = if (u) 1f else 0.45f
        redoBtn.isEnabled = r; redoBtn.alpha = if (r) 1f else 0.45f
    }

    private fun updateBookmarkIcon() {
        if (!::bmBtn.isInitialized) return
        bmBtn.text = if (pdfView.isCurrentPageBookmarked()) "★" else "☆"
    }

    private fun makeTopBtn(text: String, hex: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 12.5f
        isAllCaps = false
        setPadding(12, 10, 12, 10)
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setRoundedBg(this, hex)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(3, 0, 3, 0)
        }
        setOnClickListener { onClick() }
        allBtns.add(this)
    }

    private fun makeToolBtn(text: String, onClick: () -> Unit): Button =
        makeTopBtn(text, "#334155", onClick).also { toolBtns.add(it) }

    private fun setRoundedBg(v: View, hex: String) {
        v.background = GradientDrawable().apply { setColor(Color.parseColor(hex)); cornerRadius = 16f }
    }

    private fun setDotBg(v: View, color: Int) {
        v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(4, Color.WHITE) }
    }

    private fun highlightTool(active: Button?) {
        for (b in toolBtns) setRoundedBg(b, if (b === active) "#2563EB" else "#334155")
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
            if (crashFile.exists() && crashFile.length() > 0L) {
                sb.append("[JAVA CRASH]\n").append(crashFile.readText().take(5000)).append("\n\n")
            }
            var newTs = prefs.getLong("last_exit_ts", 0L)
            if (Build.VERSION.SDK_INT >= 30) {
                (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)?.getHistoricalProcessExitReasons(packageName, 0, 5)?.firstOrNull {
                    val r = it.reason
                    r != ApplicationExitInfo.REASON_USER_REQUESTED && r != ApplicationExitInfo.REASON_EXIT_SELF &&
                        r != 11 && r != 15 && r != 16 && it.timestamp > newTs
                }?.let { info ->
                    newTs = info.timestamp
                    sb.append("[OS EXIT]\nReason: ${info.reason}\nWhen: ${Date(info.timestamp)}\nPSS: ${info.pss / 1024}MB, RSS: ${info.rss / 1024}MB\nDesc: ${info.description}\n")
                }
            }
            if (sb.isEmpty()) return
            val report = sb.toString()
            val saveTs = newTs
            val tv = TextView(this).apply {
                text = report; textSize = 11f; setPadding(24, 16, 24, 16); setTextIsSelectable(true)
            }
            AlertDialog.Builder(this).setTitle("⚠️ Previous Exit Report").setView(ScrollView(this).apply { addView(tv) })
                .setPositiveButton("Copy") { _, _ ->
                    (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("ExitReport", report))
                    prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete()
                }
                .setNegativeButton("Close") { _, _ ->
                    prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete()
                }.show()
        } catch (_: Throwable) {}
    }
}
