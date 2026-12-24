package com.abhishek.pdfiumpro

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.*
import kotlin.math.max
import kotlin.math.min

/**
 * Clean UI helpers for PDFiumPro v3.1-pro:
 * - Vector icons (no emojis)
 * - 300ms hold listener
 * - Compact color grid + size + wetness popup (A & B slots)
 * - 100% opaque Hansaplast-style paper tape popup (D & E)
 * - 4-side free-crop dialog with check (✓) tick (C)
 * - Image vs PDF export prompt
 */
object MainActivityUiExtensions {

    data class SlotConfig(
        var color: Int,
        var size: Float,
        var wetness: Float = 1.0f // 0.1f..1.0f (Tape stays locked at 1.0f)
    )

    fun View.setOnHold300ms(onClick: () -> Unit, onHold: () -> Unit) {
        val h = Handler(Looper.getMainLooper())
        var held = false
        val holdRunnable = Runnable {
            held = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onHold()
        }
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    held = false
                    h.postDelayed(holdRunnable, 300L)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    h.removeCallbacks(holdRunnable)
                    if (!held) onClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    h.removeCallbacks(holdRunnable)
                    true
                }
                else -> false
            }
        }
    }

    fun createVectorIcon(ctx: Context, name: String, color: Int, sizePx: Int = 56): BitmapDrawable {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.08f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val s = sizePx.toFloat()
        when (name) {
            "pen" -> {
                c.drawLine(s * 0.22f, s * 0.78f, s * 0.72f, s * 0.28f, p)
                c.drawLine(s * 0.22f, s * 0.78f, s * 0.30f, s * 0.56f, p)
                c.drawLine(s * 0.22f, s * 0.78f, s * 0.44f, s * 0.70f, p)
            }
            "eraser" -> {
                val r = RectF(s * 0.20f, s * 0.34f, s * 0.80f, s * 0.68f)
                c.save()
                c.rotate(-35f, s * 0.5f, s * 0.5f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.50f, s * 0.34f, s * 0.50f, s * 0.68f, p)
                c.restore()
            }
            "tape" -> {
                val r = RectF(s * 0.14f, s * 0.32f, s * 0.86f, s * 0.68f)
                c.drawRoundRect(r, s * 0.06f, s * 0.06f, p)
                c.drawCircle(s * 0.32f, s * 0.50f, s * 0.035f, fill)
                c.drawCircle(s * 0.50f, s * 0.50f, s * 0.035f, fill)
                c.drawCircle(s * 0.68f, s * 0.50f, s * 0.035f, fill)
            }
            "image" -> {
                val r = RectF(s * 0.16f, s * 0.20f, s * 0.84f, s * 0.80f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                c.drawCircle(s * 0.34f, s * 0.38f, s * 0.06f, fill)
                c.drawLine(s * 0.22f, s * 0.70f, s * 0.44f, s * 0.50f, p)
                c.drawLine(s * 0.44f, s * 0.50f, s * 0.62f, s * 0.66f, p)
                c.drawLine(s * 0.62f, s * 0.66f, s * 0.76f, s * 0.46f, p)
            }
            "check" -> {
                c.drawLine(s * 0.18f, s * 0.52f, s * 0.42f, s * 0.76f, p)
                c.drawLine(s * 0.42f, s * 0.76f, s * 0.84f, s * 0.26f, p)
            }
            "text" -> {
                c.drawLine(s * 0.24f, s * 0.24f, s * 0.76f, s * 0.24f, p)
                c.drawLine(s * 0.50f, s * 0.24f, s * 0.50f, s * 0.78f, p)
            }
        }
        return BitmapDrawable(ctx.resources, bmp)
    }

    /**
     * Compact Popup for Slots A, B (color + size + wetness) and Tape D/E (color + size, locked 100% opacity).
     */
    fun showToolConfigPopup(
        ctx: Context,
        anchor: View,
        title: String,
        config: SlotConfig,
        isTapeLockedOpaque: Boolean,
        onChanged: (SlotConfig) -> Unit
    ) {
        val palette = intArrayOf(
            Color.BLACK, Color.parseColor("#DC2626"), Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"), Color.parseColor("#D97706"), Color.parseColor("#7C3AED"),
            Color.parseColor("#E9DEC3"), Color.parseColor("#FDE047"), Color.parseColor("#F97316"),
            Color.parseColor("#0EA5E9"), Color.parseColor("#EC4899"), Color.WHITE
        )

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 20f
                setStroke(2, Color.parseColor("#334155"))
            }
        }

        val heading = TextView(ctx).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
        }
        root.addView(heading)

        // Compact 2-row color grid (sata hua)
        val grid = GridLayout(ctx).apply {
            columnCount = 6
            rowCount = 2
            setPadding(0, 14, 0, 14)
        }
        for (col in palette) {
            val swatch = View(ctx).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 58
                    height = 58
                    setMargins(4, 4, 4, 4)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(if (col == config.color) 5 else 2, if (col == config.color) Color.CYAN else Color.DKGRAY)
                }
                setOnClickListener {
                    config.color = col
                    onChanged(config)
                }
            }
            grid.addView(swatch)
        }
        root.addView(grid)

        // Size slider
        val sizeLabel = TextView(ctx).apply {
            text = "Size: ${"%.1f".format(config.size)}"
            setTextColor(Color.LTGRAY)
            textSize = 12f
        }
        val sizeBar = SeekBar(ctx).apply {
            max = 100
            progress = ((config.size / 40f) * 100f).toInt().coerceIn(2, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    config.size = (p / 100f * 40f).coerceAtLeast(1.0f)
                    sizeLabel.text = "Size: ${"%.1f".format(config.size)}"
                    onChanged(config)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(sizeLabel)
        root.addView(sizeBar)

        // Wetness slider (hidden for Tape which is always 100% opaque)
        if (!isTapeLockedOpaque) {
            val wetLabel = TextView(ctx).apply {
                text = "Wetness: ${(config.wetness * 100).toInt()}%"
                setTextColor(Color.LTGRAY)
                textSize = 12f
            }
            val wetBar = SeekBar(ctx).apply {
                max = 100
                progress = (config.wetness * 100f).toInt().coerceIn(10, 100)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        config.wetness = (p / 100f).coerceIn(0.10f, 1.0f)
                        wetLabel.text = "Wetness: ${(config.wetness * 100).toInt()}%"
                        onChanged(config)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            root.addView(wetLabel)
            root.addView(wetBar)
        } else {
            config.wetness = 1.0f
            val lockNote = TextView(ctx).apply {
                text = "Tape Opacity: 100% (Locked)"
                setTextColor(Color.parseColor("#E9DEC3"))
                textSize = 11f
            }
            root.addView(lockNote)
        }

        val pw = PopupWindow(root, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, true)
        pw.elevation = 16f
        pw.showAsDropDown(anchor, 0, 8)
    }

    /**
     * 4-side free-crop dialog with small checkmark (✓) save button.
     */
    fun showFreeCropDialog(ctx: Context, src: Bitmap, onCropped: (Bitmap) -> Unit) {
        val dlg = AlertDialog.Builder(ctx).create()
        val container = FrameLayout(ctx).apply { setBackgroundColor(Color.parseColor("#0F172A")) }

        val cropView = object : View(ctx) {
            private val r = RectF(0.10f, 0.10f, 0.90f, 0.90f)
            private var dragEdge = 0 // 1=L,2=T,3=R,4=B
            private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#38BDF8")
                style = Paint.Style.STROKE
                strokeWidth = 6f
            }
            private val dim = Paint().apply { color = Color.argb(140, 0, 0, 0) }
            private val dst = RectF()

            fun getCroppedBitmap(): Bitmap {
                val x = (r.left * src.width).toInt().coerceIn(0, src.width - 1)
                val y = (r.top * src.height).toInt().coerceIn(0, src.height - 1)
                val w = ((r.right - r.left) * src.width).toInt().coerceIn(1, src.width - x)
                val h = ((r.bottom - r.top) * src.height).toInt().coerceIn(1, src.height - y)
                return Bitmap.createBitmap(src, x, y, w, h)
            }

            override fun onDraw(c: Canvas) {
                if (width <= 0 || height <= 0) return
                val scale = min(width.toFloat() / src.width, height.toFloat() / src.height)
                val dw = src.width * scale
                val dh = src.height * scale
                val ox = (width - dw) / 2f
                val oy = (height - dh) / 2f
                dst.set(ox, oy, ox + dw, oy + dh)
                c.drawBitmap(src, null, dst, null)

                val cl = ox + r.left * dw
                val ct = oy + r.top * dh
                val cr = ox + r.right * dw
                val cb = oy + r.bottom * dh

                c.drawRect(ox, oy, ox + dw, ct, dim)
                c.drawRect(ox, cb, ox + dw, oy + dh, dim)
                c.drawRect(ox, ct, cl, cb, dim)
                c.drawRect(cr, ct, ox + dw, cb, dim)
                c.drawRect(cl, ct, cr, cb, border)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                val scale = min(width.toFloat() / src.width, height.toFloat() / src.height)
                val dw = src.width * scale
                val dh = src.height * scale
                val ox = (width - dw) / 2f
                val oy = (height - dh) / 2f
                val nx = ((ev.x - ox) / max(1f, dw)).coerceIn(0f, 1f)
                val ny = ((ev.y - oy) / max(1f, dh)).coerceIn(0f, 1f)

                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val dL = kotlin.math.abs(nx - r.left)
                        val dR = kotlin.math.abs(nx - r.right)
                        val dT = kotlin.math.abs(ny - r.top)
                        val dB = kotlin.math.abs(ny - r.bottom)
                        val m = min(min(dL, dR), min(dT, dB))
                        dragEdge = when (m) {
                            dL -> 1; dT -> 2; dR -> 3; else -> 4
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        when (dragEdge) {
                            1 -> r.left = nx.coerceIn(0f, r.right - 0.08f)
                            2 -> r.top = ny.coerceIn(0f, r.bottom - 0.08f)
                            3 -> r.right = nx.coerceIn(r.left + 0.08f, 1f)
                            4 -> r.bottom = ny.coerceIn(r.top + 0.08f, 1f)
                        }
                        invalidate()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragEdge = 0
                }
                return true
            }
        }
        container.addView(cropView, FrameLayout.LayoutParams(900, 900, Gravity.CENTER))

        val tickBtn = ImageButton(ctx).apply {
            setImageDrawable(createVectorIcon(ctx, "check", Color.WHITE, 64))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#16A34A"))
            }
            setOnClickListener {
                onCropped(cropView.getCroppedBitmap())
                dlg.dismiss()
            }
        }
        container.addView(tickBtn, FrameLayout.LayoutParams(120, 120, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(24, 24, 24, 24)
        })

        dlg.setView(container)
        dlg.show()
    }

    fun showExportFormatPrompt(ctx: Context, onExportPng: () -> Unit, onExportPdf: () -> Unit) {
        AlertDialog.Builder(ctx)
            .setTitle("Export Format")
            .setMessage("Annotated file ko kis format me export karein?")
            .setPositiveButton("Image (PNG)") { _, _ -> onExportPng() }
            .setNegativeButton("PDF") { _, _ -> onExportPdf() }
            .setNeutralButton("Cancel", null)
            .show()
    }
}
