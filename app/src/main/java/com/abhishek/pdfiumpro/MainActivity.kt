package com.abhishek.pdfiumpro

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

class MainActivity : Activity() {

    private lateinit var pdfView: TiledPdfView
    private lateinit var pageBtn: TextView
    private lateinit var healthTv: TextView
    private lateinit var crashFile: File
    private val uiHandler = Handler(Looper.getMainLooper())
    private val healthTick = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                healthTv.text = pdfView.getHealthLine()
                uiHandler.postDelayed(this, 3000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        crashFile = File(filesDir, "last_crash.txt")
        installCrashLogger()
        requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 10, 12, 10)
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val openBtn = Button(this).apply {
            text = "Open PDF"
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 13f
            setPadding(24, 12, 24, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 16f
            }
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(i, 101)
            }
        }

        pageBtn = TextView(this).apply {
            text = "0 / 0"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(20, 10, 16, 10)
            setOnClickListener { showJumpDialog() }
        }

        healthTv = TextView(this).apply {
            text = "Native:0MB"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 10.5f
            gravity = Gravity.END
        }

        topBar.addView(openBtn)
        topBar.addView(pageBtn)
        topBar.addView(healthTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        pdfView = TiledPdfView(this).apply {
            onPageChanged = { cur, total -> pageBtn.text = "$cur / $total" }
        }
        root.addView(pdfView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (!handleIntent(intent)) {
            val saved = getSharedPreferences("pdfium_prefs", MODE_PRIVATE).getString("last_uri", null)
            if (!saved.isNullOrEmpty()) openPdfUri(Uri.parse(saved), saveUri = false)
        }
        showExitReportIfAny()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(healthTick)
        uiHandler.post(healthTick)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(healthTick)
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) {
            pdfView.onTrimMemoryCritical()
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(healthTick)
        pdfView.release()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (intent.action == Intent.ACTION_VIEW) {
            openPdfUri(uri, saveUri = true)
            return true
        }
        return false
    }

    private fun openPdfUri(uri: Uri, saveUri: Boolean) {
        try {
            if (saveUri) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    getSharedPreferences("pdfium_prefs", MODE_PRIVATE).edit().putString("last_uri", uri.toString()).apply()
                } catch (_: Throwable) {}
            }
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return
            val detachedFd = pfd.detachFd()
            val ok = pdfView.openFd(detachedFd)
            if (!ok) {
                Toast.makeText(this, "PDFium open failed", Toast.LENGTH_LONG).show()
            }
        } catch (t: Throwable) {
            Toast.makeText(this, "Open Error: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 101 && resultCode == RESULT_OK) {
            data?.data?.let { openPdfUri(it, saveUri = true) }
        }
    }

    private fun showJumpDialog() {
        val total = pdfView.getPageCount()
        if (total == 0) return
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Page 1 to $total"
        }
        AlertDialog.Builder(this)
            .setTitle("Jump to Page")
            .setView(et)
            .setPositiveButton("Go") { _, _ ->
                et.text.toString().trim().toIntOrNull()?.let { pdfView.jumpToPage(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                crashFile.writeText("Thread: ${t.name}\n${sw}")
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    private fun showExitReportIfAny() {
        try {
            val prefs = getSharedPreferences("pdfium_prefs", MODE_PRIVATE)
            val sb = StringBuilder()
            if (crashFile.exists() && crashFile.length() > 0) {
                sb.append("[JAVA CRASH]\n").append(crashFile.readText().take(5000)).append("\n\n")
            }
            var newTs = prefs.getLong("last_exit_ts", 0L)
            if (Build.VERSION.SDK_INT >= 30) {
                val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
                val exits = am?.getHistoricalProcessExitReasons(packageName, 0, 5)
                if (exits != null) {
                    for (info in exits) {
                        val r = info.reason
                        val normal = (r == ApplicationExitInfo.REASON_USER_REQUESTED ||
                            r == ApplicationExitInfo.REASON_EXIT_SELF || r == 11 || r == 15 || r == 16)
                        if (!normal && info.timestamp > newTs) {
                            newTs = info.timestamp
                            sb.append("[OS EXIT]\nReason code: $r\nWhen: ${Date(info.timestamp)}\n")
                                .append("PSS: ${info.pss / 1024}MB, RSS: ${info.rss / 1024}MB\n")
                                .append("Desc: ${info.description}\n")
                            break
                        }
                    }
                }
            }
            if (sb.isEmpty()) return
            val report = sb.toString()
            val saveTs = newTs
            val tv = TextView(this).apply {
                text = report; textSize = 11f; setPadding(24, 16, 24, 16); setTextIsSelectable(true)
            }
            AlertDialog.Builder(this)
                .setTitle("Previous Exit Report")
                .setView(ScrollView(this).apply { addView(tv) })
                .setPositiveButton("Copy") { _, _ ->
                    (getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager)
                        ?.setPrimaryClip(ClipData.newPlainText("ExitReport", report))
                    prefs.edit().putLong("last_exit_ts", saveTs).apply()
                    crashFile.delete()
                }
                .setNegativeButton("Close") { _, _ ->
                    prefs.edit().putLong("last_exit_ts", saveTs).apply()
                    crashFile.delete()
                }
                .show()
        } catch (_: Throwable) {}
    }
}
