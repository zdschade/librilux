package com.librilux.app.domain

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.InlineStyleSpan
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.RichTextStyles
import com.librilux.app.domain.model.isAsterismIndicator
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Represents a paragraph (or sliced paragraph continuation, or embedded image) rendered on a page,
 * preserving its original [paragraphIndex], [charStartInParagraph], and chapter-wide character
 * range `[charStartInChapter, charEndInChapter)` so highlights (including cross-page highlights!),
 * bookmarks, and search results stay synced across Paged and Infinite Scroll modes.
 */
data class PageParagraph(
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val text: String,
    val spans: List<InlineStyleSpan> = emptyList(),
    val charStartInParagraph: Int = 0,
    val charStartInChapter: Int = 0,
    val charEndInChapter: Int = text.length,
    val imageEntryPath: String? = null,
    val imageAspectRatio: Float = 0.75f,
    val imageIntrinsicWidth: Int = 0,
    val imageIntrinsicHeight: Int = 0,
    val isChapterTitle: Boolean = false,
    val isSubheading: Boolean = false,
    val textAlignOverride: String? = null,
    val isContinuationFromPreviousPage: Boolean = false,
    val continuesOnNextPage: Boolean = false
) {
    val isImage: Boolean get() = !imageEntryPath.isNullOrBlank()
    val isAsterism: Boolean get() = !isImage && isAsterismIndicator(text)
    val isOrnament: Boolean get() = isImage && (
        (imageIntrinsicHeight in 1..220 && imageIntrinsicWidth > 0) ||
        imageAspectRatio >= 2.0f
    )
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
    val startCharInChapter: Int = 0,
    val endCharInChapter: Int = 0,
    val isFullHeightPage: Boolean = false,
    val paragraphs: List<PageParagraph>
)

object ReaderPaginator {

