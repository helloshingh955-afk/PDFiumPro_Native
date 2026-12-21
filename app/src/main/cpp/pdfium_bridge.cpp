#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <errno.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <mutex>

#include "fpdfview.h"

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "PdfiumBridge", __VA_ARGS__)

namespace {

std::mutex gLibMutex;
bool gLibInit = false;

void ensurePdfiumInit() {
    std::lock_guard<std::mutex> lock(gLibMutex);
    if (!gLibInit) {
        FPDF_InitLibrary();
        gLibInit = true;
    }
}

struct DocState {
    std::mutex mutex;
    int fd = -1;
    unsigned long fileLen = 0;
    FPDF_FILEACCESS access{};
    FPDF_DOCUMENT doc = nullptr;
    FPDF_PAGE cachedPage = nullptr;
    int cachedPageIdx = -1;
    int pageCount = 0;
    int rendersSinceReopen = 0;
    int reopenCount = 0;
};

int pdfiumGetBlock(void* param, unsigned long position,
                   unsigned char* pBuf, unsigned long size) {
    auto* st = static_cast<DocState*>(param);
    if (!st || st->fd < 0 || !pBuf) return 0;
    if (position > st->fileLen || size > st->fileLen - position) return 0;
    unsigned long done = 0;
    while (done < size) {
        ssize_t n = pread(st->fd, pBuf + done, size - done,
                          static_cast<off_t>(position + done));
        if (n > 0) {
            done += static_cast<unsigned long>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return 0;
        }
    }
    return 1;
}

void closePageLocked(DocState* st) {
    if (st->cachedPage) {
        FPDF_ClosePage(st->cachedPage);
        st->cachedPage = nullptr;
        st->cachedPageIdx = -1;
    }
}

bool reopenDocLocked(DocState* st) {
    closePageLocked(st);
    if (st->doc) {
        FPDF_CloseDocument(st->doc);
        st->doc = nullptr;
    }
    st->access.m_FileLen = st->fileLen;
    st->access.m_GetBlock = &pdfiumGetBlock;
    st->access.m_Param = st;
    st->doc = FPDF_LoadCustomDocument(&st->access, nullptr);
    if (!st->doc) {
        LOGE("FPDF_LoadCustomDocument failed, err=%lu", FPDF_GetLastError());
        st->pageCount = 0;
        return false;
    }
    st->pageCount = FPDF_GetPageCount(st->doc);
    st->rendersSinceReopen = 0;
    return true;
}

unsigned long detectFileLen(int fd) {
    struct stat sb{};
    if (fstat(fd, &sb) == 0 && sb.st_size > 0) {
        return static_cast<unsigned long>(sb.st_size);
    }
    off_t endPos = lseek(fd, 0, SEEK_END);
    if (endPos > 0) return static_cast<unsigned long>(endPos);
    return 0;
}

#ifndef FPDF_REVERSE_BYTE_ORDER
void swapRB(uint8_t* pixels, uint32_t stride, int w, int h) {
    for (int y = 0; y < h; ++y) {
        uint8_t* row = pixels + static_cast<size_t>(y) * stride;
        for (int x = 0; x < w; ++x) {
            std::swap(row[x * 4], row[x * 4 + 2]);
        }
    }
}
#endif

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeOpenFd(JNIEnv*, jobject, jint fd) {
    if (fd < 0) return 0;
    ensurePdfiumInit();

    unsigned long len = detectFileLen(fd);
    if (len == 0) {
        close(fd);
        return 0;
    }

    auto* st = new DocState();
    st->fd = fd;
    st->fileLen = len;
    if (!reopenDocLocked(st) || st->pageCount <= 0) {
        closePageLocked(st);
        if (st->doc) FPDF_CloseDocument(st->doc);
        close(st->fd);
        delete st;
        return 0;
    }
    return reinterpret_cast<jlong>(st);
}

JNIEXPORT void JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeClose(JNIEnv*, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return;
    {
        std::lock_guard<std::mutex> lock(st->mutex);
        closePageLocked(st);
        if (st->doc) {
            FPDF_CloseDocument(st->doc);
            st->doc = nullptr;
        }
        if (st->fd >= 0) {
            close(st->fd);
            st->fd = -1;
        }
    }
    delete st;
}

JNIEXPORT jint JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeGetPageCount(JNIEnv*, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return 0;
    std::lock_guard<std::mutex> lock(st->mutex);
    return st->pageCount;
}

JNIEXPORT jboolean JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeGetPageSize(
        JNIEnv* env, jobject, jlong handle, jint pageIndex, jfloatArray outSize) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st || !outSize) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(st->mutex);
    if (!st->doc || pageIndex < 0 || pageIndex >= st->pageCount) return JNI_FALSE;
    double w = 0.0, h = 0.0;
    if (!FPDF_GetPageSizeByIndex(st->doc, pageIndex, &w, &h) || w <= 0.0 || h <= 0.0) {
        return JNI_FALSE;
    }
    jfloat vals[2] = { static_cast<jfloat>(w), static_cast<jfloat>(h) };
    env->SetFloatArrayRegion(outSize, 0, 2, vals);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeReopenDoc(JNIEnv*, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return;
    std::lock_guard<std::mutex> lock(st->mutex);
    if (st->fd >= 0 && reopenDocLocked(st)) {
        st->reopenCount++;
    }
}

