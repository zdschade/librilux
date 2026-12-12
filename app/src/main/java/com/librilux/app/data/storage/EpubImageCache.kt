package com.librilux.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/**
 * In-memory cache for embedded EPUB illustrations and ornaments.
 * Operates strictly in RAM (`LruCache`) to honor the Zero App-Private Storage rule.
 */
object EpubImageCache {

    // Up to 24 MB of compressed image bytes for active EPUB
    private val compressedBytesCache = object : LruCache<String, ByteArray>(24 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = (value.size / 1024).coerceAtLeast(1)
    }

    // Up to 20 MB of decoded Bitmaps for instant page turns
    private val decodedBitmapCache = object : LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun putCompressedImage(entryPath: String, bytes: ByteArray) {
        val norm = normalizeEntryKey(entryPath)
        runCatching { compressedBytesCache.put(norm, bytes) }
    }

    fun getCachedBitmap(entryPath: String): Bitmap? {
        val norm = normalizeEntryKey(entryPath)
        return decodedBitmapCache.get(norm)
    }

    suspend fun loadBitmap(
        context: Context,
        epubUriString: String?,
        entryPath: String,
        maxDimensionPx: Int = 1280
    ): Bitmap? = withContext(Dispatchers.IO) {
        val norm = normalizeEntryKey(entryPath)
        decodedBitmapCache.get(norm)?.let { return@withContext it }

        var rawBytes = compressedBytesCache.get(norm)
        if (rawBytes == null && !epubUriString.isNullOrBlank()) {
            rawBytes = extractSingleEntryFromEpub(context, epubUriString, norm)
            if (rawBytes != null) {
                compressedBytesCache.put(norm, rawBytes)
            }
        }
        val bytes = rawBytes ?: return@withContext null

        runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            var sampleSize = 1
            while (
                boundsOpts.outWidth / sampleSize > maxDimensionPx ||
                boundsOpts.outHeight / sampleSize > maxDimensionPx
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.also { bmp ->
                decodedBitmapCache.put(norm, bmp)
            }
        }.getOrNull()
    }