    /**
     * Pixel-accurate dynamic paginator powered by Compose's own [TextMeasurer].
     * Measures every paragraph using the exact [TextStyle] and pixel width (`usableWidthPx`)
     * that Compose renders on screen, and slices paragraphs at the exact last fitting line
     * (`layout.getLineBottom(lineIdx) <= remainingPx`) so every page fills the full screen height.
     */
    fun paginateWithMeasurer(
        chapters: List<BookChapter>,
        textMeasurer: TextMeasurer,
        bodyFirstLineStyle: TextStyle,
        bodyContinuationStyle: TextStyle,
        headingStyle: TextStyle,
        subheadingStyle: TextStyle,
        usableWidthPx: Int,
        usableHeightPx: Int,
        paraGapPx: Int,
        headingBottomPadPx: Int,
        breakParagraphsAcrossPages: Boolean = true,
        exactChapterIndices: Set<Int>? = null
    ): List<ReaderPage> {
        if (chapters.isEmpty() || usableWidthPx <= 50 || usableHeightPx <= 50) return emptyList()

        val widthConstraints = Constraints(minWidth = usableWidthPx, maxWidth = usableWidthPx)
        val allPages = mutableListOf<ReaderPage>()

        for (chapter in chapters) {
            if (exactChapterIndices != null && chapter.index !in exactChapterIndices) {
                // Fast non-measuring pass for distant chapters during instant initial open
                appendFastEstimatedChapterPages(chapter, allPages)
                continue
            }
            val chapterRawPages = mutableListOf<Pair<List<PageParagraph>, Boolean>>()
            var currentPageParas = mutableListOf<PageParagraph>()
            var usedHeightPx = 0

            fun flushPage(filledScreen: Boolean) {
                if (currentPageParas.isNotEmpty()) {
                    val isFull = filledScreen && usedHeightPx >= (usableHeightPx * 0.84f).toInt()
                    chapterRawPages.add(currentPageParas to isFull)
                    currentPageParas = mutableListOf()
                    usedHeightPx = 0
                }
            }

            // 1. Measure & add chapter title at top of first page of chapter
            val headingAlign = when (chapter.headingAlignOverride) {
                "LEFT" -> TextAlign.Start
                "RIGHT" -> TextAlign.End
                else -> TextAlign.Center
            }
            val headingLayout = textMeasurer.measure(
                text = AnnotatedString(chapter.title),
                style = headingStyle.copy(textAlign = headingAlign),
                constraints = widthConstraints
            )
            currentPageParas.add(
                PageParagraph(
                    chapterIndex = chapter.index,
                    paragraphIndex = 0,
                    text = chapter.title,
                    charStartInChapter = 0,
                    charEndInChapter = 0,
                    isChapterTitle = true,
                    textAlignOverride = chapter.headingAlignOverride
                )
            )
            val headingMeasuredHeight = max(
                headingLayout.size.height,
                if (headingLayout.lineCount > 0) kotlin.math.ceil(headingLayout.getLineBottom(headingLayout.lineCount - 1).toDouble()).toInt() else 0
            )
            usedHeightPx = headingMeasuredHeight + headingBottomPadPx

            val blocks = if (chapter.blocks.isNotEmpty()) {
                chapter.blocks
            } else {
                chapter.paragraphs.map { ChapterBlock(text = it) }
            }

            var runningChapterCharOffset = 0

            for ((pIdx, block) in blocks.withIndex()) {
                val blockBaseCharInChapter = runningChapterCharOffset
                if (!block.isImage) {
                    runningChapterCharOffset += block.text.length + 1
                }

                // Embedded image block
                if (block.isImage) {
                    val safeAspect = block.imageAspectRatio.coerceIn(0.2f, 15.0f)
                    val naturalImgHeightPx = calculateImageBudgetHeightPx(
                        block = block,
                        usableWidthPx = usableWidthPx,
                        usableHeightPx = usableHeightPx,
                        safeAspect = safeAspect
                    )
                    val gapBefore = if (currentPageParas.isEmpty()) 0 else paraGapPx
                    val remainingPx = usableHeightPx - usedHeightPx - gapBefore

                    if (currentPageParas.isNotEmpty() &&
                        remainingPx < naturalImgHeightPx
                    ) {
                        flushPage(filledScreen = false)
                    }

                    val gapAfterFlush = if (currentPageParas.isEmpty()) 0 else paraGapPx
                    currentPageParas.add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = "",
                            charStartInChapter = blockBaseCharInChapter,
                            charEndInChapter = blockBaseCharInChapter,
                            imageEntryPath = block.imageEntryPath,
                            imageAspectRatio = block.imageAspectRatio,
                            imageIntrinsicWidth = block.imageIntrinsicWidth,
                            imageIntrinsicHeight = block.imageIntrinsicHeight
                        )
                    )
                    usedHeightPx += gapAfterFlush + naturalImgHeightPx
                    if (usedHeightPx >= usableHeightPx - paraGapPx) {
                        flushPage(filledScreen = false)
                    }
                    continue
                }

                val fullText = block.text
                if (fullText.isBlank()) continue

                // Skip duplicate heading if block 0 is identical to chapter.title
                if (pIdx == 0 && fullText.equals(chapter.title, ignoreCase = true)) {
                    continue
                }

                var sliceOffsetInPara = 0
                var remainingText = fullText
                var remainingSpans = block.spans

                while (remainingText.isNotEmpty()) {
                    val isContinuation = sliceOffsetInPara > 0
                    val isAsterism = isAsterismIndicator(fullText)
                    val effectiveTextAlign = block.textAlignOverride ?: if (isAsterism) "CENTER" else null
                    val activeStyle = resolveParagraphStyle(
                        isSubheading = block.isSubheading,
                        isContinuation = isContinuation,
                        isAsterism = isAsterism,
                        textAlignOverride = block.textAlignOverride,
                        bodyFirstLineStyle = bodyFirstLineStyle,
                        bodyContinuationStyle = bodyContinuationStyle,
                        subheadingStyle = subheadingStyle
                    )

                    val measuredAnnotated = buildMeasuredAnnotatedString(remainingText, remainingSpans)
                    val layout = textMeasurer.measure(
                        text = measuredAnnotated,
                        style = activeStyle,
                        constraints = widthConstraints
                    )
                    val fullParaHeightPx = max(
                        layout.size.height,
                        if (layout.lineCount > 0) kotlin.math.ceil(layout.getLineBottom(layout.lineCount - 1).toDouble()).toInt() else 0
                    )

                    val gapBefore = if (currentPageParas.isEmpty()) 0 else paraGapPx
                    val remainingPx = usableHeightPx - usedHeightPx - gapBefore

                    // Paragraph fits completely if its rendered height fits in remainingPx
                    if (fullParaHeightPx <= remainingPx) {
                        val startInChap = blockBaseCharInChapter + sliceOffsetInPara
                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = remainingText,
                                spans = remainingSpans,
                                charStartInParagraph = sliceOffsetInPara,
                                charStartInChapter = startInChap,
                                charEndInChapter = startInChap + remainingText.length,
                                isSubheading = block.isSubheading,
                                textAlignOverride = effectiveTextAlign,
                                isContinuationFromPreviousPage = isContinuation,
                                continuesOnNextPage = false
                            )
                        )
                        usedHeightPx += gapBefore + fullParaHeightPx
                        break
                    }

                    // Paragraph does not fit completely in remainingPx.
                    // Find the last line that fits within remainingPx
                    var lastFitLine = -1
                    for (lineIdx in 0 until layout.lineCount) {
                        if (kotlin.math.ceil(layout.getLineBottom(lineIdx).toDouble()).toInt() <= remainingPx) {
                            lastFitLine = lineIdx
                        } else {
                            break
                        }
                    }
                    val fittingLines = lastFitLine + 1

                    val canSplitParagraph = breakParagraphsAcrossPages && !block.isSubheading
                    val isPagePopulated = currentPageParas.isNotEmpty()

                    // If the page is already populated and not even 1 line fits,
                    // or paragraph cannot be split, start on a fresh full page.
                    if (isPagePopulated && (!canSplitParagraph || fittingLines < 1)) {
                        flushPage(filledScreen = true)
                        continue
                    }

                    // Try candidate lines from lastFitLine down to 0 to find a slice that fits
                    // within remainingPx and breaks cleanly at a word boundary.
                    var candidateLine = if (lastFitLine >= 0) {
                        min(lastFitLine, layout.lineCount - 1)
                    } else {
                        0
                    }
                    var sliceSuccess = false

