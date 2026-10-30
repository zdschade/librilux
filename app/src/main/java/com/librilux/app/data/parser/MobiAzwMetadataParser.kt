package com.librilux.app.data.parser

import com.librilux.app.domain.model.ExtractedBookMetadata
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/**
 * Native binary parser for MOBI (Mobipocket) and Kindle AZW / AZW3 (KF8) files.
 * Parses the PalmDB header, PalmDOC header, MOBI header, and EXTH metadata records
 * to extract title, author, release date, series metadata, DRM status, and embedded cover image.
 */
object MobiAzwMetadataParser {

    fun parse(
        inputStream: InputStream,
        fallbackTitle: String,
        fallbackAuthor: String = "Unknown Author"
    ): ExtractedBookMetadata {
        // Read up to 6MB to capture headers and embedded cover image record
        val bytes = readStreamUpTo(inputStream, maxBytes = 6 * 1024 * 1024)
        if (bytes.size < 78) {
            return ExtractedBookMetadata(title = fallbackTitle, author = fallbackAuthor)
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)

        // PalmDB internal name (first 32 bytes, null-terminated)
        val pdbTitle = String(bytes, 0, 32, Charsets.ISO_8859_1)
            .substringBefore('\u0000')
            .replace('_', ' ')
            .trim()

        val typeAndCreator = String(bytes, 60, 8, Charsets.US_ASCII)
        if (typeAndCreator != "BOOKMOBI" && typeAndCreator != "TEXtREAd") {
            return ExtractedBookMetadata(title = fallbackTitle, author = fallbackAuthor)
        }

        val numRecords = buf.getShort(76).toInt() and 0xFFFF
        if (numRecords == 0 || bytes.size < 78 + numRecords * 8) {
            return ExtractedBookMetadata(
                title = pdbTitle.ifEmpty { fallbackTitle },
                author = fallbackAuthor
            )
        }

        val recordOffsets = IntArray(numRecords)
        for (i in 0 until numRecords) {
            recordOffsets[i] = buf.getInt(78 + i * 8)
        }

        val rec0Start = recordOffsets[0]
        if (rec0Start < 0 || rec0Start + 16 > bytes.size) {
            return ExtractedBookMetadata(
                title = pdbTitle.ifEmpty { fallbackTitle },
                author = fallbackAuthor
            )
        }

        // PalmDOC Header (16 bytes at start of Record 0)
        val encryptionType = buf.getShort(rec0Start + 12).toInt() and 0xFFFF
        val textRecordCount = buf.getShort(rec0Start + 8).toInt() and 0xFFFF
        val isDrm = encryptionType != 0

        // Check for "MOBI" magic at rec0Start + 16
        if (rec0Start + 24 > bytes.size) {
            return ExtractedBookMetadata(
                title = pdbTitle.ifEmpty { fallbackTitle },
                author = fallbackAuthor,
                totalLocations = textRecordCount.coerceAtLeast(1),
                isDrmProtected = isDrm
            )
        }

        val mobiMagic = String(bytes, rec0Start + 16, 4, Charsets.US_ASCII)
        if (mobiMagic != "MOBI") {
            return ExtractedBookMetadata(
                title = pdbTitle.ifEmpty { fallbackTitle },
                author = fallbackAuthor,
                totalLocations = textRecordCount.coerceAtLeast(1),
                isDrmProtected = isDrm
            )
        }

        val mobiHeaderLength = buf.getInt(rec0Start + 20)
        val textEncodingCode = if (rec0Start + 32 <= bytes.size) buf.getInt(rec0Start + 28) else 65001
        val charset: Charset = if (textEncodingCode == 65001) Charsets.UTF_8 else Charsets.ISO_8859_1

        // Full title from MOBI header
        var fullTitle: String? = null
        if (rec0Start + 92 <= bytes.size) {
            val fullNameOffset = buf.getInt(rec0Start + 84)
            val fullNameLength = buf.getInt(rec0Start + 88)
            if (fullNameOffset > 0 && fullNameLength in 1..1024 &&
                rec0Start + fullNameOffset + fullNameLength <= bytes.size
            ) {
                fullTitle = String(bytes, rec0Start + fullNameOffset, fullNameLength, charset).trim()
            }
        }

        val firstImageRecordIndex = if (rec0Start + 112 <= bytes.size) {
            buf.getInt(rec0Start + 108)
        } else {
            -1
        }

        val exthFlags = if (rec0Start + 132 <= bytes.size) {
            buf.getInt(rec0Start + 128)
        } else {
            0
        }

        var author: String? = null
        var releaseDate: String? = null
        var description: String? = null
        var seriesName: String? = null
        var seriesIndex: Double? = null
        var exthTitle: String? = null
        var coverRecordOffset = -1

        // Parse EXTH header if bit 0x40 is set
        val exthStart = rec0Start + 16 + mobiHeaderLength
        if ((exthFlags and 0x40) != 0 && exthStart + 12 <= bytes.size) {
            val exthMagic = String(bytes, exthStart, 4, Charsets.US_ASCII)
            if (exthMagic == "EXTH") {
                val exthRecordCount = buf.getInt(exthStart + 8)
                var pos = exthStart + 12
                for (r in 0 until exthRecordCount) {
                    if (pos + 8 > bytes.size) break
                    val recType = buf.getInt(pos)
                    val recLen = buf.getInt(pos + 4)
                    if (recLen < 8 || pos + recLen > bytes.size) break
                    val payloadLen = recLen - 8
                    val payloadStart = pos + 8

                    when (recType) {
                        100 -> { // Author
                            val a = String(bytes, payloadStart, payloadLen, charset).trim()
                            if (a.isNotEmpty()) {
                                author = if (author == null) a else "$author, $a"
                            }
                        }
                        103 -> { // Description
                            description = String(bytes, payloadStart, payloadLen, charset).trim()
                        }
                        106 -> { // Publishing date
                            val rawDate = String(bytes, payloadStart, payloadLen, charset).trim()
                            releaseDate = EpubMetadataParser.normalizeDate(rawDate)
                        }
                        201 -> { // CoverOffset (uint32)
                            if (payloadLen == 4) {
                                coverRecordOffset = buf.getInt(payloadStart)
                            }
                        }
                        503 -> { // Updated Title
                            val t = String(bytes, payloadStart, payloadLen, charset).trim()
                            if (t.isNotEmpty()) exthTitle = t
                        }
                        529 -> { // Series Name (Calibre / Kindle)
                            val s = String(bytes, payloadStart, payloadLen, charset).trim()
                            if (s.isNotEmpty()) seriesName = s
                        }
                        530 -> { // Series Index
                            val idxStr = String(bytes, payloadStart, payloadLen, charset).trim()
                            seriesIndex = idxStr.toDoubleOrNull()
                        }
                    }
                    pos += recLen
                }
            }
        }

        // Extract embedded cover image bytes if available
        var coverBytes: ByteArray? = null
        if (firstImageRecordIndex > 0 && coverRecordOffset >= 0) {
            val targetRecord = firstImageRecordIndex + coverRecordOffset
            if (targetRecord in 0 until numRecords) {
                val imgStart = recordOffsets[targetRecord]
                val imgEnd = if (targetRecord + 1 < numRecords) recordOffsets[targetRecord + 1] else bytes.size
                if (imgStart in 0 until imgEnd && imgEnd <= bytes.size && (imgEnd - imgStart) in 64..(4 * 1024 * 1024)) {
                    coverBytes = bytes.copyOfRange(imgStart, imgEnd)
                }
            }
        }

        val resolvedTitle = exthTitle?.takeIf { it.isNotBlank() }
            ?: fullTitle?.takeIf { it.isNotBlank() }
            ?: pdbTitle.ifEmpty { fallbackTitle }

        val titleSeries = SeriesHeuristics.extractFromTitle(resolvedTitle)
        val finalSeriesName = seriesName?.takeIf { it.isNotBlank() } ?: titleSeries.seriesName
        val finalSeriesIndex = seriesIndex ?: titleSeries.seriesIndex
            ?: if (!finalSeriesName.isNullOrBlank()) SeriesHeuristics.extractBookNumberOnly(resolvedTitle) else null

        return ExtractedBookMetadata(
            title = resolvedTitle,
            author = author ?: fallbackAuthor,
            seriesName = finalSeriesName,
            seriesIndex = finalSeriesIndex,
            releaseDate = releaseDate,
            description = description,
            coverBytes = coverBytes,
            totalLocations = textRecordCount.coerceAtLeast(1),
            isDrmProtected = isDrm
        )
    }

    private fun readStreamUpTo(inputStream: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val r = inputStream.read(buf, 0, toRead)
            if (r <= 0) break
            out.write(buf, 0, r)
            total += r
        }
        return out.toByteArray()
    }
}

