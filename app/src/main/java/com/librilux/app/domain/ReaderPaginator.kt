package com.librilux.app.domain

import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.InlineStyleSpan
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.RichTextStyles
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Represents a paragraph (or sliced paragraph continuation, or embedded image) rendered on a page,
 * preserving its original [paragraphIndex] and [charStartInParagraph] within its [BookChapter]
 * so highlights, bookmarks, and search results stay synced across Paged and Infinite Scroll modes.
 */
data class PageParagraph(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val text: String,
    val spans: List<InlineStyleSpan> = emptyList(),
    val charStartInParagraph: Int = 0,
    val imageEntryPath: String? = null,
    val imageAspectRatio: Float = 0.75f,
    val isChapterTitle: Boolean = false,
    val isSubheading: Boolean = false,
    val isContinuationFromPreviousPage: Boolean = false,
    val continuesOnNextPage: Boolean = false
) {
    val isImage: Boolean get() = !imageEntryPath.isNullOrBlank()
}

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
     * Dynamically paginates [chapters] into full-height [ReaderPage]s based on [settings]
     * and exact viewport dimensions (`viewportWidthDp`, `viewportHeightDp`, `density`, `fontScale`).
     *
     * Uses Android's native [StaticLayout] text measurement when running on device (with a fast
     * proportional word-wrap fallback in JVM unit tests) and slices paragraphs at exact line
     * boundaries so every page fills the full screen height dynamically.
     */
    fun paginate(
        chapters: List<BookChapter>,
        settings: ReaderSettings,
        viewportWidthDp: Int = 380,
        viewportHeightDp: Int = 680,
        density: Float = 2.75f,
        fontScale: Float = 1.0f
    ): List<ReaderPage> {
        if (chapters.isEmpty()) return emptyList()

        val usableWidthDp = (viewportWidthDp - settings.horizontalMarginDp * 2).coerceAtLeast(180).toFloat()
        // Top padding is 12dp and bottom status strip is 24dp -> 36dp total chrome
        val usableHeightDp = (viewportHeightDp - 40).coerceAtLeast(240).toFloat()

        val lineHeightDp = (settings.fontSizeSp * settings.lineHeightMultiplier * fontScale).coerceAtLeast(14f)
        val headingLineHeightDp = (settings.fontSizeSp * 1.45f * fontScale).coerceAtLeast(18f)
        val paraGapDp = settings.paragraphSpacingDp.toFloat().coerceAtLeast(0f)

        val usableWidthPx = (usableWidthDp * density).toInt().coerceAtLeast(200)
        val bodyTextPaint = createBodyTextPaint(settings, density, fontScale)

        val allPages = mutableListOf<ReaderPage>()

        for (chapter in chapters) {
            val chapterRawPages = mutableListOf<List<PageParagraph>>()
            var currentPageParas = mutableListOf<PageParagraph>()
            var usedHeightDp = 0f

            fun flushPage() {
                if (currentPageParas.isNotEmpty()) {
                    chapterRawPages.add(currentPageParas)
                    currentPageParas = mutableListOf()
                    usedHeightDp = 0f
                }
            }

            // 1. Add chapter heading at top of first page of chapter
            val headingLines = measureWrappedLineEnds(
                text = chapter.title,
                spans = emptyList(),
                widthPx = usableWidthPx,
                paint = bodyTextPaint,
                fontSizeSp = settings.fontSizeSp * 1.25f * fontScale,
                usableWidthDp = usableWidthDp,
                fontFamily = settings.fontFamily
            ).size.coerceAtLeast(1)

            currentPageParas.add(
                PageParagraph(
                    chapterIndex = chapter.index,
                    paragraphIndex = 0,
                    text = chapter.title,
                    isChapterTitle = true
                )
            )
            usedHeightDp += headingLines * headingLineHeightDp + 8f + paraGapDp

            val blocks = if (chapter.blocks.isNotEmpty()) {
                chapter.blocks
            } else {
                chapter.paragraphs.map { ChapterBlock(text = it) }
            }

            for ((pIdx, block) in blocks.withIndex()) {
                // Handle embedded image block
                if (block.isImage) {
                    val naturalImageHeightDp = (usableWidthDp / block.imageAspectRatio.coerceIn(0.3f, 3.5f))
                        .coerceIn(90f, usableHeightDp * 0.78f)
                    val requiredDp = naturalImageHeightDp + paraGapDp
                    val remainingDp = usableHeightDp - usedHeightDp

                    if (currentPageParas.isNotEmpty() &&
                        !currentPageParas.all { it.isChapterTitle } &&
                        remainingDp < min(requiredDp, usableHeightDp * 0.45f)
                    ) {
                        flushPage()
                    }

                    currentPageParas.add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = "",
                            imageEntryPath = block.imageEntryPath,
                            imageAspectRatio = block.imageAspectRatio
                        )
                    )
                    usedHeightDp += requiredDp
                    if (usedHeightDp >= usableHeightDp - lineHeightDp) {
                        flushPage()
                    }
                    continue
                }

                val fullText = block.text
                if (fullText.isBlank()) continue

                // Skip duplicate heading if block 0 is identical to chapter.title
                if (pIdx == 0 && fullText.equals(chapter.title, ignoreCase = true)) {
                    continue
                }

                // Slice and pack this paragraph across one or more pages so pages fill the full height
                var sliceOffsetInPara = 0
                var remainingText = fullText
                var remainingSpans = block.spans

                while (remainingText.isNotEmpty()) {
                    val lineEnds = measureWrappedLineEnds(
                        text = remainingText,
                        spans = remainingSpans,
                        widthPx = usableWidthPx,
                        paint = bodyTextPaint,
                        fontSizeSp = settings.fontSizeSp * fontScale,
                        usableWidthDp = usableWidthDp,
                        fontFamily = settings.fontFamily
                    )
                    val totalLines = lineEnds.size.coerceAtLeast(1)
                    val itemLineHeightDp = if (block.isSubheading) headingLineHeightDp else lineHeightDp
                    val remainingDp = usableHeightDp - usedHeightDp
                    val fittingLines = floor((remainingDp + 2f) / itemLineHeightDp).toInt()

                    if (totalLines <= fittingLines) {
                        // Entire remaining paragraph fits on the current page
                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = remainingText,
                                spans = remainingSpans,
                                charStartInParagraph = sliceOffsetInPara,
                                isSubheading = block.isSubheading,
                                isContinuationFromPreviousPage = sliceOffsetInPara > 0,
                                continuesOnNextPage = false
                            )
                        )
                        usedHeightDp += totalLines * itemLineHeightDp + paraGapDp
                        break
                    } else if (fittingLines >= 1 && !block.isSubheading && totalLines >= 2) {
                        // Fit `fittingLines` lines on the bottom of the current page and carry the rest to next page
                        val safeFitLines = fittingLines.coerceIn(1, totalLines - 1)
                        val splitCharIdx = lineEnds[safeFitLines - 1].coerceIn(1, remainingText.length)
                        val firstPartRaw = remainingText.substring(0, splitCharIdx)
                        val firstPartTrimmed = firstPartRaw.trimEnd()

                        if (firstPartTrimmed.isNotEmpty() && splitCharIdx < remainingText.length) {
                            val firstSpans = sliceSpans(remainingSpans, 0, firstPartTrimmed.length)
                            currentPageParas.add(
                                PageParagraph(
                                    chapterIndex = chapter.index,
                                    paragraphIndex = pIdx,
                                    text = firstPartTrimmed,
                                    spans = firstSpans,
                                    charStartInParagraph = sliceOffsetInPara,
                                    isSubheading = false,
                                    isContinuationFromPreviousPage = sliceOffsetInPara > 0,
                                    continuesOnNextPage = true
                                )
                            )
                            flushPage()

                            // Advance past any leading spaces on the continuation
                            var nextStart = splitCharIdx
                            while (nextStart < remainingText.length && remainingText[nextStart].isWhitespace()) {
                                nextStart++
                            }
                            remainingSpans = sliceSpans(remainingSpans, nextStart, remainingText.length)
                            remainingText = remainingText.substring(nextStart)
                            sliceOffsetInPara += nextStart
                            continue
                        }
                    }

                    // Otherwise, if current page already has content, flush it and retry on fresh page
                    if (currentPageParas.isNotEmpty() && !currentPageParas.all { it.isChapterTitle }) {
                        flushPage()
                    } else {
                        // Page is empty (or only has chapter title) and paragraph is still taller than page:
                        // Force-split at max lines per page
                        val maxPageLines = floor(usableHeightDp / itemLineHeightDp).toInt().coerceAtLeast(4)
                        val splitLine = min(maxPageLines, totalLines - 1).coerceAtLeast(1)
                        val splitCharIdx = lineEnds[splitLine - 1].coerceIn(1, remainingText.length)
                        val chunkText = remainingText.substring(0, splitCharIdx).trimEnd()
                        val chunkSpans = sliceSpans(remainingSpans, 0, chunkText.length)

                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = chunkText,
                                spans = chunkSpans,
                                charStartInParagraph = sliceOffsetInPara,
                                isSubheading = block.isSubheading,
                                isContinuationFromPreviousPage = sliceOffsetInPara > 0,
                                continuesOnNextPage = splitCharIdx < remainingText.length
                            )
                        )
                        flushPage()

                        var nextStart = splitCharIdx
                        while (nextStart < remainingText.length && remainingText[nextStart].isWhitespace()) {
                            nextStart++
                        }
                        if (nextStart >= remainingText.length) break
                        remainingSpans = sliceSpans(remainingSpans, nextStart, remainingText.length)
                        remainingText = remainingText.substring(nextStart)
                        sliceOffsetInPara += nextStart
                    }
                }
            }

            flushPage()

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

    internal fun sliceSpans(
        spans: List<InlineStyleSpan>,
        sliceStart: Int,
        sliceEnd: Int
    ): List<InlineStyleSpan> {
        if (spans.isEmpty() || sliceEnd <= sliceStart) return emptyList()
        val len = sliceEnd - sliceStart
        return spans.mapNotNull { sp ->
            val s = (sp.start - sliceStart).coerceIn(0, len)
            val e = (sp.end - sliceStart).coerceIn(0, len)
            if (e > s && sp.styleFlags != 0) InlineStyleSpan(s, e, sp.styleFlags) else null
        }
    }

    private fun createBodyTextPaint(
        settings: ReaderSettings,
        density: Float,
        fontScale: Float
    ): TextPaint? {
        return runCatching {
            val baseTypeface = when (settings.fontFamily) {
                ReaderFontFamily.SERIF -> Typeface.SERIF
                ReaderFontFamily.SANS_SERIF -> Typeface.SANS_SERIF
                ReaderFontFamily.MONOSPACE -> Typeface.MONOSPACE
            }
            val style = when (settings.fontWeight) {
                ReaderFontWeight.REGULAR -> Typeface.NORMAL
                ReaderFontWeight.MEDIUM, ReaderFontWeight.BOLD -> Typeface.BOLD
            }
            val paint = TextPaint().apply {
                isAntiAlias = true
                typeface = Typeface.create(baseTypeface, style)
                textSize = settings.fontSizeSp * density * fontScale
            }
            // Verify real Android runtime (in JVM unit tests measureText returns 0f)
            if (paint.measureText("MMMM") <= 0f) null else paint
        }.getOrNull()
    }

    /**
     * Returns the list of exclusive character end indices for each wrapped line of [text].
     * Uses Android's C++-backed [StaticLayout] on device for exact font & span measurement,
     * with a proportional word-wrapping fallback in JVM unit tests.
     */
    private fun measureWrappedLineEnds(
        text: String,
        spans: List<InlineStyleSpan>,
        widthPx: Int,
        paint: TextPaint?,
        fontSizeSp: Float,
        usableWidthDp: Float,
        fontFamily: ReaderFontFamily
    ): IntArray {
        if (text.isEmpty()) return intArrayOf(0)

        if (paint != null) {
            runCatching {
                val charSeq: CharSequence = if (spans.isEmpty()) {
                    text
                } else {
                    SpannableString(text).apply {
                        for (sp in spans) {
                            val s = sp.start.coerceIn(0, text.length)
                            val e = sp.end.coerceIn(0, text.length)
                            if (e > s) {
                                val isBold = (sp.styleFlags and RichTextStyles.BOLD) != 0
                                val isItalic = (sp.styleFlags and RichTextStyles.ITALIC) != 0
                                if (isBold && isItalic) {
                                    setSpan(StyleSpan(Typeface.BOLD_ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                } else if (isBold) {
                                    setSpan(StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                } else if (isItalic) {
                                    setSpan(StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                if ((sp.styleFlags and RichTextStyles.MONOSPACE) != 0) {
                                    setSpan(TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                            }
                        }
                    }
                }

                val layout = StaticLayout.Builder
                    .obtain(charSeq, 0, charSeq.length, paint, widthPx)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build()

                val count = layout.lineCount.coerceAtLeast(1)
                val ends = IntArray(count)
                for (i in 0 until count) {
                    ends[i] = layout.getLineEnd(i)
                }
                if (ends[count - 1] > 0) return ends
            }
        }

        // Proportional word-wrap fallback (used in JVM unit tests where StaticLayout is stubbed)
        val charWidthFactor = when (fontFamily) {
            ReaderFontFamily.MONOSPACE -> 0.56f
            ReaderFontFamily.SERIF -> 0.43f
            ReaderFontFamily.SANS_SERIF -> 0.44f
        }
        val avgCharDp = (fontSizeSp * charWidthFactor).coerceAtLeast(5f)
        val maxCharsPerLine = (usableWidthDp / avgCharDp).toInt().coerceAtLeast(24)

        val lineEnds = mutableListOf<Int>()
        var lineStart = 0
        val len = text.length
        while (lineStart < len) {
            val rawEnd = min(lineStart + maxCharsPerLine, len)
            if (rawEnd == len) {
                lineEnds.add(len)
                break
            }
            val spaceIdx = text.lastIndexOf(' ', rawEnd)
            val breakAt = if (spaceIdx > lineStart + maxCharsPerLine / 3) {
                spaceIdx + 1
            } else {
                rawEnd
            }
            lineEnds.add(breakAt)
            lineStart = breakAt
        }
        return if (lineEnds.isEmpty()) intArrayOf(len) else lineEnds.toIntArray()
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
            val blocks = if (chapter.blocks.isNotEmpty()) {
                chapter.blocks
            } else {
                chapter.paragraphs.map { ChapterBlock(text = it) }
            }
            for ((pIdx, block) in blocks.withIndex()) {
                val para = block.text
                if (para.isEmpty()) continue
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
            val nextByIndex = sameSeriesBooks
                .filter { it.seriesIndex != null && it.seriesIndex > currentIndex }
                .minByOrNull { it.seriesIndex!! }
            if (nextByIndex != null) return nextByIndex
        }

        val ordered = LibraryOrganizer.sortBooks(
            books = sameSeriesBooks + enrichedCurrent,
            sortField = com.librilux.app.domain.model.SortField.SERIES_INDEX,
            sortOrder = com.librilux.app.domain.model.SortOrder.ASC
        )
        val pos = ordered.indexOfFirst { it.id == enrichedCurrent.id }
        return if (pos >= 0 && pos + 1 < ordered.size) ordered[pos + 1] else null
    }
}