                    while (candidateLine >= 0) {
                        val rawSplitIdx = layout.getLineEnd(candidateLine, visibleEnd = false)
                            .coerceIn(1, remainingText.length)
                        val safeSplitIdx = findSafeWordSplitIndex(remainingText, rawSplitIdx)
                        val brokenByAutoHyphen = safeSplitIdx < rawSplitIdx &&
                            rawSplitIdx < remainingText.length &&
                            !remainingText[rawSplitIdx - 1].isWhitespace() &&
                            !remainingText[rawSplitIdx].isWhitespace()

                        val splitCandidates = if (brokenByAutoHyphen && safeSplitIdx > 0) {
                            listOf(rawSplitIdx to true, safeSplitIdx to false)
                        } else if (brokenByAutoHyphen) {
                            listOf(rawSplitIdx to true)
                        } else if (safeSplitIdx > 0) {
                            listOf(safeSplitIdx to false)
                        } else {
                            emptyList()
                        }

                        var candidateMatched = false
                        for ((splitIdx, appendHyphen) in splitCandidates) {
                            val firstPartTrimmed = remainingText.substring(0, splitIdx).trimEnd()
                            if (firstPartTrimmed.isNotEmpty()) {
                                val endsWithSoftHyphen = firstPartTrimmed.endsWith('\u00AD')
                                val firstPartDisplay = when {
                                    endsWithSoftHyphen -> firstPartTrimmed.dropLast(1) + "-"
                                    appendHyphen && !firstPartTrimmed.endsWith('-') && !firstPartTrimmed.endsWith('—') && !firstPartTrimmed.endsWith('–') ->
                                        "$firstPartTrimmed-"
                                    else -> firstPartTrimmed
                                }
                                val firstSpans = sliceSpans(remainingSpans, 0, firstPartDisplay.length)
                                val testAnnotated = buildMeasuredAnnotatedString(firstPartDisplay, firstSpans)
                                val sliceLayout = textMeasurer.measure(
                                    text = testAnnotated,
                                    style = activeStyle,
                                    constraints = widthConstraints
                                )
                                val sliceHeightPx = max(
                                    sliceLayout.size.height,
                                    if (sliceLayout.lineCount > 0) kotlin.math.ceil(sliceLayout.getLineBottom(sliceLayout.lineCount - 1).toDouble()).toInt() else 0
                                )

                                val fits = sliceHeightPx <= remainingPx ||
                                    (!isPagePopulated && candidateLine == 0 && sliceLayout.lineCount <= 1)

                                if (fits) {
                                    val startInChap = blockBaseCharInChapter + sliceOffsetInPara
                                    currentPageParas.add(
                                        PageParagraph(
                                            chapterIndex = chapter.index,
                                            paragraphIndex = pIdx,
                                            text = firstPartDisplay,
                                            spans = firstSpans,
                                            charStartInParagraph = sliceOffsetInPara,
                                            charStartInChapter = startInChap,
                                            charEndInChapter = startInChap + firstPartTrimmed.length,
                                            isSubheading = block.isSubheading,
                                            textAlignOverride = effectiveTextAlign,
                                            isContinuationFromPreviousPage = isContinuation,
                                            continuesOnNextPage = splitIdx < remainingText.length
                                        )
                                    )
                                    usedHeightPx += gapBefore + sliceHeightPx
                                    flushPage(filledScreen = true)

                                    var nextStart = splitIdx
                                    while (nextStart < remainingText.length && remainingText[nextStart].isWhitespace()) {
                                        nextStart++
                                    }
                                    if (nextStart >= remainingText.length) {
                                        remainingText = ""
                                    } else {
                                        remainingSpans = sliceSpans(remainingSpans, nextStart, remainingText.length)
                                        remainingText = remainingText.substring(nextStart)
                                        sliceOffsetInPara += nextStart
                                    }
                                    sliceSuccess = true
                                    candidateMatched = true
                                    break
                                }
                            }
                        }
                        if (candidateMatched) break
                        candidateLine--
                    }

