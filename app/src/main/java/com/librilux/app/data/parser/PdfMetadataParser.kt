package com.librilux.app.data.parser

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.librilux.app.domain.model.ExtractedBookMetadata
import java.io.ByteArrayOutputStream
import java.io.FileInputStream

/**
 * Lightweight native PDF metadata and cover extractor using Android's built-in [PdfRenderer].
 * Renders Page 1 onto a clean white bitmap for the library cover thumbnail and inspects
 * the PDF Info dictionary for Title and Author strings.
 */
object PdfMetadataParser {

    fun parse(
        pfd: ParcelFileDescriptor,
        fallbackTitle: String,
        fallbackAuthor: String = "Unknown Author"
    ): ExtractedBookMetadata {
        var title: String? = null
        var author: String? = null
        var releaseDate: String? = null

        // Scan first 64KB and last 32KB for PDF /Title and /Author dictionary strings
        runCatching {
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val channel = fis.channel
                val size = channel.size()
                val headSize = minOf(size, 65536L).toInt()
                val headBuf = java.nio.ByteBuffer.allocate(headSize)
                channel.read(headBuf, 0L)
                val headStr = String(headBuf.array(), Charsets.ISO_8859_1)

                val tailStr = if (size > 65536L) {
                    val tailSize = minOf(size - 65536L, 65536L).toInt()
                    val tailBuf = java.nio.ByteBuffer.allocate(tailSize)
                    channel.read(tailBuf, size - tailSize)
                    String(tailBuf.array(), Charsets.ISO_8859_1)
                } else ""

                val combined = "$headStr\n$tailStr"
                title = extractPdfDictString(combined, "Title")
                author = extractPdfDictString(combined, "Author")
                val rawCreation = extractPdfDictString(combined, "CreationDate")
                if (rawCreation != null) {
                    val yearMatch = Regex("""D:(\d{4})(\d{2})?(\d{2})?""").find(rawCreation)
                    if (yearMatch != null) {
                        val y = yearMatch.groupValues[1]
                        val m = yearMatch.groupValues.getOrNull(2)?.takeIf { it.length == 2 }
                        val d = yearMatch.groupValues.getOrNull(3)?.takeIf { it.length == 2 }
                        releaseDate = if (m != null && d != null) "$y-$m-$d" else y
                    }
                }
            }
        }

        var pageCount = 1
        var coverBytes: ByteArray? = null

        runCatching {
            PdfRenderer(pfd).use { renderer ->
                pageCount = renderer.pageCount.coerceAtLeast(1)
                if (renderer.pageCount > 0) {
                    renderer.openPage(0).use { page ->
                        val targetWidth = 420
                        val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.4f
                        val targetHeight = (targetWidth * aspect).toInt().coerceIn(200, 800)
                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val baos = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                        bitmap.recycle()
                        coverBytes = baos.toByteArray()
                    }
                }
            }
        }

        return ExtractedBookMetadata(
            title = title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
            author = author?.takeIf { it.isNotBlank() } ?: fallbackAuthor,
            releaseDate = releaseDate,
            coverBytes = coverBytes,
            totalLocations = pageCount
        )
    }

    internal fun extractPdfDictString(pdfContent: String, key: String): String? {
        val regex = Regex("""/$key\s*\(([^()\\]*(?:\\.[^()\\]*)*)\)""")
        val match = regex.find(pdfContent) ?: return null
        val raw = match.groupValues[1]
            .replace("\\(", "(")
            .replace("\\)", ")")
            .replace("\\n", " ")
            .replace("\\r", "")
            .trim()
        // Reject binary/UTF-16BE BOM strings that look garbled in ASCII
        if (raw.startsWith("\u00FE\u00FF") || raw.any { it.code < 32 && it != '\t' }) {
            return null
        }
        return raw.takeIf { it.length in 2..180 }
    }
}

