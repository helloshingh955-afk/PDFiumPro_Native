package com.abhishek.pdfiumpro

import android.content.SharedPreferences
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object BackupManager {

    private fun addFile(zos: ZipOutputStream, entryName: String, file: File) {
        if (!file.exists() || !file.isFile) return
        zos.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(file), 32768).use { it.copyTo(zos, 32768) }
        zos.closeEntry()
    }

    fun backupToStream(
        libraryDir: File,
        stickerDir: File,
        prefs: SharedPreferences,
        includePdfs: Boolean,
        outStream: OutputStream,
        onProgress: (String) -> Unit
    ) {
        ZipOutputStream(BufferedOutputStream(outStream, 32768)).use { zos ->
            val props = Properties().apply {
                setProperty("qcol_0", prefs.getInt("qcol_0", 0xFF000000.toInt()).toString())
                setProperty("qcol_1", prefs.getInt("qcol_1", 0xFF1D4ED8.toInt()).toString())
                setProperty("qcol_2", prefs.getInt("qcol_2", 0xFFDC2626.toInt()).toString())
                setProperty("reading_mode", prefs.getInt("reading_mode", 0).toString())
                setProperty("last_opened_pdf", prefs.getString("last_opened_pdf", "") ?: "")
            }
            zos.putNextEntry(ZipEntry("prefs.properties"))
            props.store(zos, "PDFiumPro Backup")
            zos.closeEntry()

            val files = libraryDir.listFiles() ?: emptyArray()
            for (f in files) {
                if (!f.isFile) continue
                val n = f.name.lowercase()
                if (n.endsWith(".anno") || n.endsWith(".stk") || (includePdfs && n.endsWith(".pdf"))) {
                    onProgress("Packing ${f.name}...")
                    addFile(zos, "library/${f.name}", f)
                }
            }
            val stickers = stickerDir.listFiles() ?: emptyArray()
            for (f in stickers) {
                if (f.isFile && !f.name.endsWith(".part")) {
                    onProgress("Packing sticker ${f.name}...")
                    addFile(zos, "library/stickers/${f.name}", f)
                }
            }
            zos.flush()
        }
    }

    fun restoreFromStream(
        libraryDir: File,
        stickerDir: File,
        prefs: SharedPreferences,
        inStream: InputStream
    ): Int {
        if (!libraryDir.exists()) libraryDir.mkdirs()
        if (!stickerDir.exists()) stickerDir.mkdirs()
        val baseCanon = libraryDir.canonicalPath + File.separator
        var count = 0
        ZipInputStream(BufferedInputStream(inStream, 32768)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name
                    if (name == "prefs.properties") {
                        val props = Properties()
                        props.load(zis)
                        val ed = prefs.edit()
                        props.getProperty("qcol_0")?.toIntOrNull()?.let { ed.putInt("qcol_0", it) }
                        props.getProperty("qcol_1")?.toIntOrNull()?.let { ed.putInt("qcol_1", it) }
                        props.getProperty("qcol_2")?.toIntOrNull()?.let { ed.putInt("qcol_2", it) }
                        props.getProperty("reading_mode")?.toIntOrNull()?.let { ed.putInt("reading_mode", it) }
                        props.getProperty("last_opened_pdf")?.takeIf { it.isNotBlank() }?.let { ed.putString("last_opened_pdf", it) }
                        ed.apply()
                    } else if (name.startsWith("library/")) {
                        val rel = name.removePrefix("library/")
                        val dst = File(libraryDir, rel)
                        if (dst.canonicalPath.startsWith(baseCanon)) {
                            dst.parentFile?.mkdirs()
                            val tmp = File(dst.absolutePath + ".tmp")
                            BufferedOutputStream(FileOutputStream(tmp), 32768).use { zis.copyTo(it, 32768); it.flush() }
                            if (tmp.exists()) {
                                if (dst.exists()) dst.delete()
                                if (tmp.renameTo(dst)) count++
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return count
    }
}