                    if (!sliceSuccess) {
                        if (isPagePopulated) {
                            flushPage(filledScreen = true)
                            continue
                        } else {
                            // Emergency fallback on fresh page to prevent infinite loop: take first line
                            val line0End = layout.getLineEnd(0, visibleEnd = false).coerceIn(1, remainingText.length)
                            val fallbackSplit = findSafeWordSplitIndex(remainingText, line0End)
                                .let { if (it > 0) it else line0End }
                            val fallbackText = remainingText.substring(0, fallbackSplit).trimEnd()
                            val fallbackSpans = sliceSpans(remainingSpans, 0, fallbackText.length)
                            val startInChap = blockBaseCharInChapter + sliceOffsetInPara
                            currentPageParas.add(
                                PageParagraph(
                                    chapterIndex = chapter.index,
                                    paragraphIndex = pIdx,
                                    text = fallbackText,
                                    spans = fallbackSpans,
                                    charStartInParagraph = sliceOffsetInPara,
                                    charStartInChapter = startInChap,
                                    charEndInChapter = startInChap + fallbackText.length,
                                    isSubheading = block.isSubheading,
                                    textAlignOverride = effectiveTextAlign,
                                    isContinuationFromPreviousPage = isContinuation,
                                    continuesOnNextPage = fallbackSplit < remainingText.length
                                )
                            )
                            val fallbackLineHeightPx = if (layout.lineCount > 0) {
                                kotlin.math.ceil(layout.getLineBottom(0).toDouble()).toInt()
                            } else {
                                layout.size.height
                            }
                            usedHeightPx += gapBefore + fallbackLineHeightPx
                            flushPage(filledScreen = true)

                            var nextStart = fallbackSplit
                            while (nextStart < remainingText.length && remainingText[nextStart].isWhitespace()) {
                                nextStart++
                            }
                            if (nextStart >= remainingText.length) {
                                remainingText = ""
                            } else {
                                remainingSpans = sliceSpans(remainingSpans, nextStart, remainingText.length)
                                remainingText = remainingText.substring(nextStart)
                                sliceOffsetInPara += nextStart
                            }
                        }
                    }
                }
            }

            flushPage(filledScreen = false)

            val totalInChapter = chapterRawPages.size.coerceAtLeast(1)
            for ((pageIdxInChap, pagePair) in chapterRawPages.withIndex()) {
                val (pageParas, isFullHeight) = pagePair
                val nonTitleParas = pageParas.filter { !it.isChapterTitle }
                val startP = nonTitleParas.firstOrNull()?.paragraphIndex ?: 0
                val endP = nonTitleParas.lastOrNull()?.paragraphIndex ?: startP
                val startChar = nonTitleParas.firstOrNull()?.charStartInChapter ?: 0
                val endChar = nonTitleParas.lastOrNull()?.charEndInChapter ?: startChar

                allPages.add(
                    ReaderPage(
                        globalPageIndex = allPages.size,
                        chapterIndex = chapter.index,
                        chapterTitle = chapter.title,
                        pageInChapter = pageIdxInChap + 1,
                        totalPagesInChapter = totalInChapter,
                        startParagraphIndex = startP,
                        endParagraphIndex = endP,
                        startCharInChapter = startChar,
                        endCharInChapter = endChar,
                        isFullHeightPage = isFullHeight && pageIdxInChap < chapterRawPages.lastIndex,
                        paragraphs = pageParas
                    )
                )
            }
        }

        return allPages
    }

    private fun appendFastEstimatedChapterPages(
        chapter: BookChapter,
        allPages: MutableList<ReaderPage>
    ) {
        val blocks = if (chapter.blocks.isNotEmpty()) {
            chapter.blocks
        } else {
            chapter.paragraphs.map { ChapterBlock(text = it) }
        }
        val chapterRawPages = mutableListOf<List<PageParagraph>>()
        var currentParas = mutableListOf<PageParagraph>()
        var charBudget = 0
        var runningCharOffset = 0

        currentParas.add(
            PageParagraph(
                chapterIndex = chapter.index,
                paragraphIndex = 0,
                text = chapter.title,
                isChapterTitle = true,
                textAlignOverride = chapter.headingAlignOverride
            )
        )

        for ((pIdx, block) in blocks.withIndex()) {
            val startInChap = runningCharOffset
            if (!block.isImage) {
                runningCharOffset += block.text.length + 1
            }
            if (!block.isImage && block.text.isBlank()) continue
            if (!block.isImage && pIdx == 0 && block.text.equals(chapter.title, ignoreCase = true)) continue

            val cost = if (block.isImage) 900 else block.text.length.coerceAtLeast(80)
            if (charBudget + cost > 1550 && currentParas.any { !it.isChapterTitle }) {
                chapterRawPages.add(currentParas)
                currentParas = mutableListOf()
                charBudget = 0
            }
            currentParas.add(
                PageParagraph(
                    chapterIndex = chapter.index,
                    paragraphIndex = pIdx,
                    text = block.text,
                    spans = block.spans,
                    charStartInChapter = startInChap,
                    charEndInChapter = startInChap + block.text.length,
                    imageEntryPath = block.imageEntryPath,
                    imageAspectRatio = block.imageAspectRatio,
                    isSubheading = block.isSubheading,
                    textAlignOverride = block.textAlignOverride
                )
            )
            charBudget += cost
        }
        if (currentParas.isNotEmpty()) {
            chapterRawPages.add(currentParas)
        }

        val totalInChapter = chapterRawPages.size.coerceAtLeast(1)
        for ((pageIdxInChap, pageParas) in chapterRawPages.withIndex()) {
            val nonTitle = pageParas.filter { !it.isChapterTitle }
            val startP = nonTitle.firstOrNull()?.paragraphIndex ?: 0
            val endP = nonTitle.lastOrNull()?.paragraphIndex ?: startP
            val startChar = nonTitle.firstOrNull()?.charStartInChapter ?: 0
            val endChar = nonTitle.lastOrNull()?.charEndInChapter ?: startChar
            allPages.add(
                ReaderPage(
                    globalPageIndex = allPages.size,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    pageInChapter = pageIdxInChap + 1,
                    totalPagesInChapter = totalInChapter,
                    startParagraphIndex = startP,
                    endParagraphIndex = endP,
                    startCharInChapter = startChar,
                    endCharInChapter = endChar,
                    paragraphs = pageParas
                )
            )
        }
    }

    private fun buildMeasuredAnnotatedString(
        text: String,
        spans: List<InlineStyleSpan>
    ): AnnotatedString {
        if (spans.isEmpty()) return AnnotatedString(text)
        return buildAnnotatedString {
            append(text)
            for (sp in spans) {
                val s = sp.start.coerceIn(0, text.length)
                val e = sp.end.coerceIn(0, text.length)
                if (e <= s) continue
                val flags = sp.styleFlags
                val decoration = when {
                    (flags and RichTextStyles.UNDERLINE) != 0 && (flags and RichTextStyles.STRIKETHROUGH) != 0 ->
                        TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                    (flags and RichTextStyles.UNDERLINE) != 0 -> TextDecoration.Underline
                    (flags and RichTextStyles.STRIKETHROUGH) != 0 -> TextDecoration.LineThrough
                    else -> null
                }
                val isSuperOrSub = (flags and (RichTextStyles.SUPERSCRIPT or RichTextStyles.SUBSCRIPT)) != 0
                val spanFontSize = if (isSuperOrSub) 0.65.em else TextUnit.Unspecified
                val baseline = when {
                    (flags and RichTextStyles.SUPERSCRIPT) != 0 -> BaselineShift(0.32f)
                    (flags and RichTextStyles.SUBSCRIPT) != 0 -> BaselineShift(-0.20f)
                    else -> null
                }
                addStyle(
                    style = SpanStyle(
                        fontSize = spanFontSize,
                        fontWeight = if ((flags and RichTextStyles.BOLD) != 0) FontWeight.Bold else null,
                        fontStyle = if ((flags and RichTextStyles.ITALIC) != 0) FontStyle.Italic else null,
                        fontFamily = if ((flags and RichTextStyles.MONOSPACE) != 0) FontFamily.Monospace else null,
                        textDecoration = decoration,
                        baselineShift = baseline
                    ),
                    start = s,
                    end = e
                )
            }
        }
    }

    /**
     * Fallback heuristic paginator used before Compose measures the viewport or in JVM unit tests.
     */
    fun paginate(
        chapters: List<BookChapter>,
        settings: ReaderSettings,
        viewportWidthDp: Int = 380,
        viewportHeightDp: Int = 680
    ): List<ReaderPage> {
        if (chapters.isEmpty()) return emptyList()

        val usableWidthDp = (viewportWidthDp - settings.horizontalMarginDp * 2).coerceAtLeast(180).toFloat()
        val usableHeightDp = (viewportHeightDp - settings.topMarginDp.coerceIn(0, 64) - (settings.bottomMarginDp.coerceIn(0, 64) + 38)).coerceAtLeast(240).toFloat()
        val lineHeightDp = (settings.fontSizeSp * settings.lineHeightMultiplier).coerceAtLeast(14f)
        val paraGapDp = settings.paragraphSpacingDp.toFloat().coerceAtLeast(0f)

        val charWidthFactor = when (settings.fontFamily) {
            ReaderFontFamily.MONOSPACE -> 0.55f
            ReaderFontFamily.SERIF -> 0.42f
            ReaderFontFamily.SANS_SERIF -> 0.43f
        }
        val avgCharDp = (settings.fontSizeSp * charWidthFactor).coerceAtLeast(5f)
        val maxCharsPerLine = (usableWidthDp / avgCharDp).toInt().coerceAtLeast(24)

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

            currentPageParas.add(
                PageParagraph(
                    chapterIndex = chapter.index,
                    paragraphIndex = 0,
                    text = chapter.title,
                    isChapterTitle = true,
                    textAlignOverride = chapter.headingAlignOverride
                )
            )
            usedHeightDp += lineHeightDp * 1.6f + paraGapDp

            val blocks = if (chapter.blocks.isNotEmpty()) {
                chapter.blocks
            } else {
                chapter.paragraphs.map { ChapterBlock(text = it) }
            }

            var runningChapterCharOffset = 0

            for ((pIdx, block) in blocks.withIndex()) {
                val blockBaseCharInChapter = runningChapterCharOffset
                if (!block.isImage) {
                    runningChapterCharOffset += block.text.length + 1
                }

                if (block.isImage) {
                    val imgHeightDp = (usableWidthDp / block.imageAspectRatio.coerceIn(0.3f, 3.5f))
                        .coerceIn(90f, usableHeightDp * 0.76f)
                    val gapBefore = if (currentPageParas.isEmpty()) 0f else paraGapDp
                    if (currentPageParas.isNotEmpty() &&
                        usableHeightDp - usedHeightDp - gapBefore < imgHeightDp
                    ) {
                        flushPage()
                    }
                    val gapAfterFlush = if (currentPageParas.isEmpty()) 0f else paraGapDp
                    currentPageParas.add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = "",
                            charStartInChapter = blockBaseCharInChapter,
                            charEndInChapter = blockBaseCharInChapter,
                            imageEntryPath = block.imageEntryPath,
                            imageAspectRatio = block.imageAspectRatio,
                            imageIntrinsicWidth = block.imageIntrinsicWidth,
                            imageIntrinsicHeight = block.imageIntrinsicHeight
                        )
                    )
                    usedHeightDp += gapAfterFlush + imgHeightDp
                    continue
                }

                val fullText = block.text
                if (fullText.isBlank()) continue
                if (pIdx == 0 && fullText.equals(chapter.title, ignoreCase = true)) continue

                var sliceOffsetInPara = 0
                var remainingText = fullText
                var remainingSpans = block.spans

                while (remainingText.isNotEmpty()) {
                    val isAsterism = isAsterismIndicator(fullText)
                    val effectiveTextAlign = block.textAlignOverride ?: if (isAsterism) "CENTER" else null
                    val lineEnds = wrapLinesHeuristic(remainingText, maxCharsPerLine)
                    val totalLines = lineEnds.size.coerceAtLeast(1)
                    val gapBefore = if (currentPageParas.isEmpty()) 0f else paraGapDp
                    val remainingDp = usableHeightDp - usedHeightDp - gapBefore
                    val fittingLines = floor(remainingDp / lineHeightDp).toInt()
                    val canSplitParagraph = settings.breakParagraphsAcrossPages && !block.isSubheading

                    if (totalLines <= fittingLines) {
                        val startInChap = blockBaseCharInChapter + sliceOffsetInPara
                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = remainingText,
                                spans = remainingSpans,
                                charStartInParagraph = sliceOffsetInPara,
                                charStartInChapter = startInChap,
                                charEndInChapter = startInChap + remainingText.length,
                                isSubheading = block.isSubheading,
                                textAlignOverride = effectiveTextAlign,
                                isContinuationFromPreviousPage = sliceOffsetInPara > 0,
                                continuesOnNextPage = false
                            )
                        )
                        usedHeightDp += gapBefore + totalLines * lineHeightDp
                        break
                    } else if (fittingLines >= 1 && canSplitParagraph && totalLines >= 2) {
                        val safeFitLines = fittingLines.coerceIn(1, totalLines - 1)
                        val splitCharIdx = lineEnds[safeFitLines - 1].coerceIn(1, remainingText.length)
                        val firstPartTrimmed = remainingText.substring(0, splitCharIdx).trimEnd()
                        if (firstPartTrimmed.isNotEmpty() && splitCharIdx < remainingText.length) {
                            val firstSpans = sliceSpans(remainingSpans, 0, firstPartTrimmed.length)
                            val startInChap = blockBaseCharInChapter + sliceOffsetInPara
                            currentPageParas.add(
                                PageParagraph(
                                    chapterIndex = chapter.index,
                                    paragraphIndex = pIdx,
                                    text = firstPartTrimmed,
                                    spans = firstSpans,
                                    charStartInParagraph = sliceOffsetInPara,
                                    charStartInChapter = startInChap,
                                    charEndInChapter = startInChap + firstPartTrimmed.length,
                                    isSubheading = block.isSubheading,
                                    textAlignOverride = effectiveTextAlign,
                                    isContinuationFromPreviousPage = sliceOffsetInPara > 0,
                                    continuesOnNextPage = true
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
                            continue
                        }
                    }

                    if (currentPageParas.isNotEmpty()) {
                        flushPage()
                        continue
                    } else {
                        val maxPageLines = floor(usableHeightDp / lineHeightDp).toInt().coerceAtLeast(4)
                        val splitLine = min(maxPageLines, totalLines - 1).coerceAtLeast(1)
                        val splitCharIdx = lineEnds[splitLine - 1].coerceIn(1, remainingText.length)
                        val chunkText = remainingText.substring(0, splitCharIdx).trimEnd()
                        val chunkSpans = sliceSpans(remainingSpans, 0, chunkText.length)
                        val startInChap = blockBaseCharInChapter + sliceOffsetInPara

                        currentPageParas.add(
                            PageParagraph(
                                chapterIndex = chapter.index,
                                paragraphIndex = pIdx,
                                text = chunkText,
                                spans = chunkSpans,
                                charStartInParagraph = sliceOffsetInPara,
                                charStartInChapter = startInChap,
                                charEndInChapter = startInChap + chunkText.length,
                                isSubheading = block.isSubheading,
                                textAlignOverride = effectiveTextAlign,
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
                val startChar = nonTitleParas.firstOrNull()?.charStartInChapter ?: 0
                val endChar = nonTitleParas.lastOrNull()?.charEndInChapter ?: startChar

                allPages.add(
                    ReaderPage(
                        globalPageIndex = allPages.size,
                        chapterIndex = chapter.index,
                        chapterTitle = chapter.title,
                        pageInChapter = pageIdxInChap + 1,
                        totalPagesInChapter = totalInChapter,
                        startParagraphIndex = startP,
                        endParagraphIndex = endP,
                        startCharInChapter = startChar,
                        endCharInChapter = endChar,
                        paragraphs = pageParas
                    )
                )
            }
        }

        return allPages
    }

    private fun wrapLinesHeuristic(text: String, maxCharsPerLine: Int): IntArray {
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

    /**
     * Resolves the exact [TextStyle] for a paragraph, ensuring 100% style parity between
     * [paginateWithMeasurer] dynamic measurement and Compose UI rendering in [ReflowablePagedViewport].
     */
    fun resolveParagraphStyle(
        isSubheading: Boolean,
        isContinuation: Boolean,
        isAsterism: Boolean,
        textAlignOverride: String?,
        bodyFirstLineStyle: TextStyle,
        bodyContinuationStyle: TextStyle,
        subheadingStyle: TextStyle
    ): TextStyle {
        val base = when {
            isSubheading -> subheadingStyle
            isContinuation -> bodyContinuationStyle
            else -> bodyFirstLineStyle
        }
        return when {
            isSubheading -> {
                val align = when (textAlignOverride) {
                    "LEFT" -> TextAlign.Start
                    "RIGHT" -> TextAlign.End
                    else -> TextAlign.Center
                }
                base.copy(textAlign = align)
            }
            isAsterism || textAlignOverride == "CENTER" -> base.copy(
                textAlign = TextAlign.Center,
                textIndent = TextIndent.None
            )
            textAlignOverride == "RIGHT" -> base.copy(
                textAlign = TextAlign.End,
                textIndent = TextIndent.None
            )
            textAlignOverride == "LEFT" -> base.copy(
                textAlign = TextAlign.Start
            )
            else -> base
        }
    }

    /**
     * Finds a safe break boundary (whitespace or dash) at or before [rawSplitIdx] to prevent
     * words from being cut in half across page turns.
     */
    internal fun findSafeWordSplitIndex(text: String, rawSplitIdx: Int): Int {
        if (rawSplitIdx >= text.length) return text.length
        if (rawSplitIdx <= 0) return 0

        // If rawSplitIdx is already immediately after a whitespace, dash, or soft hyphen:
        val prevChar = text[rawSplitIdx - 1]
        if (prevChar.isWhitespace() || prevChar == '—' || prevChar == '–' || prevChar == '-' || prevChar == '\u00AD') {
            return rawSplitIdx
        }

        // If rawSplitIdx itself is on a whitespace:
        if (text[rawSplitIdx].isWhitespace()) {
            return rawSplitIdx
        }

        // Search backward for the nearest word, dash, or soft hyphen boundary
        for (i in (rawSplitIdx - 1) downTo 1) {
            val c = text[i]
            if (c.isWhitespace() || c == '—' || c == '–' || c == '-' || c == '\u00AD') {
                return i + 1
            }
        }

        // Fallback for single giant words without spaces
        return rawSplitIdx
    }

    /**
     * Finds the [ReaderPage] index matching a given position.
     * Supports both exact character offsets within a chapter and paragraph indices.
     */
    fun findPageIndexForPosition(
        pages: List<ReaderPage>,
        chapterIndex: Int,
        paragraphIndex: Int = 0,
        charOffset: Int = -1
    ): Int {
        if (pages.isEmpty()) return 0
        val chapterPages = pages.filter { it.chapterIndex == chapterIndex }
        if (chapterPages.isEmpty()) {
            val firstInBook = pages.firstOrNull()?.globalPageIndex ?: 0
            return firstInBook
        }

        // 1. If explicit non-negative charOffset is provided, find the page containing this character offset
        if (charOffset >= 0) {
            // Prefer the page that starts at or contains this character offset without matching a previous page's exclusive endCharInChapter
            val byStartChar = chapterPages.indexOfFirst { page ->
                page.startCharInChapter == charOffset
            }
            if (byStartChar >= 0) return chapterPages[byStartChar].globalPageIndex

            val byChar = chapterPages.indexOfFirst { page ->
                charOffset >= page.startCharInChapter &&
                    (charOffset < page.endCharInChapter || page == chapterPages.last())
            }
            if (byChar >= 0) return chapterPages[byChar].globalPageIndex

            // If charOffset falls in a whitespace/newline gap between consecutive pages,
            // resolve to the page immediately following that gap rather than falling back to page 0.
            val byNextPageAfterGap = chapterPages.indexOfFirst { page ->
                page.startCharInChapter > charOffset
            }
            if (byNextPageAfterGap > 0) return chapterPages[byNextPageAfterGap].globalPageIndex

            val byLastPageBefore = chapterPages.indexOfLast { page ->
                page.startCharInChapter <= charOffset
            }
            if (byLastPageBefore >= 0) return chapterPages[byLastPageBefore].globalPageIndex
        }

        // 2. If paragraphIndex exceeds the max paragraph in this chapter, it's actually a character offset!
        val maxPara = chapterPages.maxOfOrNull { it.endParagraphIndex } ?: 0
        if (paragraphIndex > maxPara) {
            val byChar = chapterPages.indexOfFirst { page ->
                paragraphIndex >= page.startCharInChapter &&
                    (paragraphIndex < page.endCharInChapter || page == chapterPages.last())
            }
            if (byChar >= 0) return chapterPages[byChar].globalPageIndex
        }

        // 3. Exact start paragraph match: prefer the page that STARTS with this paragraph!
        // When a paragraph is sliced across pages (e.g. Page 4 ends with paragraph 10
        // and Page 5 starts with the continuation of paragraph 10), Page 5 has startParagraphIndex == 10.
        // Returning Page 5 prevents the reader from reopening 1 page backwards.
        val byStartPara = chapterPages.indexOfFirst { page ->
            page.startParagraphIndex == paragraphIndex
        }
        if (byStartPara >= 0) return chapterPages[byStartPara].globalPageIndex

        // 4. Any page containing this paragraph within its start..end range
        val byRange = chapterPages.indexOfFirst { page ->
            paragraphIndex in page.startParagraphIndex..max(page.startParagraphIndex, page.endParagraphIndex)
        }
        if (byRange >= 0) return chapterPages[byRange].globalPageIndex

        // 5. Fallback: first page of this chapter
        return chapterPages.first().globalPageIndex
    }

    /**
     * Resolves the exact [ReaderPage] index where a highlight is actually rendered, matching
     * the half-open `[charStartInChapter, charEndInChapter)` paragraph overlap logic used by
     * the reader renderer so boundary highlights, leading whitespace, title-only pages, and
     * image-only pages never land on the previous or next page.
     */
    fun findPageIndexForHighlight(
        pages: List<ReaderPage>,
        chapterIndex: Int,
        startOffset: Int,
        endOffset: Int,
        selectedText: String
    ): Int {
        if (pages.isEmpty()) return 0
        val chapterPages = pages.filter { it.chapterIndex == chapterIndex }
        if (chapterPages.isEmpty()) return pages.firstOrNull()?.globalPageIndex ?: 0

        if (endOffset > startOffset) {
            val byParaOverlap = chapterPages.firstOrNull { page ->
                page.paragraphs.any { para ->
                    !para.isChapterTitle &&
                        !para.isImage &&
                        para.charEndInChapter > para.charStartInChapter &&
                        max(startOffset, para.charStartInChapter) < min(endOffset, para.charEndInChapter)
                }
            }
            if (byParaOverlap != null) return byParaOverlap.globalPageIndex
        }

        val needle = selectedText
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length >= 2 }
            ?.take(30)
            ?: selectedText.trim().take(30)
        if (needle.length >= 2) {
            val byTextMatch = chapterPages.firstOrNull { page ->
                page.paragraphs.any { para ->
                    !para.isChapterTitle &&
                        !para.isImage &&
                        para.text.contains(needle, ignoreCase = true)
                }
            }
            if (byTextMatch != null) return byTextMatch.globalPageIndex
        }

        return findPageIndexForPosition(
            pages = pages,
            chapterIndex = chapterIndex,
            paragraphIndex = startOffset,
            charOffset = startOffset
        )
    }

    /**
     * Builds the full concatenated text of a [BookChapter] (with `\n` between blocks) so that
     * character offsets `charStartInChapter..charEndInChapter` map 1:1 across page boundaries.
     */
    fun buildChapterFullText(chapter: BookChapter): String {
        val blocks = if (chapter.blocks.isNotEmpty()) {
            chapter.blocks
        } else {
            chapter.paragraphs.map { ChapterBlock(text = it) }
        }
        val sb = StringBuilder(chapter.totalChars + blocks.size + 16)
        for (block in blocks) {
            if (!block.isImage) {
                sb.append(block.text).append('\n')
            }
        }
        return sb.toString()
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
                            matchQuery = cleanQuery,
                            matchOffsetInParagraph = matchIdx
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

    /**
     * Calculates realistic pixel height budget for an embedded image block.
     * Prevents wide scene-divider ornaments, flourishes, and small icons from expanding
     * into giant empty boxes, while allowing full-width illustrations to scale gracefully.
     */
    internal fun calculateImageBudgetHeightPx(
        block: ChapterBlock,
        usableWidthPx: Int,
        usableHeightPx: Int,
        safeAspect: Float
    ): Int {
        val intrinsicW = block.imageIntrinsicWidth
        val intrinsicH = block.imageIntrinsicHeight

        // 1. Wide divider ornament (aspect ratio >= 2.0 or compact height with aspect >= 1.5)
        if (safeAspect >= 2.0f || (intrinsicH in 1..220 && intrinsicW > 0 && safeAspect >= 1.5f)) {
            val displayWidthPx = if (intrinsicW in 1..(usableWidthPx * 4 / 10)) {
                intrinsicW
            } else {
                (usableWidthPx * 0.38f).toInt()
            }
            val computedH = if (intrinsicH in 24..120 && displayWidthPx == intrinsicW) {
                intrinsicH
            } else {
                Math.round(displayWidthPx / safeAspect).toInt()
            }
            return computedH.coerceIn(24, 120)
        }

        // 2. Small square/icon ornament (e.g. fleur-de-lis, intrinsic size <= 160px)
        if (intrinsicH in 1..160 && intrinsicW in 1..160) {
            return intrinsicH.coerceIn(24, 120)
        }

        // 3. Full-width illustration
        val maxIllustrationHeightPx = (usableHeightPx * 0.55f).toInt()
        val scaledHeight = (usableWidthPx.toFloat() / safeAspect).toInt()
        return scaledHeight.coerceIn((usableHeightPx * 0.15f).toInt(), maxIllustrationHeightPx)
    }
}
