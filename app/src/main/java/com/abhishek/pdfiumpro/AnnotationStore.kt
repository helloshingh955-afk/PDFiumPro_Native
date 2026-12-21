package com.abhishek.pdfiumpro

import android.graphics.Bitmap
import android.graphics.Color
import android.text.StaticLayout
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors

class Stroke(
    var tool: Int = AnnotationStore.TOOL_INK,
    var color: Int = Color.BLACK,
    var widthNorm: Float = 0.004f,
    val xs: ArrayList<Float> = ArrayList(),
    val ys: ArrayList<Float> = ArrayList(),
    val ws: ArrayList<Float> = ArrayList(),
    val segColors: ArrayList<Int> = ArrayList(),
    var createdAt: Long = 0L,
    var durationMs: Long = 5000L
)

class StickerItem(
    var type: Int = AnnotationStore.STICKER_TEXT,
    var x: Float = 0.2f,
    var y: Float = 0.25f,
    var w: Float = 0.5f,
    var h: Float = 0.1f,
    var data: String = "",
    var color: Int = Color.BLACK,
    var textSizeNorm: Float = 0.034f,
    var bitmap: Bitmap? = null,
    var cachedLayout: StaticLayout? = null,
    var cachedText: String? = null,
    var cachedInnerW: Int = 0,
    var cachedColor: Int = 0,
    var cachedTextSize: Float = 0f
)

object AnnotationStore {
    const val TOOL_MOVE = 0
    const val TOOL_INK = 1
    const val TOOL_HIGHLIGHT = 2
    const val TOOL_RAINBOW = 3
    const val TOOL_LASER = 4
    const val TOOL_ERASER = 5
    const val TOOL_CROP = 6

    const val STICKER_IMAGE = 0
    const val STICKER_TEXT = 1

    private val ioExec = Executors.newSingleThreadExecutor()

    fun serializeStrokes(currentPage: Int, pageStrokes: Map<Int, ArrayList<Stroke>>): ByteArray {
        val bos = ByteArrayOutputStream(4096)
        DataOutputStream(bos).use { dos ->
            dos.writeInt(1)
            dos.writeInt(currentPage)
            dos.writeInt(pageStrokes.size)
            for ((pageIdx, list) in pageStrokes) {
                dos.writeInt(pageIdx)
                var valid = 0
                for (st in list) if (st.tool != TOOL_LASER) valid++
                dos.writeInt(valid)
                for (st in list) {
                    if (st.tool == TOOL_LASER) continue
                    dos.writeInt(st.tool)
                    dos.writeInt(st.color)
                    dos.writeFloat(st.widthNorm)
                    val n = st.xs.size
                    dos.writeInt(n)
                    for (i in 0 until n) {
                        dos.writeFloat(st.xs[i])
                        dos.writeFloat(st.ys[i])
                        dos.writeFloat(if (i < st.ws.size) st.ws[i] else 1.0f)
                        dos.writeInt(if (i < st.segColors.size) st.segColors[i] else st.color)
                    }
                }
            }
            dos.flush()
        }
        return bos.toByteArray()
    }

    fun serializeStickers(pageStickers: Map<Int, ArrayList<StickerItem>>): ByteArray {
        val bos = ByteArrayOutputStream(1024)
        DataOutputStream(bos).use { dos ->
            dos.writeInt(1)
            dos.writeInt(pageStickers.size)
            for ((pageIdx, list) in pageStickers) {
                dos.writeInt(pageIdx)
                dos.writeInt(list.size)
                for (st in list) {
                    dos.writeInt(st.type)
                    dos.writeFloat(st.x)
                    dos.writeFloat(st.y)
                    dos.writeFloat(st.w)
                    dos.writeFloat(st.h)
                    dos.writeInt(st.color)
                    dos.writeFloat(st.textSizeNorm)
                    val safe = if (st.data.length > 12000) st.data.substring(0, 12000) else st.data
                    dos.writeUTF(safe)
                }
            }
            dos.flush()
        }
        return bos.toByteArray()
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.absolutePath + ".tmp")
        try {
            BufferedOutputStream(FileOutputStream(tmp)).use { it.write(bytes); it.flush() }
            if (tmp.exists() && tmp.length() > 0L) {
                if (target.exists()) target.delete()
                tmp.renameTo(target)
            }
        } catch (_: Throwable) {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun saveAsync(annoFile: File, annoBytes: ByteArray, stkFile: File, stkBytes: ByteArray) {
        ioExec.execute {
            writeAtomic(annoFile, annoBytes)
            writeAtomic(stkFile, stkBytes)
        }
    }

    fun saveSync(annoFile: File, annoBytes: ByteArray, stkFile: File, stkBytes: ByteArray) {
        writeAtomic(annoFile, annoBytes)
        writeAtomic(stkFile, stkBytes)
    }

    fun loadStrokes(annoFile: File, outMap: HashMap<Int, ArrayList<Stroke>>): Int {
        if (!annoFile.exists() || annoFile.length() == 0L) return 1
        var lastPage = 1
        try {
            DataInputStream(BufferedInputStream(FileInputStream(annoFile))).use { dis ->
                if (dis.readInt() != 1) return 1
                lastPage = dis.readInt()
                val pages = dis.readInt()
                if (pages !in 0..20000) return 1
                for (p in 0 until pages) {
                    val pageIdx = dis.readInt()
                    val sCount = dis.readInt()
                    if (sCount !in 0..20000) break
                    val list = ArrayList<Stroke>(sCount.coerceAtMost(256))
                    for (s in 0 until sCount) {
                        val st = Stroke(
                            tool = dis.readInt(),
                            color = dis.readInt(),
                            widthNorm = dis.readFloat()
                        )
                        val n = dis.readInt()
                        if (n !in 0..100000) break
                        for (i in 0 until n) {
                            st.xs.add(dis.readFloat())
                            st.ys.add(dis.readFloat())
                            st.ws.add(dis.readFloat())
                            val sc = dis.readInt()
                            if (st.tool == TOOL_RAINBOW) st.segColors.add(sc)
                        }
                        list.add(st)
                    }
                    outMap[pageIdx] = list
                }
            }
        } catch (_: Throwable) {}
        return lastPage
    }

    fun loadStickers(stkFile: File, outMap: HashMap<Int, ArrayList<StickerItem>>) {
        if (!stkFile.exists() || stkFile.length() == 0L) return
        try {
            DataInputStream(BufferedInputStream(FileInputStream(stkFile))).use { dis ->
                if (dis.readInt() != 1) return
                val pages = dis.readInt()
                if (pages !in 0..20000) return
                for (p in 0 until pages) {
                    val pageIdx = dis.readInt()
                    val count = dis.readInt()
                    if (count !in 0..5000) break
                    val list = ArrayList<StickerItem>(count.coerceAtMost(64))
                    for (i in 0 until count) {
                        list.add(
                            StickerItem(
                                type = dis.readInt(),
                                x = dis.readFloat(),
                                y = dis.readFloat(),
                                w = dis.readFloat(),
                                h = dis.readFloat(),
                                color = dis.readInt(),
                                textSizeNorm = dis.readFloat(),
                                data = dis.readUTF()
                            )
                        )
                    }
                    outMap[pageIdx] = list
                }
            }
        } catch (_: Throwable) {}
    }
}
