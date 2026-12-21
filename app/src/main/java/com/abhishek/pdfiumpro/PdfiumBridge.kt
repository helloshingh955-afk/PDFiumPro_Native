package com.abhishek.pdfiumpro

import android.graphics.Bitmap

object PdfiumBridge {
    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("pdfium_bridge")
    }

    external fun nativeOpenFd(fd: Int): Long
    external fun nativeClose(handle: Long)
    external fun nativeGetPageCount(handle: Long): Int
    external fun nativeGetPageSize(handle: Long, pageIndex: Int, outSize: FloatArray): Boolean
    external fun nativeRenderTile(
        handle: Long,
        pageIndex: Int,
        fullWidth: Int,
        fullHeight: Int,
        tileLeft: Int,
        tileTop: Int,
        tileW: Int,
        tileH: Int,
        bitmap: Bitmap
    ): Boolean
    external fun nativeReopenDoc(handle: Long)
    external fun nativeGetReopenCount(handle: Long): Int
    external fun nativeSearchPage(handle: Long, pageIndex: Int, query: String, maxHits: Int): Array<String>?
    external fun nativeGetOutline(handle: Long): Array<String>?
}
