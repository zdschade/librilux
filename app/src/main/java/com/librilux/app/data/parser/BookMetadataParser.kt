package com.librilux.app.data.parser

import android.content.ContentResolver
import android.net.Uri
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.ExtractedBookMetadata

/**
 * Unified coordinator that extracts book metadata and cover artwork across all supported
 * formats (`EPUB`, `MOBI`, `AZW`, `AZW3`, `PDF`, `TXT`, `HTML`), combining embedded metadata
 * with [SeriesHeuristics] and Calibre folder structure analysis.
 */
object BookMetadataParser {

    fun inferFromPathAndFilename(
        fileName: String,
        relativePath: String = ""
    ): FilenameHeuristics {
        val baseName = fileName.substringBeforeLast('.').replace('_', ' ').trim()
        val pathSegments = relativePath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(fileName, ignoreCase = true) }

        var inferredAuthor: String? = null
        var inferredSeries: String? = null
        var inferredSeriesIndex: Double? = null
        var workingTitle = baseName

        // Check folder hierarchy if present (e.g. Author/Title or Author/Series/Title)
        if (pathSegments.size >= 2) {
            inferredAuthor = pathSegments[0]
            if (pathSegments.size >= 3) {
                inferredSeries = pathSegments[1]
            }
        }

        // First check bracketed or parenthesized series in filename: e.g. "[Dune #1]" or "(Foundation 2)"
        val bracketSeriesRegex = Regex(
            """[\[\(]([^\]\)]+?)\s*(?:,\s*|\s+)(?:#|Book\s+#?|Vol\.?\s*#?|Volume\s+#?)(\d+(?:\.\d+)?)[\]\)]""",
            RegexOption.IGNORE_CASE
        )
        val bracketMatch = bracketSeriesRegex.find(workingTitle)
        if (bracketMatch != null) {
            inferredSeries = bracketMatch.groupValues[1].trim(' ', ',', '-', ':')
            inferredSeriesIndex = bracketMatch.groupValues[2].toDoubleOrNull()
            workingTitle = workingTitle.removeRange(bracketMatch.range).trim(' ', '-', '_', ':')
        }

        // Check "Author - [Series #1] - Title" or "Author - Title"
        val dashParts = workingTitle.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        if (dashParts.size >= 3) {
            if (inferredAuthor == null) inferredAuthor = dashParts[0]
            val middle = dashParts[1]
            val seriesMatch = Regex("""^(.*?)\s*(?:#|Book\s+|Vol\.?\s*)?(\d+(?:\.\d+)?)$""", RegexOption.IGNORE_CASE).find(middle)
            if (seriesMatch != null && seriesMatch.groupValues[1].isNotBlank()) {
                inferredSeries = seriesMatch.groupValues[1].trim(' ', ',', '-', ':')
                inferredSeriesIndex = seriesMatch.groupValues[2].toDoubleOrNull()
            }
            workingTitle = dashParts.drop(2).joinToString(" - ")
        } else if (dashParts.size == 2) {
            val leadingIdx = dashParts[0].toDoubleOrNull()
            if (leadingIdx != null) {
                if (inferredSeriesIndex == null) inferredSeriesIndex = leadingIdx
                workingTitle = dashParts[1]
            } else {
                // Could be "Author - Title" OR "Title - Series, Book 12"
                val titleHeuristic = SeriesHeuristics.extractFromTitle(workingTitle)
                if (titleHeuristic.seriesName != null) {
                    inferredSeries = titleHeuristic.seriesName
                    inferredSeriesIndex = titleHeuristic.seriesIndex ?: inferredSeriesIndex
                    workingTitle = titleHeuristic.cleanTitle
                } else {
                    if (inferredAuthor == null) inferredAuthor = dashParts[0]
                    workingTitle = dashParts[1]
                }
            }
        }

        // Run SeriesHeuristics on workingTitle in case it's "Apotheosis: The Beginning After the End, Book 12"
        val seriesParsed = SeriesHeuristics.extractFromTitle(workingTitle)
        if (inferredSeries == null && !seriesParsed.seriesName.isNullOrBlank()) {
            inferredSeries = seriesParsed.seriesName
        }
        if (inferredSeriesIndex == null && seriesParsed.seriesIndex != null) {
            inferredSeriesIndex = seriesParsed.seriesIndex
        }

        workingTitle = workingTitle.replace(Regex("""\s*\(\d+\)$"""), "").trim()

        return FilenameHeuristics(
            title = workingTitle.ifEmpty { baseName.ifEmpty { "Untitled Book" } },
            author = inferredAuthor?.takeIf { it.isNotBlank() } ?: "Unknown Author",
            seriesName = inferredSeries?.takeIf { it.isNotBlank() },
            seriesIndex = inferredSeriesIndex
        )
    }

    fun parseFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        format: BookFormat,
        fileName: String,
        relativePath: String = ""
    ): ExtractedBookMetadata {
        val heuristics = inferFromPathAndFilename(fileName, relativePath)

        val extracted = runCatching {
            when (format) {
                BookFormat.EPUB -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        EpubMetadataParser.parse(
                            inputStream = stream,
                            fallbackTitle = heuristics.title,
                            fallbackAuthor = heuristics.author
                        )
                    }
                }
                BookFormat.MOBI, BookFormat.AZW, BookFormat.AZW3 -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        MobiAzwMetadataParser.parse(
                            inputStream = stream,
                            fallbackTitle = heuristics.title,
                            fallbackAuthor = heuristics.author
                        )
                    }
                }
                BookFormat.PDF -> {
                    contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        PdfMetadataParser.parse(
                            pfd = pfd,
                            fallbackTitle = heuristics.title,
                            fallbackAuthor = heuristics.author
                        )
                    }
                }
                BookFormat.HTML -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        TextHtmlMetadataParser.parseHtml(
                            inputStream = stream,
                            fallbackTitle = heuristics.title,
                            fallbackAuthor = heuristics.author
                        )
                    }
                }
                BookFormat.TXT -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        TextHtmlMetadataParser.parseTxt(
                            inputStream = stream,
                            fallbackTitle = heuristics.title,
                            fallbackAuthor = heuristics.author
                        )
                    }
                }
            }
        }.getOrNull()

        if (extracted == null) {
            return ExtractedBookMetadata(
                title = heuristics.title,
                author = heuristics.author,
                seriesName = heuristics.seriesName,
                seriesIndex = heuristics.seriesIndex
            )
        }

        val resolvedTitle = extracted.title.takeIf { it.isNotBlank() } ?: heuristics.title
        val titleSeries = SeriesHeuristics.extractFromTitle(resolvedTitle)

        val resolvedSeriesName = extracted.seriesName?.takeIf { it.isNotBlank() }
            ?: titleSeries.seriesName?.takeIf { it.isNotBlank() }
            ?: heuristics.seriesName

        val resolvedSeriesIndex = extracted.seriesIndex
            ?: titleSeries.seriesIndex
            ?: heuristics.seriesIndex
            ?: SeriesHeuristics.extractBookNumberOnly(resolvedTitle)
            ?: SeriesHeuristics.extractBookNumberOnly(fileName)

        return extracted.copy(
            title = resolvedTitle,
            author = extracted.author.takeIf { it.isNotBlank() && it != "Unknown Author" } ?: heuristics.author,
            seriesName = resolvedSeriesName,
            seriesIndex = resolvedSeriesIndex
        )
    }

    data class FilenameHeuristics(
        val title: String,
        val author: String,
        val seriesName: String?,
        val seriesIndex: Double?
    )
}