    /**
     * Decodes a higher-resolution bitmap (up to [maxDimensionPx]) for the fullscreen zoom viewer
     * without evicting entries from the page-turn [decodedBitmapCache].
     */
    suspend fun loadFullResBitmap(
        context: Context,
        epubUriString: String?,
        entryPath: String,
        maxDimensionPx: Int = 2560
    ): Bitmap? = withContext(Dispatchers.IO) {
        val norm = normalizeEntryKey(entryPath)
        var rawBytes = compressedBytesCache.get(norm)
        if (rawBytes == null && !epubUriString.isNullOrBlank()) {
            rawBytes = extractSingleEntryFromEpub(context, epubUriString, norm)
            if (rawBytes != null) {
                compressedBytesCache.put(norm, rawBytes)
            }
        }
        val bytes = rawBytes ?: return@withContext decodedBitmapCache.get(norm)

        runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            var sampleSize = 1
            while (
                boundsOpts.outWidth / sampleSize > maxDimensionPx ||
                boundsOpts.outHeight / sampleSize > maxDimensionPx
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull() ?: decodedBitmapCache.get(norm)
    }

    /**
     * Fast header inspection to determine `width / height` aspect ratio of an image without
     * allocating pixel memory. Works both on Android and in JVM unit tests.
     */
    fun readImageAspectRatio(bytes: ByteArray): Float {
        readDimensionsFromHeader(bytes)?.let { (w, h) ->
            if (w > 0 && h > 0) return (w.toFloat() / h.toFloat()).coerceIn(0.2f, 15.0f)
        }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.2f, 15.0f)
            } else {
                0.75f
            }
        }.getOrDefault(0.75f)
    }

    /**
     * Fast header inspection to determine natural (width, height) pixel dimensions of an image
     * without decoding pixels into RAM.
     */
    fun readImageDimensions(bytes: ByteArray): Pair<Int, Int>? {
        readDimensionsFromHeader(bytes)?.let { (w, h) ->
            if (w > 0 && h > 0) return w to h
        }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                opts.outWidth to opts.outHeight
            } else null
        }.getOrNull()
    }

    internal fun readDimensionsFromHeader(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 24) return null
        // 1. PNG: 89 50 4E 47 0D 0A 1A 0A + IHDR chunk at offset 16 (width 4B, height 4B)
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            val buf = ByteBuffer.wrap(bytes, 16, 8).order(ByteOrder.BIG_ENDIAN)
            return buf.int to buf.int
        }
        // 2. GIF: "GIF87a" or "GIF89a" (width 2B LE at 6, height 2B LE at 8)
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
            val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
            val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            return w to h
        }
        // 3. JPEG: FF D8 ... scan for SOF0..SOF3 markers (FF C0, FF C1, FF C2)
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            var pos = 2
            while (pos + 9 < bytes.size) {
                if (bytes[pos] != 0xFF.toByte()) {
                    pos++
                    continue
                }
                val marker = bytes[pos + 1].toInt() and 0xFF
                if (marker == 0xFF) {
                    pos++
                    continue
                }
                if (marker in 0xC0..0xC3) {
                    val h = ((bytes[pos + 5].toInt() and 0xFF) shl 8) or (bytes[pos + 6].toInt() and 0xFF)
                    val w = ((bytes[pos + 7].toInt() and 0xFF) shl 8) or (bytes[pos + 8].toInt() and 0xFF)
                    return w to h
                }
                if (marker == 0xD8 || marker == 0xD9 || marker in 0xD0..0xD7) {
                    pos += 2
                } else {
                    val segLen = ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
                    if (segLen < 2) break
                    pos += 2 + segLen
                }
            }
        }
        // 4. WebP: "RIFF" .... "WEBP"
        if (bytes.size >= 30 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            if (bytes[12] == 'V'.code.toByte() && bytes[13] == 'P'.code.toByte() &&
                bytes[14] == '8'.code.toByte() && bytes[15] == 'X'.code.toByte() && bytes.size >= 30
            ) {
                val w = 1 + ((bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8) or ((bytes[26].toInt() and 0xFF) shl 16))
                val h = 1 + ((bytes[27].toInt() and 0xFF) or ((bytes[28].toInt() and 0xFF) shl 8) or ((bytes[29].toInt() and 0xFF) shl 16))
                return w to h
            }
        }
        // 5. SVG: inspect first 2048 characters for viewBox or width/height
        if (bytes.size > 10) {
            val headStr = String(bytes.sliceArray(0 until minOf(bytes.size, 2048)), Charsets.UTF_8).lowercase()
            if (headStr.contains("<svg")) {
                val viewBoxMatch = Regex("""viewbox\s*=\s*["']\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)""").find(headStr)
                if (viewBoxMatch != null) {
                    val w = viewBoxMatch.groupValues[3].toFloatOrNull()?.toInt() ?: 0
                    val h = viewBoxMatch.groupValues[4].toFloatOrNull()?.toInt() ?: 0
                    if (w > 0 && h > 0) return w to h
                }
                val wMatch = Regex("""width\s*=\s*["']\s*(\d+)""").find(headStr)
                val hMatch = Regex("""height\s*=\s*["']\s*(\d+)""").find(headStr)
                val w = wMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val h = hMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (w > 0 && h > 0) return w to h
            }
        }
        return null
    }

    private fun extractSingleEntryFromEpub(
        context: Context,
        epubUriString: String,
        normalizedTarget: String
    ): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(epubUriString))?.use { stream ->
                ZipInputStream(stream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = normalizeEntryKey(entry.name)
                            if (name.equals(normalizedTarget, ignoreCase = true) ||
                                name.endsWith("/$normalizedTarget", ignoreCase = true)
                            ) {
                                val out = ByteArrayOutputStream()
                                val buf = ByteArray(8192)
                                var total = 0
                                while (true) {
                                    val r = zis.read(buf)
                                    if (r <= 0) break
                                    total += r
                                    if (total > 12 * 1024 * 1024) return null
                                    out.write(buf, 0, r)
                                }
                                return out.toByteArray()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                    null
                }
            }
        }.getOrNull()
    }

    private fun normalizeEntryKey(path: String): String {
        return path.replace('\\', '/').trimStart('/')
    }
}

