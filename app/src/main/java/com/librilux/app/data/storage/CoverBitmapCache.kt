package com.librilux.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight in-memory LRU cache for book cover [Bitmap]s.
 * Avoids third-party image loading libraries while providing smooth, jank-free scrolling
 * in Library Grid and Technical List views. The underlying cover files live inside the
 * user's designated Library Directory (`cover.jpg` or `.covers/`), never in app-private storage.
 */
object CoverBitmapCache {

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSizeKb = (maxMemoryKb / 8).coerceAtLeast(4096)

    private val memoryCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
            return bitmap.byteCount / 1024
        }
    }

    fun getCached(coverUri: String?): Bitmap? {
        if (coverUri.isNullOrBlank()) return null
        return memoryCache.get(coverUri)
    }

    fun clear() {
        memoryCache.evictAll()
    }

    suspend fun loadBitmap(context: Context, coverUri: String?): Bitmap? {
        if (coverUri.isNullOrBlank()) return null
        memoryCache.get(coverUri)?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(coverUri)
                // First pass to check bounds
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }

                val sampleSize = calculateInSampleSize(boundsOpts, reqWidth = 360, reqHeight = 540)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }

                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }

                if (bmp != null) {
                    memoryCache.put(coverUri, bmp)
                }
                bmp
            }.getOrNull()
        }
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val (height: Int, width: Int) = options.outHeight to options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}

