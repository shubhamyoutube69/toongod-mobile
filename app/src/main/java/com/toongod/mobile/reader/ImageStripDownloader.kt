package com.toongod.mobile.reader

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import com.toongod.mobile.data.network.NetworkClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads chapter strip images into a bounded disk cache and probes dimensions
 * without decoding full multi-thousand-pixel bitmaps into RAM.
 */
class ImageStripDownloader(
    context: Context,
    private val networkClient: NetworkClient
) {

    data class DownloadedStrip(
        val file: File,
        val width: Int,
        val height: Int,
        val supportsRegionDecoder: Boolean
    )

    private val cacheDir = File(context.applicationContext.cacheDir, "chapter_images").apply {
        mkdirs()
    }

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<DownloadedStrip>>()

    suspend fun downloadAndMeasure(url: String, referer: String): DownloadedStrip {
        val targetFile = fileForUrl(url)
        if (targetFile.exists() && targetFile.length() > 0L) {
            targetFile.setLastModified(System.currentTimeMillis())
            val probed = probeFile(targetFile)
            if (probed != null) return probed
            targetFile.delete()
        }

        val existing = inFlight[url]
        if (existing != null) {
            return existing.await()
        }

        val deferred = CompletableDeferred<DownloadedStrip>()
        val prev = inFlight.putIfAbsent(url, deferred)
        if (prev != null) {
            return prev.await()
        }

        return try {
            val result = withContext(Dispatchers.IO) {
                downloadToDisk(url, referer, targetFile)
                trimCacheIfNeeded()
                probeFile(targetFile) ?: throw IOException("Invalid or corrupt image from $url")
            }
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(url, deferred)
        }
    }

    private fun downloadToDisk(url: String, referer: String, destFile: File) {
        val tmpFile = File(cacheDir, "${destFile.name}.${Thread.currentThread().id}.tmp")
        try {
            networkClient.openImageStream(url, referer).use { response ->
                val body = response.body ?: throw IOException("Empty response body for $url")
                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun probeFile(file: File): DownloadedStrip? {
        val opts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        val mime = opts.outMimeType.orEmpty().lowercase()
        val supportsRegion = if (mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") {
            runCatching {
                val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false)
                val ok = decoder != null
                decoder?.recycle()
                ok
            }.getOrDefault(false)
        } else {
            false
        }

        return DownloadedStrip(
            file = file,
            width = opts.outWidth,
            height = opts.outHeight,
            supportsRegionDecoder = supportsRegion
        )
    }

    private fun trimCacheIfNeeded() {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_CACHE_BYTES) return

        val sortedOldestFirst = files.sortedBy { it.lastModified() }
        for (f in sortedOldestFirst) {
            if (total <= TARGET_DISK_CACHE_BYTES) break
            val size = f.length()
            if (f.delete()) {
                total -= size
            }
        }
    }

    fun clearDiskCache(): Long {
        val files = cacheDir.listFiles() ?: return 0L
        var freed = 0L
        for (file in files) {
            val len = file.length()
            if (file.delete()) freed += len
        }
        return freed
    }

    fun getDiskCacheSizeBytes(): Long =
        cacheDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    private fun fileForUrl(url: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$hex.img")
    }

    companion object {
        private const val MAX_DISK_CACHE_BYTES = 180L * 1024L * 1024L
        private const val TARGET_DISK_CACHE_BYTES = 130L * 1024L * 1024L
    }
}
