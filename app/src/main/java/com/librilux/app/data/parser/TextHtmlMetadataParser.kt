package com.librilux.app.data.parser

import com.librilux.app.domain.model.ExtractedBookMetadata
import java.io.InputStream

/**
 * Lightweight parser for plain text (`.txt`) and `.html`/`.htm` ebooks.
 * Inspects HTML `<title>` and `<meta>` tags or early TXT header lines (`Title:`, `Author:`, `Series:`).
 */
object TextHtmlMetadataParser {

    fun parseHtml(
        inputStream: InputStream,
        fallbackTitle: String,
        fallbackAuthor: String = "Unknown Author"
    ): ExtractedBookMetadata {
        val sampleBytes = readSample(inputStream, 64 * 1024)
        val html = String(sampleBytes, Charsets.UTF_8)

        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: fallbackTitle

        val author = extractHtmlMeta(html, "author")
            ?: extractHtmlMeta(html, "dc.creator")
            ?: fallbackAuthor

        val seriesName = extractHtmlMeta(html, "series")
            ?: extractHtmlMeta(html, "calibre:series")

        val seriesIndex = extractHtmlMeta(html, "series_index")
            ?.toDoubleOrNull()

        val releaseDate = EpubMetadataParser.normalizeDate(
            extractHtmlMeta(html, "date") ?: extractHtmlMeta(html, "dc.date")
        )

        return ExtractedBookMetadata(
            title = decodeBasicHtmlEntities(title),
            author = decodeBasicHtmlEntities(author),
            seriesName = seriesName?.let { decodeBasicHtmlEntities(it) },
            seriesIndex = seriesIndex,
            releaseDate = releaseDate,
            totalLocations = 1
        )
    }

    fun parseTxt(
        inputStream: InputStream,
        fallbackTitle: String,
        fallbackAuthor: String = "Unknown Author"
    ): ExtractedBookMetadata {
        val sampleBytes = readSample(inputStream, 32 * 1024)
        val text = String(sampleBytes, Charsets.UTF_8)
        val lines = text.lineSequence().take(40).map { it.trim() }.toList()

        var title: String? = null
        var author: String? = null
        var seriesName: String? = null
        var seriesIndex: Double? = null
        var releaseDate: String? = null

        for (line in lines) {
            when {
                line.startsWith("Title:", ignoreCase = true) && title == null -> {
                    title = line.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                }
                line.startsWith("Author:", ignoreCase = true) && author == null -> {
                    author = line.substringAfter(":").trim().takeIf { it.isNotEmpty() }
                }
                line.startsWith("Series:", ignoreCase = true) && seriesName == null -> {
                    val rawSeries = line.substringAfter(":").trim()
                    val match = Regex("""^(.*?)\s*#(\d+(?:\.\d+)?)$""").find(rawSeries)
                    if (match != null) {
                        seriesName = match.groupValues[1].trim()
                        seriesIndex = match.groupValues[2].toDoubleOrNull()
                    } else {
                        seriesName = rawSeries.takeIf { it.isNotEmpty() }
                    }
                }
                (line.startsWith("Release Date:", ignoreCase = true) ||
                    line.startsWith("Date:", ignoreCase = true)) && releaseDate == null -> {
                    releaseDate = EpubMetadataParser.normalizeDate(line.substringAfter(":"))
                }
            }
        }

        val estimatedPages = (sampleBytes.size / 1800).coerceAtLeast(1)

        return ExtractedBookMetadata(
            title = title ?: fallbackTitle,
            author = author ?: fallbackAuthor,
            seriesName = seriesName,
            seriesIndex = seriesIndex,
            releaseDate = releaseDate,
            totalLocations = estimatedPages
        )
    }

    private fun extractHtmlMeta(html: String, metaName: String): String? {
        val pattern1 = Regex(
            """<meta[^>]+name\s*=\s*["']${Regex.escape(metaName)}["'][^>]+content\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val pattern2 = Regex(
            """<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+name\s*=\s*["']${Regex.escape(metaName)}["']""",
            RegexOption.IGNORE_CASE
        )
        return (pattern1.find(html) ?: pattern2.find(html))?.groupValues?.get(1)?.trim()
    }

    private fun decodeBasicHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun readSample(inputStream: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < maxBytes) {
            val r = inputStream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (r <= 0) break
            out.write(buf, 0, r)
            total += r
        }
        return out.toByteArray()
    }
}

