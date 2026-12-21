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
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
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

class MainActivity : Activity() {

    private lateinit var pdfView: TiledPdfView
    private lateinit var row1: LinearLayout
    private lateinit var row2: LinearLayout
    private lateinit var sizePanel: LinearLayout
    private lateinit var cropBar: LinearLayout
    private lateinit var spacer: View
    private lateinit var libBtn: Button
    private lateinit var cropBtn: Button
    private lateinit var stylusBtn: Button
    private lateinit var undoBtn: Button
    private lateinit var moveBtn: Button
    private lateinit var inkBtn: Button
    private lateinit var sizeToggleBtn: Button
    private lateinit var hlBtn: Button
    private lateinit var rbBtn: Button
    private lateinit var laserBtn: Button
    private lateinit var imgBtn: Button
    private lateinit var txtBtn: Button
    private lateinit var erBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var statsBtn: Button
    private lateinit var pageBtn: TextView
    private lateinit var sizeVal: TextView
    private lateinit var sizeSeek: SeekBar

    private val colorDots = ArrayList<View>()
    private val allBtns = ArrayList<Button>()
    private val toolBtns = ArrayList<Button>()
    private lateinit var libraryDir: File
    private lateinit var stickerDir: File
    private lateinit var crashFile: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        crashFile = File(filesDir, "last_crash.txt")
        installCrashLogger()
        requestWindowFeature(Window.FEATURE_NO_TITLE)

        libraryDir = File(filesDir, "library").apply { if (!exists()) mkdirs() }
        stickerDir = File(libraryDir, "stickers").apply { if (!exists()) mkdirs() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }
        libBtn = makeTopBtn("📚", "#2563EB") { showLibraryDialog() }
        pageBtn = TextView(this).apply {
            text = "0 / 0"; setTextColor(Color.WHITE)
            setOnClickListener { showJumpDialog() }
        }
        spacer = View(this)
        laserBtn = makeToolBtn("✨") {
            pdfView.clearSelection()
            if (pdfView.currentTool == AnnotationStore.TOOL_LASER) showLaserTimerDialog()
            else { pdfView.currentTool = AnnotationStore.TOOL_LASER; cropBar.visibility = View.GONE; syncSlider(); highlightTool(laserBtn) }
        }
        cropBtn = makeTopBtn("✂️", "#0284C7") {
            pdfView.clearSelection(); pdfView.currentTool = AnnotationStore.TOOL_CROP
            pdfView.clearCrop(); sizePanel.visibility = View.GONE; cropBar.visibility = View.VISIBLE; highlightTool(null)
        }
        stylusBtn = makeTopBtn("✏️", "#334155") {
            pdfView.stylusOnlyMode = !pdfView.stylusOnlyMode
            stylusBtn.text = if (pdfView.stylusOnlyMode) "✏️ON" else "✏️"
            setRoundedBg(stylusBtn, if (pdfView.stylusOnlyMode) "#16A34A" else "#334155")
        }
        erBtn = makeToolBtn("🧹") {
            pdfView.clearSelection(); pdfView.currentTool = AnnotationStore.TOOL_ERASER
            cropBar.visibility = View.GONE; sizePanel.visibility = View.GONE; highlightTool(erBtn)
        }
        clearBtn = makeTopBtn("🗑️", "#991B1B") { pdfView.clearCurrentPage() }
        undoBtn = makeTopBtn("↩️", "#334155") { pdfView.undo() }
        statsBtn = makeTopBtn("📊", "#334155") { showStatsDialog() }