JNIEXPORT jint JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeGetReopenCount(JNIEnv*, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return 0;
    std::lock_guard<std::mutex> lock(st->mutex);
    return st->reopenCount;
}

JNIEXPORT jboolean JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeRenderTile(
        JNIEnv* env, jobject, jlong handle,
        jint pageIndex, jint fullWidth, jint fullHeight,
        jint tileLeft, jint tileTop, jint tileW, jint tileH,
        jobject bitmap) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st || !bitmap || fullWidth <= 0 || fullHeight <= 0 || tileW <= 0 || tileH <= 0) {
        return JNI_FALSE;
    }

    std::lock_guard<std::mutex> lock(st->mutex);
    if (!st->doc || st->fd < 0) return JNI_FALSE;

    // Periodic silent reopen keeps PDFium's internal C++ cache flat during marathon sessions
    if (st->rendersSinceReopen >= 150) {
        if (reopenDocLocked(st)) {
            st->reopenCount++;
        } else {
            return JNI_FALSE;
        }
    }
    if (pageIndex < 0 || pageIndex >= st->pageCount) return JNI_FALSE;

    if (st->cachedPageIdx != pageIndex || !st->cachedPage) {
        closePageLocked(st);
        st->cachedPage = FPDF_LoadPage(st->doc, pageIndex);
        if (!st->cachedPage) return JNI_FALSE;
        st->cachedPageIdx = pageIndex;
    }

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;

    int drawW = std::min(static_cast<int>(tileW), static_cast<int>(info.width));
    int drawH = std::min(static_cast<int>(tileH), static_cast<int>(info.height));
    if (drawW <= 0 || drawH <= 0) return JNI_FALSE;

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) {
        return JNI_FALSE;
    }

    std::memset(pixels, 0xFF, static_cast<size_t>(info.stride) * info.height);
    FPDF_BITMAP pdfBmp = FPDFBitmap_CreateEx(
            drawW, drawH, FPDFBitmap_BGRA, pixels, static_cast<int>(info.stride));
    if (pdfBmp) {
        int flags = FPDF_ANNOT;
#ifdef FPDF_REVERSE_BYTE_ORDER
        flags |= FPDF_REVERSE_BYTE_ORDER;
#endif
        FPDF_RenderPageBitmap(
                pdfBmp, st->cachedPage,
                -tileLeft, -tileTop,
                fullWidth, fullHeight,
                0, flags);
        FPDFBitmap_Destroy(pdfBmp);
#ifndef FPDF_REVERSE_BYTE_ORDER
        swapRB(static_cast<uint8_t*>(pixels), info.stride, drawW, drawH);
#endif
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    st->rendersSinceReopen++;
    return pdfBmp ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
