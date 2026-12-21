package com.abhishek.pdfiumpro

import android.graphics.Bitmap
import android.os.SystemClock

data class TileKey(val page: Int, val level: Int, val tx: Int, val ty: Int)

class TileEntry(
    val bitmap: Bitmap,
    var drawW: Int = 0,
    var drawH: Int = 0,
    var lastFrameId: Long = 0L,
    var lastDrawnMs: Long = 0L
)

class TileCachePool(
    val tileSize: Int = 512,
    val maxTiles: Int = 36,
    val thumbW: Int = 256,
    val thumbH: Int = 384,
    val maxThumbs: Int = 10
) {
    val lock = Any()
    private val tiles = HashMap<TileKey, TileEntry>()
    private val freeTiles = ArrayDeque<Bitmap>()
    private var allocTiles = 0

    private val thumbs = HashMap<Int, TileEntry>()
    private val freeThumbs = ArrayDeque<Bitmap>()
    private var allocThumbs = 0

    fun getTile(key: TileKey, frameId: Long, nowMs: Long): TileEntry? {
        val e = tiles[key] ?: return null
        e.lastFrameId = frameId
        e.lastDrawnMs = nowMs
        return e
    }

    fun getThumb(page: Int, frameId: Long, nowMs: Long): TileEntry? {
        val e = thumbs[page] ?: return null
        e.lastFrameId = frameId
        e.lastDrawnMs = nowMs
        return e
    }

    fun borrowTileBitmap(curFrameId: Long, visFirst: Int, visLast: Int): Bitmap? {
        synchronized(lock) {
            if (freeTiles.isNotEmpty()) return freeTiles.removeFirst()
            if (allocTiles < maxTiles) {
                allocTiles++
                return Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
            }
            val now = SystemClock.uptimeMillis()
            val center = (visFirst + visLast) / 2
            var victimKey: TileKey? = null
            var victimScore = Long.MIN_VALUE
            for ((k, e) in tiles) {
                if (e.lastFrameId >= curFrameId - 2 && now - e.lastDrawnMs < 160L) continue
                val dist = kotlin.math.abs(k.page - center).toLong()
                val age = (now - e.lastDrawnMs).coerceAtLeast(0L)
                val offscreenBonus = if (k.page < visFirst || k.page > visLast) 100_000L else 0L
                val score = offscreenBonus + dist * 2000L + age
                if (score > victimScore) {
                    victimScore = score
                    victimKey = k
                }
            }
            if (victimKey != null) {
                return tiles.remove(victimKey)?.bitmap
            }
            return null
        }
    }

    fun returnTileBitmap(bmp: Bitmap) {
        synchronized(lock) { freeTiles.addFirst(bmp) }
    }

    fun commitTile(key: TileKey, bmp: Bitmap, drawW: Int, drawH: Int, frameId: Long) {
        synchronized(lock) {
            val prev = tiles.put(key, TileEntry(bmp, drawW, drawH, frameId, SystemClock.uptimeMillis()))
            if (prev != null && prev.bitmap !== bmp) freeTiles.addFirst(prev.bitmap)
        }
    }

    fun borrowThumbBitmap(curFrameId: Long, visFirst: Int, visLast: Int): Bitmap? {
        synchronized(lock) {
            if (freeThumbs.isNotEmpty()) return freeThumbs.removeFirst()
            if (allocThumbs < maxThumbs) {
                allocThumbs++
                return Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
            }
            val now = SystemClock.uptimeMillis()
            val center = (visFirst + visLast) / 2
            var victimPage: Int? = null
            var victimScore = Long.MIN_VALUE
            for ((p, e) in thumbs) {
                if (p in visFirst..visLast && e.lastFrameId >= curFrameId - 2) continue
                val score = kotlin.math.abs(p - center).toLong() * 5000L + (now - e.lastDrawnMs)
                if (score > victimScore) {
                    victimScore = score
                    victimPage = p
                }
            }
            if (victimPage != null) return thumbs.remove(victimPage)?.bitmap
            return null
        }
    }

    fun returnThumbBitmap(bmp: Bitmap) {
        synchronized(lock) { freeThumbs.addFirst(bmp) }
    }

    fun commitThumb(page: Int, bmp: Bitmap, drawW: Int, drawH: Int, frameId: Long) {
        synchronized(lock) {
            val prev = thumbs.put(page, TileEntry(bmp, drawW, drawH, frameId, SystemClock.uptimeMillis()))
            if (prev != null && prev.bitmap !== bmp) freeThumbs.addFirst(prev.bitmap)
        }
    }

    fun hasTile(key: TileKey): Boolean = synchronized(lock) { tiles.containsKey(key) }
    fun hasThumb(page: Int): Boolean = synchronized(lock) { thumbs.containsKey(page) }

    fun invalidateTilesOnly() {
        synchronized(lock) {
            tiles.values.forEach { freeTiles.addLast(it.bitmap) }
            tiles.clear()
        }
    }

    fun invalidateAll() {
        synchronized(lock) {
            tiles.values.forEach { freeTiles.addLast(it.bitmap) }
            tiles.clear()
            thumbs.values.forEach { freeThumbs.addLast(it.bitmap) }
            thumbs.clear()
        }
    }

    fun releaseAll() {
        synchronized(lock) {
            tiles.values.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            freeTiles.forEach { if (!it.isRecycled) it.recycle() }
            thumbs.values.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            freeThumbs.forEach { if (!it.isRecycled) it.recycle() }
            tiles.clear(); freeTiles.clear()
            thumbs.clear(); freeThumbs.clear()
            allocTiles = 0; allocThumbs = 0
        }
    }

    fun statsText(): String = synchronized(lock) {
        "Tiles:${tiles.size}/$allocTiles/$maxTiles | Th:${thumbs.size}/$maxThumbs"
    }
}
