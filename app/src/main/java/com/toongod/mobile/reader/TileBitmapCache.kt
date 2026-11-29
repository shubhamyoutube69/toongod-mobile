package com.toongod.mobile.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Bounded memory LRU cache and thread-safe BitmapRegionDecoder manager for chapter slices.
 */
class TileBitmapCache {

    private class DecoderEntry(val decoder: BitmapRegionDecoder) {
        private var activeUsers = 0
        private var pendingRecycle = false

        @Synchronized
        fun acquire(): BitmapRegionDecoder? {
            if (pendingRecycle || decoder.isRecycled) return null
            activeUsers++
            return decoder
        }

        @Synchronized
        fun release() {
            activeUsers--
            if (pendingRecycle && activeUsers <= 0 && !decoder.isRecycled) {
                runCatching { decoder.recycle() }
            }
        }

        @Synchronized
        fun markForRecycle() {
            pendingRecycle = true
            if (activeUsers <= 0 && !decoder.isRecycled) {
                runCatching { decoder.recycle() }
            }
        }
    }

    private val maxCacheBytes: Int = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val targetBytes = (maxKb / 6) * 1024
        targetBytes.coerceIn(16 * 1024 * 1024, 64 * 1024 * 1024)
    }

    private val bitmapCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val decoderPool = object : LruCache<String, DecoderEntry>(6) {
        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: DecoderEntry,
            newValue: DecoderEntry?
        ) {
            oldValue.markForRecycle()
        }
    }

    fun getCached(key: String): Bitmap? = bitmapCache.get(key)

    fun buildCacheKey(file: File, slice: StripTilePlanner.SourceSlice, viewportWidthPx: Int): String {
        val sample = StripTilePlanner.computeInSampleSize(slice.srcWidth, viewportWidthPx)
        return "${file.name}_${slice.srcTop}_${slice.srcBottom}_s$sample"
    }

    suspend fun decodeSlice(
        file: File,
        slice: StripTilePlanner.SourceSlice,
        viewportWidthPx: Int
    ): Bitmap? {
        val key = buildCacheKey(file, slice, viewportWidthPx)
        bitmapCache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            bitmapCache.get(key)?.let { return@withContext it }

            val sampleSize = StripTilePlanner.computeInSampleSize(slice.srcWidth, viewportWidthPx)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val decoded = if (slice.supportsRegionDecoder) {
                decodeWithRegionDecoder(file, slice, options)
                    ?: decodeFallback(file, slice, sampleSize)
            } else {
                decodeFallback(file, slice, sampleSize)
            }

            if (decoded != null) {
                bitmapCache.put(key, decoded)
            }
            decoded
        }
    }

    private fun decodeWithRegionDecoder(
        file: File,
        slice: StripTilePlanner.SourceSlice,
        options: BitmapFactory.Options
    ): Bitmap? {
        val entry = obtainDecoderEntry(file) ?: return null
        val decoder = entry.acquire() ?: return null
        return try {
            synchronized(decoder) {
                val rect = Rect(0, slice.srcTop, slice.srcWidth, slice.srcBottom)
                decoder.decodeRegion(rect, options)
            }
        } catch (_: Throwable) {
            null
        } finally {
            entry.release()
        }
    }

    @Suppress("DEPRECATION")
    private fun obtainDecoderEntry(file: File): DecoderEntry? {
        synchronized(decoderPool) {
            decoderPool.get(file.absolutePath)?.let { return it }
        }
        val created = runCatching {
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }.getOrNull() ?: return null

        val newEntry = DecoderEntry(created)
        synchronized(decoderPool) {
            val existing = decoderPool.get(file.absolutePath)
            if (existing != null) {
                newEntry.markForRecycle()
                return existing
            }
            decoderPool.put(file.absolutePath, newEntry)
            return newEntry
        }
    }

    private fun decodeFallback(
        file: File,
        slice: StripTilePlanner.SourceSlice,
        initialSampleSize: Int
    ): Bitmap? {
        var safeSample = initialSampleSize
        while (slice.srcHeight / safeSample > 2048 || slice.srcWidth / safeSample > 2048) {
            safeSample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = safeSample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
    }

    fun clearAll() {
        bitmapCache.evictAll()
        synchronized(decoderPool) {
            decoderPool.evictAll()
        }
    }
}
