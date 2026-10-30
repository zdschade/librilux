package com.librilux.app.domain

import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.ReaderSettings
import kotlin.math.ceil
import kotlin.math.max

/**
 * Represents a paragraph rendered on a page, preserving its original index within its [BookChapter]
 * so highlights, bookmarks, and search results stay synced across Paged and Infinite Scroll modes.
 */
data class PageParagraph(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val text: String,
    val isChapterTitle: Boolean = false
)

/**
 * A single screen-sized page in Paged reading mode.
 */
data class ReaderPage(
    val globalPageIndex: Int,
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageInChapter: Int,
    val totalPagesInChapter: Int,
    val startParagraphIndex: Int,
    val endParagraphIndex: Int,
    val paragraphs: List<PageParagraph>
)

object ReaderPaginator {

    /**
     * Dynamically paginates [chapters] into screen-sized [ReaderPage]s based on [settings]
     * and viewport dimensions (`viewportWidthDp`, `viewportHeightDp`).
     */
    fun paginate(
        chapters: List<BookChapter>,
        settings: ReaderSettings,
        viewportWidthDp: Int = 380,
        viewportHeightDp: Int = 680
    ): List<ReaderPage> {
        if (chapters.isEmpty()) return emptyList()

        val usableWidthDp = (viewportWidthDp - settings.horizontalMarginDp * 2).coerceAtLeast(180)
        // Reserve vertical space for top/bottom reader status bars (~88dp)
        val usableHeightDp = (viewportHeightDp - 96).coerceAtLeast(240)

        // Average character width in sp is ~0.52 * fontSizeSp
        val avgCharWidthDp = (settings.fontSizeSp * 0.53f).coerceAtLeast(6f)
        val charsPerLine = (usableWidthDp / avgCharWidthDp).toInt().coerceAtLeast(20)
        val lineHeightDp = (settings.fontSizeSp * settings.lineHeightMultiplier).coerceAtLeast(14f)
        val maxLinesPerPage = (usableHeightDp / lineHeightDp).toInt().coerceAtLeast(8)
        val paraGapLines = (settings.paragraphSpacingDp / lineHeightDp).coerceAtLeast(0.2f)

        val allPages = mutableListOf<ReaderPage>()

        for (chapter in chapters) {
            val chapterRawPages = mutableListOf<List<PageParagraph>>()
            var currentPageParas = mutableListOf<PageParagraph>()
            var currentLinesUsed = 0f

            // Add chapter heading at top of first page of chapter
            currentPageParas.add(
                PageParagraph(
                    chapterIndex = chapter.index,
                    paragraphIndex = 0,
                    text = chapter.title,
                    isChapterTitle = true
                )
            )
            currentLinesUsed += 2.6f

            for ((pIdx, paraText) in chapter.paragraphs.withIndex()) {
                // Skip duplicate heading if paragraph 0 is identical to chapter.title
                if (pIdx == 0 && paraText.equals(chapter.title, ignoreCase = true)) {
                    continue
                }

                val estimatedLines = ceil(paraText.length.toFloat() / charsPerLine.toFloat())
                    .coerceAtLeast(1f) + paraGapLines

                if (currentPageParas.isNotEmpty() &&
                    !currentPageParas.all { it.isChapterTitle } &&
                    currentLinesUsed + estimatedLines > maxLinesPerPage
                ) {
                    chapterRawPages.add(currentPageParas)
                    currentPageParas = mutableListOf()
                    currentLinesUsed = 0f
                }

                // If a single massive paragraph exceeds 1.5x maxLinesPerPage, split it into chunks
                if (estimatedLines > maxLinesPerPage * 1.3f) {
                    val maxCharsPerChunk = (charsPerLine * (maxLinesPerPage - 2)).coerceAtLeast(250)
                    val chunks = splitLongParagraph(paraText, maxCharsPerChunk)
                    for (chunk in chunks) {
                        val chunkLines = ceil(chunk.length.toFloat() / charsPerLine.toFloat()) + paraGapLines
                        if (currentPageParas.isNotEmpty() &&
                            !currentPageParas.all { it.isChapterTitle } &&
                            currentLinesUsed + chunkLines > maxLinesPerPage
                        ) {
                            chapterRawPages.add(currentPageParas)
                            currentPageParas = mutableListOf()
                            currentLinesUsed = 0f
                        }
                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = chunk
                            )
                        )
                        currentLinesUsed += chunkLines
                    }
                } else {
                    currentPageParas.add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = paraText
                        )
                    )
                    currentLinesUsed += estimatedLines
                }
            }

            if (currentPageParas.isNotEmpty()) {
                chapterRawPages.add(currentPageParas)
            }

            val totalInChapter = chapterRawPages.size.coerceAtLeast(1)
            for ((pageIdxInChap, pageParas) in chapterRawPages.withIndex()) {
                val nonTitleParas = pageParas.filter { !it.isChapterTitle }
                val startP = nonTitleParas.firstOrNull()?.paragraphIndex ?: 0
                val endP = nonTitleParas.lastOrNull()?.paragraphIndex ?: startP

                allPages.add(
                    ReaderPage(
                        globalPageIndex = allPages.size,
                        chapterIndex = chapter.index,
                        chapterTitle = chapter.title,
                        pageInChapter = pageIdxInChap + 1,
                        totalPagesInChapter = totalInChapter,
                        startParagraphIndex = startP,
                        endParagraphIndex = endP,
                        paragraphs = pageParas
                    )
                )
            }
        }

        return allPages
    }

    /**
     * Finds the [ReaderPage] index matching a given `(chapterIndex, paragraphIndex)`.
     */
    fun findPageIndexForPosition(
        pages: List<ReaderPage>,
        chapterIndex: Int,
        paragraphIndex: Int
    ): Int {
        if (pages.isEmpty()) return 0
        val exact = pages.indexOfFirst { page ->
            page.chapterIndex == chapterIndex &&
                paragraphIndex in page.startParagraphIndex..max(page.startParagraphIndex, page.endParagraphIndex)
        }
        if (exact >= 0) return exact

        val firstInChapter = pages.indexOfFirst { it.chapterIndex == chapterIndex }
        if (firstInChapter >= 0) return firstInChapter

        return 0
    }

    /**
     * Performs full-text search across all chapters and returns up to [maxResults] matches.
     */
    fun searchInChapters(
        chapters: List<BookChapter>,
        query: String,
        maxResults: Int = 150
    ): List<InBookSearchResult> {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return emptyList()

        val results = mutableListOf<InBookSearchResult>()
        for (chapter in chapters) {
            for ((pIdx, para) in chapter.paragraphs.withIndex()) {
                var searchFrom = 0
                while (searchFrom < para.length) {
                    val matchIdx = para.indexOf(cleanQuery, startIndex = searchFrom, ignoreCase = true)
                    if (matchIdx < 0) break

                    val snippetStart = (matchIdx - 45).coerceAtLeast(0)
                    val snippetEnd = (matchIdx + cleanQuery.length + 55).coerceAtMost(para.length)
                    val prefix = if (snippetStart > 0) "…" else ""
                    val suffix = if (snippetEnd < para.length) "…" else ""
                    val snippet = prefix + para.substring(snippetStart, snippetEnd).trim() + suffix

                    results.add(
                        InBookSearchResult(
                            chapterIndex = chapter.index,
                            chapterTitle = chapter.title,
                            paragraphIndex = pIdx,
                            snippet = snippet,
                            matchQuery = cleanQuery
                        )
                    )
                    if (results.size >= maxResults) return results
                    searchFrom = matchIdx + cleanQuery.length
                }
            }
        }
        return results
    }

    /**
     * Finds the next book in the same series in the user's library for Seamless Series Reading.
     */
    fun findNextBookInSeries(
        currentBook: BookItem,
        allLibraryBooks: List<BookItem>
    ): BookItem? {
        val enriched = LibraryOrganizer.enrichBooksWithFuzzySeries(allLibraryBooks)
        val enrichedCurrent = enriched.firstOrNull { it.id == currentBook.id } ?: currentBook
        val seriesName = enrichedCurrent.seriesName?.takeIf { it.isNotBlank() } ?: return null

        val sameSeriesBooks = enriched.filter { candidate ->
            candidate.id != enrichedCurrent.id &&
                !candidate.seriesName.isNullOrBlank() &&
                SeriesHeuristics.areSeriesNamesFuzzyMatch(candidate.seriesName, seriesName)
        }
        if (sameSeriesBooks.isEmpty()) return null

        val currentIndex = enrichedCurrent.seriesIndex
        if (currentIndex != null) {
            // Find the book with the smallest seriesIndex strictly greater than currentIndex
            val nextByIndex = sameSeriesBooks
                .filter { it.seriesIndex != null && it.seriesIndex > currentIndex }
                .minByOrNull { it.seriesIndex!! }
            if (nextByIndex != null) return nextByIndex
        }

        // Fallback if books don't have numeric series indices: sort by release date then title
        val ordered = LibraryOrganizer.sortBooks(
            books = sameSeriesBooks + enrichedCurrent,
            sortField = com.librilux.app.domain.model.SortField.SERIES_INDEX,
            sortOrder = com.librilux.app.domain.model.SortOrder.ASC
        )
        val pos = ordered.indexOfFirst { it.id == enrichedCurrent.id }
        return if (pos >= 0 && pos + 1 < ordered.size) ordered[pos + 1] else null
    }

    private fun splitLongParagraph(text: String, maxChars: Int): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val endCandidate = minOf(start + maxChars, text.length)
            if (endCandidate == text.length) {
                out.add(text.substring(start).trim())
                break
            }
            // Prefer splitting at a sentence boundary or space
            val sentenceBreak = text.lastIndexOf(". ", endCandidate)
            val spaceBreak = text.lastIndexOf(' ', endCandidate)
            val splitAt = when {
                sentenceBreak > start + maxChars / 2 -> sentenceBreak + 1
                spaceBreak > start + maxChars / 2 -> spaceBreak
                else -> endCandidate
            }
            out.add(text.substring(start, splitAt).trim())
            start = splitAt
        }
        return out.filter { it.isNotEmpty() }
    }
}