        root.addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val hsv = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; setBackgroundColor(Color.parseColor("#1E293B"))
        }
        row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        moveBtn = makeToolBtn("✋ Move") {
            pdfView.currentTool = AnnotationStore.TOOL_MOVE; cropBar.visibility = View.GONE
            sizePanel.visibility = View.GONE; highlightTool(moveBtn)
        }
        inkBtn = makeToolBtn("✒️ Ink") {
            pdfView.clearSelection(); pdfView.currentTool = AnnotationStore.TOOL_INK
            cropBar.visibility = View.GONE; syncSlider(); highlightTool(inkBtn)
        }

        val prefs = getSharedPreferences("pdfium_prefs", MODE_PRIVATE)
        val quickColors = intArrayOf(
            prefs.getInt("qcol_0", Color.BLACK),
            prefs.getInt("qcol_1", Color.parseColor("#1D4ED8")),
            prefs.getInt("qcol_2", Color.parseColor("#DC2626"))
        )
        for (idx in 0 until 3) {
            val dot = View(this)
            setDotBg(dot, quickColors[idx])
            dot.setOnClickListener {
                if (pdfView.currentTool == AnnotationStore.TOOL_INK && pdfView.inkColor == quickColors[idx]) {
                    showColorPickerDialog(idx, dot, quickColors, prefs)
                } else {
                    pdfView.inkColor = quickColors[idx]; pdfView.clearSelection()
                    pdfView.currentTool = AnnotationStore.TOOL_INK; syncSlider(); highlightTool(inkBtn)
                }
            }
            dot.setOnLongClickListener { showColorPickerDialog(idx, dot, quickColors, prefs); true }
            colorDots.add(dot)
        }

        sizeToggleBtn = makeTopBtn("● 2.0", "#475569") {
            syncSlider(); sizePanel.visibility = if (sizePanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        hlBtn = makeToolBtn("🖍️ HL") {
            pdfView.clearSelection(); pdfView.currentTool = AnnotationStore.TOOL_HIGHLIGHT
            cropBar.visibility = View.GONE; syncSlider(); highlightTool(hlBtn)
        }
        rbBtn = makeToolBtn("🌈 10cm") {
            pdfView.clearSelection(); pdfView.currentTool = AnnotationStore.TOOL_RAINBOW
            cropBar.visibility = View.GONE; syncSlider(); highlightTool(rbBtn)
        }
        imgBtn = makeTopBtn("🖼️ Img", "#0F766E") {
            if (pdfView.getPageCount() == 0) { Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show(); return@makeTopBtn }
            pdfView.currentTool = AnnotationStore.TOOL_MOVE; highlightTool(moveBtn)
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
            }, 102)
        }
        txtBtn = makeTopBtn("📝 Text", "#7C3AED") {
            if (pdfView.getPageCount() == 0) { Toast.makeText(this, "Pehle koi PDF open karein!", Toast.LENGTH_SHORT).show(); return@makeTopBtn }
            pdfView.currentTool = AnnotationStore.TOOL_MOVE; highlightTool(moveBtn); showTextDialog(null)
        }

        hsv.addView(row2)
        root.addView(hsv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        sizePanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 12, 18, 12); setBackgroundColor(Color.parseColor("#0F172A")); visibility = View.GONE
        }
        sizeVal = TextView(this).apply {
            text = "2.0"; setTextColor(Color.parseColor("#38BDF8")); textSize = 14f; setPadding(0, 0, 14, 0)
        }
        sizeSeek = SeekBar(this).apply { max = 45; progress = 15 }
        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (pdfView.currentTool == AnnotationStore.TOOL_HIGHLIGHT) {
                    pdfView.hlThickness = 14f + p
                    val txt = "${pdfView.hlThickness.toInt()}px"
                    sizeVal.text = txt; sizeToggleBtn.text = "● $txt"
                } else {
                    pdfView.penThickness = 0.5f + p * 0.1f
                    val txt = String.format(Locale.US, "%.1f", pdfView.penThickness)
                    sizeVal.text = txt; sizeToggleBtn.text = "● $txt"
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
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(14, 8, 14, 8); setBackgroundColor(Color.parseColor("#0C4A6E")); visibility = View.GONE
        }
        cropBar.addView(makeTopBtn("Cancel", "#475569") {
            pdfView.clearCrop(); pdfView.currentTool = AnnotationStore.TOOL_MOVE; cropBar.visibility = View.GONE; highlightTool(moveBtn)
        })
        cropBar.addView(makeTopBtn("💾 Save PNG", "#16A34A") {
            val bmp = pdfView.captureCropBitmap()
            if (bmp == null) { Toast.makeText(this, "Pehle drag karke area select karein!", Toast.LENGTH_SHORT).show(); return@makeTopBtn }
            saveBitmapToGallery(bmp)
            pdfView.clearCrop(); pdfView.currentTool = AnnotationStore.TOOL_MOVE; cropBar.visibility = View.GONE; highlightTool(moveBtn)
        })
        root.addView(cropBar)

        pdfView = TiledPdfView(this).apply {
            onPageChanged = { cur, total -> pageBtn.text = "$cur / $total" }
            onEditTextSticker = { item -> showTextDialog(item) }
        }
        root.addView(pdfView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        applyOrientationLayout(resources.configuration.orientation)
        highlightTool(moveBtn)
        setContentView(root)

        if (!handleIntent(intent)) {
            getSavedPdfs().firstOrNull()?.let { openLibraryPdf(it) }
        }
        showExitReportIfAny()
    }

    private fun applyOrientationLayout(orientation: Int) {
        val isLand = orientation == Configuration.ORIENTATION_LANDSCAPE
        row1.removeAllViews(); row2.removeAllViews()
        val padH = if (isLand) 12 else 14
        val padV = if (isLand) 6 else 12
        val dotSize = if (isLand) 42 else 54
        val txtSp = if (isLand) 11.5f else 13f

        for (b in allBtns) { b.setPadding(padH, padV, padH, padV); b.textSize = txtSp }
        pageBtn.textSize = if (isLand) 12f else 13.5f
        pageBtn.setPadding(if (isLand) 10 else 8, padV, if (isLand) 10 else 8, padV)
        for (dot in colorDots) {
            dot.layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(if (isLand) 5 else 7, 0, if (isLand) 5 else 7, 0)
            }
        }

        if (isLand) {
            row1.visibility = View.GONE; row2.setPadding(8, 4, 8, 4)
            listOf(libBtn, pageBtn, moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(sizeToggleBtn, hlBtn, rbBtn, laserBtn, imgBtn, txtBtn, erBtn, cropBtn, stylusBtn, undoBtn, clearBtn, statsBtn).forEach { row2.addView(it) }
        } else {
            row1.visibility = View.VISIBLE; row1.setPadding(8, 10, 8, 10); row2.setPadding(8, 8, 8, 8)
            row1.addView(libBtn); row1.addView(pageBtn)
            row1.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            listOf(laserBtn, cropBtn, stylusBtn, erBtn, clearBtn, undoBtn).forEach { row1.addView(it) }
            listOf(moveBtn, inkBtn).forEach { row2.addView(it) }
            colorDots.forEach { row2.addView(it) }
            listOf(sizeToggleBtn, hlBtn, rbBtn, imgBtn, txtBtn, statsBtn).forEach { row2.addView(it) }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig); applyOrientationLayout(newConfig.orientation)
    }

    override fun onResume() { super.onResume(); pdfView.onHostResume() }
    override fun onPause() { pdfView.onHostPause(); super.onPause() }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) pdfView.onTrimMemoryCritical()
    }
    override fun onDestroy() { pdfView.release(); super.onDestroy() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent) }

    private fun handleIntent(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (intent.action == Intent.ACTION_VIEW) { importAndOpenUri(uri); return true }
        return false
    }

    private fun getSavedPdfs(): Array<File> =
        libraryDir.listFiles { f -> f.isFile && f.name.lowercase(Locale.US).endsWith(".pdf") }
            ?.sortedByDescending { it.lastModified() }?.toTypedArray() ?: emptyArray()

    private fun openLibraryPdf(pdfFile: File) {
        try {
            val ok = pdfView.openPdfFile(pdfFile, File(libraryDir, pdfFile.name + ".anno"))
            Toast.makeText(this, if (ok) "Opened: ${pdfFile.name}" else "PDFium open failed", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "Open Error: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showLibraryDialog() {
        pdfView.saveNow(async = false)
        val pdfs = getSavedPdfs()
        val names = Array(pdfs.size) { i -> (if (File(libraryDir, pdfs[i].name + ".anno").exists()) "📝 " else "📄 ") + pdfs[i].name }
        val b = AlertDialog.Builder(this).setTitle("📚 Saved PDF Library (${pdfs.size})")
        if (pdfs.isEmpty()) b.setMessage("Abhi koi PDF saved nahi hai. '+ Import PDF' dabayein.")
        else b.setItems(names) { _, which -> openLibraryPdf(pdfs[which]) }
        b.setPositiveButton("+ Import PDF") { _, _ ->
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "application/pdf"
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
                        target.delete()
                        File(libraryDir, target.name + ".anno").delete()
                        File(libraryDir, target.name + ".anno.stk").delete()
                        Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                    } else {
                        val et = EditText(this).apply { setText(target.name.removeSuffix(".pdf")) }
                        AlertDialog.Builder(this).setTitle("New PDF Name").setView(et)
                            .setPositiveButton("Save") { _, _ ->
                                val clean = et.text.toString().trim().replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
                                if (clean.isNotEmpty()) {
                                    val newName = if (clean.lowercase(Locale.US).endsWith(".pdf")) clean else "$clean.pdf"
                                    val dst = File(libraryDir, newName)
                                    if (target.renameTo(dst)) {
                                        val oldA = File(libraryDir, target.name + ".anno")
                                        val oldS = File(libraryDir, target.name + ".anno.stk")
                                        if (oldA.exists()) oldA.renameTo(File(libraryDir, "$newName.anno"))
                                        if (oldS.exists()) oldS.renameTo(File(libraryDir, "$newName.anno.stk"))
                                    }
                                }
                            }.setNegativeButton("Cancel", null).show()
                    }
                }.show()
        }.setNegativeButton("Back", null).show()
    }

    private fun importAndOpenUri(uri: Uri) {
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
        if (!name.lowercase(Locale.US).endsWith(".pdf")) name += ".pdf"
        return name.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 101) importAndOpenUri(uri)
        else if (requestCode == 102) {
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
                    runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this, "Image Error: ${t.message}", Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }

    private fun showTextDialog(existing: StickerItem?) {
        val et = EditText(this).apply {
            hint = "Yahan apna note/text likhein..."; minLines = 3; gravity = Gravity.TOP or Gravity.START
            if (existing != null) setText(existing.data)
        }
        AlertDialog.Builder(this).setTitle(if (existing == null) "📝 Add Text on PDF" else "✎ Edit Text").setView(et)
            .setPositiveButton(if (existing == null) "Paste" else "Update") { _, _ ->
                val txt = et.text.toString().trim()
                if (txt.isNotEmpty()) {
                    if (existing == null) pdfView.addTextSticker(txt, pdfView.inkColor)
                    else { existing.data = txt; existing.cachedLayout = null; pdfView.markTextEdited() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showColorPickerDialog(slotIdx: Int, dotView: View, quickColors: IntArray, prefs: SharedPreferences) {
        val names = arrayOf("⬛ Black", "🔵 Royal Blue", "🔴 Red", "🟢 Green", "🟣 Purple", "🟠 Orange", "🩷 Pink", "🩵 Cyan / Sky", "🟤 Brown", "🟡 Gold / Yellow", "⚫ Dark Gray", "🟩 Teal")
        val vals = intArrayOf(Color.BLACK, Color.parseColor("#1D4ED8"), Color.parseColor("#DC2626"), Color.parseColor("#16A34A"), Color.parseColor("#9333EA"), Color.parseColor("#EA580C"), Color.parseColor("#DB2777"), Color.parseColor("#0284C7"), Color.parseColor("#78350F"), Color.parseColor("#CA8A04"), Color.parseColor("#334155"), Color.parseColor("#0F766E"))
        AlertDialog.Builder(this).setTitle("🎨 Color Choose Karein (Slot ${slotIdx + 1})").setItems(names) { _, w ->
            val chosen = vals[w]; quickColors[slotIdx] = chosen
            prefs.edit().putInt("qcol_$slotIdx", chosen).apply()
            setDotBg(dotView, chosen)
            pdfView.inkColor = chosen; pdfView.clearSelection()
            pdfView.currentTool = AnnotationStore.TOOL_INK; syncSlider(); highlightTool(inkBtn)
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showLaserTimerDialog() {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; hint = "Seconds (1 to 300)"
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
        val total = pdfView.getPageCount(); if (total == 0) return
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Page 1 to $total" }
        AlertDialog.Builder(this).setTitle("Jump to Page").setView(et)
            .setPositiveButton("Go") { _, _ -> et.text.toString().trim().toIntOrNull()?.let { pdfView.jumpToPage(it) } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showStatsDialog() {
        AlertDialog.Builder(this).setTitle("📊 Engine Health (Live)").setMessage(pdfView.getHealthReport())
            .setPositiveButton("OK", null).show()
    }

    private fun saveBitmapToGallery(bmp: Bitmap) {
        var os: OutputStream? = null
        try {
            val name = "TeachingCrop_${System.currentTimeMillis()}.png"
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TeachingPDF")
            }
            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)?.let { uri ->
                os = contentResolver.openOutputStream(uri)
                os?.let { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); Toast.makeText(this, "✅ Saved: Pictures/TeachingPDF/$name", Toast.LENGTH_SHORT).show() }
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
            sizeVal.text = txt; sizeToggleBtn.text = "● $txt"
        } else {
            sizeSeek.progress = ((pdfView.penThickness - 0.5f) * 10f).toInt().coerceIn(0, 45)
            val txt = String.format(Locale.US, "%.1f", pdfView.penThickness)
            sizeVal.text = txt; sizeToggleBtn.text = "● $txt"
        }
    }

    private fun makeTopBtn(text: String, hex: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 13f; isAllCaps = false
        setPadding(14, 12, 14, 12); minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setRoundedBg(this, hex)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }
        setOnClickListener { onClick() }
        allBtns.add(this)
    }

    private fun makeToolBtn(text: String, onClick: () -> Unit): Button = makeTopBtn(text, "#334155", onClick).also { toolBtns.add(it) }
    private fun setRoundedBg(v: View, hex: String) { v.background = GradientDrawable().apply { setColor(Color.parseColor(hex)); cornerRadius = 16f } }
    private fun setDotBg(v: View, color: Int) { v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(4, Color.WHITE) } }
    private fun highlightTool(active: Button?) { for (b in toolBtns) setRoundedBg(b, if (b === active) "#2563EB" else "#334155") }

    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { val sw = StringWriter(); e.printStackTrace(PrintWriter(sw)); crashFile.writeText("Thread: ${t.name}\n$sw") } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    private fun showExitReportIfAny() {
        try {
            val prefs = getSharedPreferences("pdfium_prefs", MODE_PRIVATE)
            val sb = StringBuilder()
            if (crashFile.exists() && crashFile.length() > 0L) sb.append("[JAVA CRASH]\n").append(crashFile.readText().take(5000)).append("\n\n")
            var newTs = prefs.getLong("last_exit_ts", 0L)
            if (Build.VERSION.SDK_INT >= 30) {
                (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)?.getHistoricalProcessExitReasons(packageName, 0, 5)?.firstOrNull {
                    val r = it.reason
                    r != ApplicationExitInfo.REASON_USER_REQUESTED && r != ApplicationExitInfo.REASON_EXIT_SELF && r != 11 && r != 15 && r != 16 && it.timestamp > newTs
                }?.let { info ->
                    newTs = info.timestamp
                    sb.append("[OS EXIT]\nReason: ${info.reason}\nWhen: ${Date(info.timestamp)}\nPSS: ${info.pss / 1024}MB, RSS: ${info.rss / 1024}MB\nDesc: ${info.description}\n")
                }
            }
            if (sb.isEmpty()) return
            val report = sb.toString(); val saveTs = newTs
            val tv = TextView(this).apply { text = report; textSize = 11f; setPadding(24, 16, 24, 16); setTextIsSelectable(true) }
            AlertDialog.Builder(this).setTitle("⚠️ Previous Exit Report").setView(ScrollView(this).apply { addView(tv) })
                .setPositiveButton("Copy") { _, _ ->
                    (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("ExitReport", report))
                    prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete()
                }.setNegativeButton("Close") { _, _ -> prefs.edit().putLong("last_exit_ts", saveTs).apply(); crashFile.delete() }.show()
        } catch (_: Throwable) {}
    }
}
