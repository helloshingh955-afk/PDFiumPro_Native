#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <errno.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_set>
#include <vector>

#include "fpdfview.h"
#include "fpdf_text.h"
#include "fpdf_doc.h"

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
        if (n > 0) done += static_cast<unsigned long>(n);
        else if (n < 0 && errno == EINTR) continue;
        else return 0;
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

bool ensurePageLoadedLocked(DocState* st, int pageIndex) {
    if (st->rendersSinceReopen >= 150) {
        if (reopenDocLocked(st)) st->reopenCount++;
        else return false;
    }
    if (pageIndex < 0 || pageIndex >= st->pageCount) return false;
    if (st->cachedPageIdx != pageIndex || !st->cachedPage) {
        closePageLocked(st);
        st->cachedPage = FPDF_LoadPage(st->doc, pageIndex);
        if (!st->cachedPage) return false;
        st->cachedPageIdx = pageIndex;
    }
    return true;
}

unsigned long detectFileLen(int fd) {
    struct stat sb{};
    if (fstat(fd, &sb) == 0 && sb.st_size > 0) {
        return static_cast<unsigned long>(sb.st_size);
    }
    off_t endPos = lseek(fd, 0, SEEK_END);
    return endPos > 0 ? static_cast<unsigned long>(endPos) : 0;
}

#ifndef FPDF_REVERSE_BYTE_ORDER
void swapRB(uint8_t* pixels, uint32_t stride, int w, int h) {
    for (int y = 0; y < h; ++y) {
        uint8_t* row = pixels + static_cast<size_t>(y) * stride;
        for (int x = 0; x < w; ++x) std::swap(row[x * 4], row[x * 4 + 2]);
    }
}
#endif

void collectBookmarks(
        FPDF_DOCUMENT doc, FPDF_BOOKMARK parent, int depth,
        std::unordered_set<FPDF_BOOKMARK>& visited,
        std::vector<std::vector<jchar>>& out) {
    if (!doc || depth > 8 || out.size() >= 600) return;
    FPDF_BOOKMARK bm = FPDFBookmark_GetFirstChild(doc, parent);
    while (bm && out.size() < 600) {
        if (!visited.insert(bm).second) break;

        std::vector<unsigned short> tbuf(256, 0);
        FPDFBookmark_GetTitle(bm, tbuf.data(), static_cast<unsigned long>(tbuf.size() * sizeof(unsigned short)));
        size_t tlen = 0;
        while (tlen < tbuf.size() && tbuf[tlen] != 0) ++tlen;

        FPDF_DEST dest = FPDFBookmark_GetDest(doc, bm);
        if (!dest) {
            FPDF_ACTION act = FPDFBookmark_GetAction(bm);
            if (act) dest = FPDFAction_GetDest(doc, act);
        }
        int pIdx = dest ? FPDFDest_GetDestPageIndex(doc, dest) : -1;

        char hdr[48];
        int hlen = std::snprintf(hdr, sizeof(hdr), "%d|%d|", depth, pIdx);
        std::vector<jchar> row;
        row.reserve(static_cast<size_t>(std::max(0, hlen)) + tlen);
        for (int i = 0; i < hlen; ++i) row.push_back(static_cast<jchar>(hdr[i]));
        for (size_t i = 0; i < tlen; ++i) {
            unsigned short ch = tbuf[i];
            if (ch == '|' || ch == '\n' || ch == '\r') ch = ' ';
            row.push_back(static_cast<jchar>(ch));
        }
        out.push_back(std::move(row));

        collectBookmarks(doc, bm, depth + 1, visited, out);
        bm = FPDFBookmark_GetNextSibling(doc, bm);
    }
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeOpenFd(JNIEnv*, jobject, jint fd) {
    if (fd < 0) return 0;
    ensurePdfiumInit();
    unsigned long len = detectFileLen(fd);
    if (len == 0) { close(fd); return 0; }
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
        if (st->doc) { FPDF_CloseDocument(st->doc); st->doc = nullptr; }
        if (st->fd >= 0) { close(st->fd); st->fd = -1; }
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
    if (!FPDF_GetPageSizeByIndex(st->doc, pageIndex, &w, &h) || w <= 0.0 || h <= 0.0) return JNI_FALSE;
    jfloat vals[2] = { static_cast<jfloat>(w), static_cast<jfloat>(h) };
    env->SetFloatArrayRegion(outSize, 0, 2, vals);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeReopenDoc(JNIEnv*, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return;
    std::lock_guard<std::mutex> lock(st->mutex);
    if (st->fd >= 0 && reopenDocLocked(st)) st->reopenCount++;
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
    if (!st || !bitmap || fullWidth <= 0 || fullHeight <= 0 || tileW <= 0 || tileH <= 0) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(st->mutex);
    if (!st->doc || st->fd < 0 || !ensurePageLoadedLocked(st, pageIndex)) return JNI_FALSE;

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    int drawW = std::min(static_cast<int>(tileW), static_cast<int>(info.width));
    int drawH = std::min(static_cast<int>(tileH), static_cast<int>(info.height));
    if (drawW <= 0 || drawH <= 0) return JNI_FALSE;

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) return JNI_FALSE;
    std::memset(pixels, 0xFF, static_cast<size_t>(info.stride) * info.height);
    FPDF_BITMAP pdfBmp = FPDFBitmap_CreateEx(drawW, drawH, FPDFBitmap_BGRA, pixels, static_cast<int>(info.stride));
    if (pdfBmp) {
        int flags = FPDF_ANNOT;
#ifdef FPDF_REVERSE_BYTE_ORDER
        flags |= FPDF_REVERSE_BYTE_ORDER;
#endif
        FPDF_RenderPageBitmap(pdfBmp, st->cachedPage, -tileLeft, -tileTop, fullWidth, fullHeight, 0, flags);
        FPDFBitmap_Destroy(pdfBmp);
#ifndef FPDF_REVERSE_BYTE_ORDER
        swapRB(static_cast<uint8_t*>(pixels), info.stride, drawW, drawH);
#endif
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    st->rendersSinceReopen++;
    return pdfBmp ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeSearchPage(
        JNIEnv* env, jobject, jlong handle, jint pageIndex, jstring query, jint maxHits) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st || !query || maxHits <= 0) return nullptr;
    jsize qlen = env->GetStringLength(query);
    if (qlen <= 0) return nullptr;
    const jchar* qchars = env->GetStringChars(query, nullptr);
    if (!qchars) return nullptr;
    std::vector<unsigned short> findBuf(static_cast<size_t>(qlen) + 1, 0);
    for (jsize i = 0; i < qlen; ++i) findBuf[static_cast<size_t>(i)] = static_cast<unsigned short>(qchars[i]);
    env->ReleaseStringChars(query, qchars);

    std::vector<std::string> hits;
    {
        std::lock_guard<std::mutex> lock(st->mutex);
        if (!st->doc || st->fd < 0 || !ensurePageLoadedLocked(st, pageIndex)) return nullptr;
        FPDF_TEXTPAGE tp = FPDFText_LoadPage(st->cachedPage);
        if (tp) {
            FPDF_SCHHANDLE sh = FPDFText_FindStart(tp, findBuf.data(), 0, 0);
            if (sh) {
                while (FPDFText_FindNext(sh) && static_cast<int>(hits.size()) < maxHits) {
                    int idx = FPDFText_GetSchResultIndex(sh);
                    int cnt = FPDFText_GetSchCount(sh);
                    if (cnt <= 0) continue;
                    int limit = std::min(cnt, 48);
                    double minL = 1e9, maxR = -1e9, minB = 1e9, maxT = -1e9;
                    bool got = false;
                    for (int i = 0; i < limit; ++i) {
                        double l = 0, r = 0, b = 0, t = 0;
                        if (FPDFText_GetCharBox(tp, idx + i, &l, &r, &b, &t)) {
                            if (r > l || t > b) {
                                minL = std::min(minL, std::min(l, r));
                                maxR = std::max(maxR, std::max(l, r));
                                minB = std::min(minB, std::min(b, t));
                                maxT = std::max(maxT, std::max(b, t));
                                got = true;
                            }
                        }
                    }
                    if (got) {
                        int dx0 = 0, dy0 = 0, dx1 = 0, dy1 = 0;
                        FPDF_PageToDevice(st->cachedPage, 0, 0, 10000, 10000, 0, minL, maxT, &dx0, &dy0);
                        FPDF_PageToDevice(st->cachedPage, 0, 0, 10000, 10000, 0, maxR, minB, &dx1, &dy1);
                        float nl = std::clamp(std::min(dx0, dx1) / 10000.0f, 0.0f, 1.0f);
                        float nr = std::clamp(std::max(dx0, dx1) / 10000.0f, 0.0f, 1.0f);
                        float nt = std::clamp(std::min(dy0, dy1) / 10000.0f, 0.0f, 1.0f);
                        float nb = std::clamp(std::max(dy0, dy1) / 10000.0f, 0.0f, 1.0f);
                        if (nr > nl && nb > nt) {
                            char buf[80];
                            std::snprintf(buf, sizeof(buf), "%.4f,%.4f,%.4f,%.4f", nl, nt, nr, nb);
                            hits.emplace_back(buf);
                        }
                    }
                }
                FPDFText_FindClose(sh);
            }
            FPDFText_ClosePage(tp);
        }
        st->rendersSinceReopen++;
    }

    if (hits.empty()) return nullptr;
    jclass strCls = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(hits.size()), strCls, nullptr);
    for (size_t i = 0; i < hits.size(); ++i) {
        jstring s = env->NewStringUTF(hits[i].c_str());
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), s);
        env->DeleteLocalRef(s);
    }
    return arr;
}

JNIEXPORT jobjectArray JNICALL
Java_com_abhishek_pdfiumpro_PdfiumBridge_nativeGetOutline(JNIEnv* env, jobject, jlong handle) {
    auto* st = reinterpret_cast<DocState*>(handle);
    if (!st) return nullptr;
    std::vector<std::vector<jchar>> rows;
    {
        std::lock_guard<std::mutex> lock(st->mutex);
        if (!st->doc || st->fd < 0) return nullptr;
        std::unordered_set<FPDF_BOOKMARK> visited;
        collectBookmarks(st->doc, nullptr, 0, visited, rows);
    }
    if (rows.empty()) return nullptr;
    jclass strCls = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(rows.size()), strCls, nullptr);
    for (size_t i = 0; i < rows.size(); ++i) {
        jstring s = env->NewString(rows[i].data(), static_cast<jsize>(rows[i].size()));
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), s);
        env->DeleteLocalRef(s);
    }
    return arr;
}

} // extern "C"
