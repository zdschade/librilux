package com.librilux.app

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.sp
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.domain.PageParagraph
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.RichTextStyles
import com.librilux.app.ui.reader.findWordBoundsAt
import com.librilux.app.ui.reader.resolveHighlightLocalRange
import com.librilux.app.ui.reader.selectFresherBookProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Stage2ReaderTest {

    @Test
    fun `BookContentParser parses EPUB spine, NCX TOC, rich formatting, CSS classes, and embedded images`() {
        val containerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()

        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="css" href="styles.css" media-type="text/css"/>
                <item id="img1" href="images/map.png" media-type="image/png"/>
                <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="ch1"/>
                <itemref idref="ch2"/>
              </spine>
            </package>
        """.trimIndent()

        val ncxXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="nav1" playOrder="1">
                  <navLabel><text>1. The Awakening</text></navLabel>
                  <content src="ch1.xhtml"/>
                </navPoint>
                <navPoint id="nav2" playOrder="2">
                  <navLabel><text>2. The Journey</text></navLabel>
                  <content src="ch2.xhtml"/>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent()

        val cssText = """
            .calibre5 { font-style: italic; }
            .calibre6 { font-weight: bold; }
        """.trimIndent()

        val ch1Html = """
            <html><body>
              <h1>1. The Awakening</h1>
              <p>First paragraph of chapter one &mdash; with <b>bold text</b> and <span class="calibre5">italic text</span>.</p>
              <img src="images/map.png" alt="Map"/>
              <p>Second paragraph of chapter one.</p>
            </body></html>
        """.trimIndent()

        val ch2Html = """
            <html><body>
              <h1>2. The Journey</h1>
              <p>Chapter two begins here.</p>
            </body></html>
        """.trimIndent()

        // Minimal 24-byte PNG header (width = 400, height = 200 -> aspect = 2.0)
        val fakePngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x01, 0x90.toByte(), // width = 400
            0x00, 0x00, 0x00, 0xC8.toByte()  // height = 200
        )

        val epubBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                fun put(name: String, text: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(text.toByteArray())
                    zos.closeEntry()
                }
                put("META-INF/container.xml", containerXml)
                put("OEBPS/content.opf", opfXml)
                put("OEBPS/toc.ncx", ncxXml)
                put("OEBPS/styles.css", cssText)
                put("OEBPS/ch1.xhtml", ch1Html)
                put("OEBPS/ch2.xhtml", ch2Html)
                zos.putNextEntry(ZipEntry("OEBPS/images/map.png"))
                zos.write(fakePngBytes)
                zos.closeEntry()
            }
        }.toByteArray()

        val parsed = BookContentParser.parseEpubStream(
            inputStream = ByteArrayInputStream(epubBytes),
            fallbackTitle = "Test Book"
        )

        assertEquals(2, parsed.chapters.size)
        val ch1 = parsed.chapters[0]
        assertEquals("1. The Awakening", ch1.title)

        val richBlock = ch1.blocks.first { it.text.contains("First paragraph of chapter one") }
        assertTrue(richBlock.spans.any { (it.styleFlags and RichTextStyles.BOLD) != 0 })
        assertTrue(richBlock.spans.any { (it.styleFlags and RichTextStyles.ITALIC) != 0 })

        val imageBlock = ch1.blocks.firstOrNull { it.isImage }
        assertNotNull(imageBlock)
        assertEquals("OEBPS/images/map.png", imageBlock?.imageEntryPath)
        assertEquals(2.0f, imageBlock?.imageAspectRatio ?: 0f, 0.05f)
    }

    @Test
    fun `BookContentParser decompresses PalmDOC LZ77 bytes accurately`() {
        val rawCompressed = byteArrayOf(
            'H'.code.toByte(),
            'i'.code.toByte(),
            (0x80 or 't'.code).toByte(), // Space + 't'
            'h'.code.toByte(),
            'e'.code.toByte(),
            'r'.code.toByte(),
            'e'.code.toByte()
        )
        val decompressed = String(BookContentParser.decompressPalmDocLz77(rawCompressed), Charsets.US_ASCII)
        assertEquals("Hi there", decompressed)
    }

    @Test
    fun `BookContentParser handles br line breaks within paragraph without creating extra blocks`() {
        val html = """
            <html><body>
              <h1>Poem Title</h1>
              <p>First line of poem<br/>Second line of poem<br/><br/>New stanza after double break</p>
            </body></html>
        """.trimIndent()
        val extract = BookContentParser.extractHtmlHeadingAndParagraphs(html)
        assertEquals("Poem Title", extract.heading)
        // The poem paragraph should be a single block containing newlines, not split into multiple paragraph blocks
        val poemBlock = extract.blocks.first { it.text.contains("First line of poem") }
        assertTrue(poemBlock.text.contains("First line of poem\nSecond line of poem\n\nNew stanza after double break"))
    }

    @Test
    fun `ReaderPaginator dynamically slices long paragraphs to fill screen height and finds next book in series`() {
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = List(12) { idx ->
                    "Paragraph number $idx. " +
                        "This is a longer passage of text designed to wrap across multiple lines so the dynamic paginator " +
                        "packs and slices paragraphs cleanly to fill the full height of each page without leaving large blank gaps."
                }
            ),
            BookChapter(
                index = 1,
                title = "Chapter 2",
                paragraphs = listOf("A special keyword Arthur Leywin appears in this paragraph.")
            )
        )

        val pages = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 18f),
            viewportWidthDp = 360,
            viewportHeightDp = 640
        )

        assertTrue(pages.size >= 2)
        val ch2PageIdx = ReaderPaginator.findPageIndexForPosition(pages, chapterIndex = 1, paragraphIndex = 0)
        assertEquals(1, pages[ch2PageIdx].chapterIndex)

        val searchHits = ReaderPaginator.searchInChapters(chapters, "Arthur Leywin")
        assertEquals(1, searchHits.size)
        assertEquals(1, searchHits.first().chapterIndex)

        // Seamless Series Reading test
        val book8 = sampleSeriesBook(id = 1, title = "Ascension: The Beginning After the End (Book 8)", idx = 8.0)
        val book9 = sampleSeriesBook(id = 2, title = "Reckoning: The Beginning After the End, Book 9", idx = 9.0)
        val book12 = sampleSeriesBook(id = 3, title = "Apotheosis: The Beginning After the End, Book 12", idx = 12.0)

        val nextAfter8 = ReaderPaginator.findNextBookInSeries(book8, listOf(book12, book8, book9))
        assertNotNull(nextAfter8)
        assertEquals(2L, nextAfter8?.id)
    }

    @Test
    fun `BookContentParser preserves asterism scene break indicator and removes redundant preceding dummy image`() {
        val html = """
            <html><body>
              <h1>Chapter 19</h1>
              <p>Just don't blow her up.</p>
              <p class="scenebreak"><img src="images/divider.png"/></p>
              <p class="asterism">* * *</p>
              <p>As much as I dislike the Mudskippers</p>
            </body></html>
        """.trimIndent()
        val extract = BookContentParser.extractHtmlHeadingAndParagraphs(
            html = html,
            imageAspectRatios = mapOf("images/divider.png" to 3.35f),
            imageDimensions = mapOf("images/divider.png" to (288 to 86))
        )

        assertEquals("Chapter 19", extract.heading)

        // The * * * scene break indicator MUST be retained!
        val asterismBlock = extract.blocks.firstOrNull { it.text.trim() == "* * *" }
        assertNotNull(asterismBlock)

        // The redundant dummy image preceding * * * should be cleanly removed so it leaves no gap
        val imgBlock = extract.blocks.firstOrNull { it.isImage }
        assertTrue(imgBlock == null)

        val nextPara = extract.blocks.last { !it.isImage }
        assertTrue(nextPara.text.contains("As much as I dislike the Mudskippers"))
    }

    @Test
    fun `ReaderPaginator budgets compact height for ornament dividers and does not leave huge gap`() {
        val ornamentBlock = ChapterBlock(
            text = "",
            imageEntryPath = "images/divider.png",
            imageAspectRatio = 3.35f,
            imageIntrinsicWidth = 288,
            imageIntrinsicHeight = 86
        )
        val heightPx = ReaderPaginator.calculateImageBudgetHeightPx(
            block = ornamentBlock,
            usableWidthPx = 960,
            usableHeightPx = 1800,
            safeAspect = 3.35f
        )
        // Should be compact (~86px), nowhere near 1350px!
        assertEquals(86, heightPx)

        // Full illustration test
        val illustrationBlock = ChapterBlock(
            text = "",
            imageEntryPath = "images/map.png",
            imageAspectRatio = 1.0f,
            imageIntrinsicWidth = 1200,
            imageIntrinsicHeight = 1200
        )
        val illustHeightPx = ReaderPaginator.calculateImageBudgetHeightPx(
            block = illustrationBlock,
            usableWidthPx = 960,
            usableHeightPx = 1800,
            safeAspect = 1.0f
        )
        assertTrue(illustHeightPx in 500..990)
    }

    @Test
    fun `findPageIndexForPosition resolves exact page without jumping 1 page backwards on split paragraphs`() {
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = List(8) { idx ->
                    "Paragraph $idx. This is a moderately long paragraph designed to fill page space so paragraphs split cleanly across pages."
                }
            )
        )

        val pages = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 20f, bottomMarginDp = 16),
            viewportWidthDp = 360,
            viewportHeightDp = 640
        )

        assertTrue(pages.size >= 2)

        // Find a page that starts with a continuation or paragraph index > 0
        val secondPage = pages[1]
        val secondPageStartP = secondPage.startParagraphIndex
        val secondPageStartChar = secondPage.startCharInChapter

        // Resolving by second page's startParagraphIndex should accurately return page 1 (NOT page 0)
        val resolvedByPara = ReaderPaginator.findPageIndexForPosition(
            pages = pages,
            chapterIndex = 0,
            paragraphIndex = secondPageStartP
        )
        assertEquals(1, resolvedByPara)

        // Resolving by exact character offset should also return page 1
        val resolvedByChar = ReaderPaginator.findPageIndexForPosition(
            pages = pages,
            chapterIndex = 0,
            paragraphIndex = secondPageStartP,
            charOffset = secondPageStartChar
        )
        assertEquals(1, resolvedByChar)
    }

    @Test
    fun `paginate preserves all words with zero dropped or lost words across pages`() {
        val paragraphText = "The quick brown fox jumps over the lazy dog. " +
            "Pack my box with five dozen liquor jugs. " +
            "How vexingly quick daft zebras jump! " +
            "Bright vixens jump, dozy fowl quack. " +
            "Sphinx of black quartz, judge my vow. " +
            "Two driven jocks help fax my big quiz. " +
            "Five quacking zephyrs jolt my wax bed."

        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = List(15) { idx -> "Para$idx $paragraphText" }
            )
        )

        for (margin in listOf(0, 8, 16, 24, 32)) {
            for (fontSize in listOf(14f, 18f, 22f, 26f)) {
                val pages = ReaderPaginator.paginate(
                    chapters = chapters,
                    settings = ReaderSettings(fontSizeSp = fontSize, bottomMarginDp = margin),
                    viewportWidthDp = 360,
                    viewportHeightDp = 640
                )
                val originalWords = chapters[0].paragraphs.flatMap { it.split(Regex("\\s+")) }.filter { it.isNotBlank() }
                val pagedWords = pages.flatMap { it.paragraphs }.filter { !it.isChapterTitle }.flatMap { it.text.split(Regex("\\s+")) }.filter { it.isNotBlank() }
                assertEquals("Mismatch at margin $margin fontSize $fontSize", originalWords, pagedWords)
            }
        }
    }

    @Test
    fun `findSafeWordSplitIndex breaks cleanly at words and dashes without splitting words`() {
        val text = "The quick brown fox jumps over the lazy dog."

        // Exact space boundary at index 9 ("The quick ")
        val splitAtSpace = ReaderPaginator.findSafeWordSplitIndex(text, 9)
        assertEquals(9, splitAtSpace)
        assertEquals("The quick", text.substring(0, splitAtSpace).trimEnd())

        // Mid-word index at 7 ('i' in "quick") backs up to after "The " (index 4)
        val splitMidWord = ReaderPaginator.findSafeWordSplitIndex(text, 7)
        assertEquals(4, splitMidWord)
        assertEquals("The", text.substring(0, splitMidWord).trimEnd())
        assertEquals("quick brown fox jumps over the lazy dog.", text.substring(splitMidWord).trimStart())

        // Dashes: break after em-dash
        val dashText = "It was super—amazing indeed"
        val dashSplit = ReaderPaginator.findSafeWordSplitIndex(dashText, 13) // right after '—'
        assertEquals(13, dashSplit)
        assertEquals("It was super—", dashText.substring(0, dashSplit).trimEnd())
        assertEquals("amazing indeed", dashText.substring(dashSplit).trimStart())

        // Single giant word
        val giantWord = "Supercalifragilisticexpialidocious"
        val giantSplit = ReaderPaginator.findSafeWordSplitIndex(giantWord, 10)
        assertEquals(10, giantSplit)
    }

    @Test
    fun `paginate preserves exact sentence continuity across page breaks without dropping words`() {
        val targetSentence = "She hasn't yet explored, but she thinks it will be quite an adventure."
        val filler = "It was a dark and stormy night. The wind howled outside the tall windows. " +
            "Books were stacked high from floor to ceiling in every corner of the old library. "
        val fullPara = "$filler$targetSentence $filler$filler"

        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = listOf(fullPara)
            )
        )

        val pages = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 18f, bottomMarginDp = 12),
            viewportWidthDp = 360,
            viewportHeightDp = 500
        )

        assertTrue("Should have multiple pages to test boundary", pages.size > 1)

        val allPagedWords = pages.flatMap { it.paragraphs }
            .filter { !it.isChapterTitle }
            .flatMap { it.text.split(Regex("\\s+")) }
            .filter { it.isNotBlank() }

        val originalWords = fullPara.split(Regex("\\s+")).filter { it.isNotBlank() }
        assertEquals(originalWords, allPagedWords)
        assertTrue("All words including 'explored,' must be present", allPagedWords.contains("explored,"))

        // Reopening test: resolving position by character offset of page 1 should return page 1
        val page1Char = pages[1].startCharInChapter
        val resolvedPage = ReaderPaginator.findPageIndexForPosition(
            pages = pages,
            chapterIndex = 0,
            paragraphIndex = pages[1].startParagraphIndex,
            charOffset = page1Char
        )
        assertEquals(1, resolvedPage)
    }

    @Test
    fun `resolveParagraphStyle applies text alignment and text indent correctly for asterisms and subheadings`() {
        val firstLineStyle = TextStyle(fontSize = 18.sp, textIndent = TextIndent(firstLine = 24.sp))
        val contStyle = TextStyle(fontSize = 18.sp, textIndent = TextIndent.None)
        val subStyle = TextStyle(fontSize = 20.sp, textAlign = TextAlign.Center)

        // Regular paragraph first line
        val regularFirst = ReaderPaginator.resolveParagraphStyle(
            isSubheading = false,
            isContinuation = false,
            isAsterism = false,
            textAlignOverride = null,
            bodyFirstLineStyle = firstLineStyle,
            bodyContinuationStyle = contStyle,
            subheadingStyle = subStyle
        )
        assertEquals(24.sp, regularFirst.textIndent?.firstLine)

        // Asterism indicator (e.g. * * *)
        val asterismStyle = ReaderPaginator.resolveParagraphStyle(
            isSubheading = false,
            isContinuation = false,
            isAsterism = true,
            textAlignOverride = null,
            bodyFirstLineStyle = firstLineStyle,
            bodyContinuationStyle = contStyle,
            subheadingStyle = subStyle
        )
        assertEquals(TextAlign.Center, asterismStyle.textAlign)
        assertEquals(TextIndent.None, asterismStyle.textIndent)

        // Right aligned text override
        val rightStyle = ReaderPaginator.resolveParagraphStyle(
            isSubheading = false,
            isContinuation = false,
            isAsterism = false,
            textAlignOverride = "RIGHT",
            bodyFirstLineStyle = firstLineStyle,
            bodyContinuationStyle = contStyle,
            subheadingStyle = subStyle
        )
        assertEquals(TextAlign.End, rightStyle.textAlign)
        assertEquals(TextIndent.None, rightStyle.textIndent)
    }

    @Test
    fun `paginate moves paragraph to next page when chapter title leaves insufficient room instead of overflowing`() {
        val chapterTitle = "Chapter One: The Great Journey"
        val bodyPara = "This is a body paragraph that describes the opening scene in great detail with multiple lines of rich text."
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = chapterTitle,
                paragraphs = listOf(bodyPara)
            )
        )

        // Viewport height calibrated so chapter title fits, but title + body exceeds page height
        val pages = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 24f, bottomMarginDp = 16),
            viewportWidthDp = 300,
            viewportHeightDp = 320
        )

        // First page must have the chapter title
        assertTrue("Expected at least 1 page", pages.isNotEmpty())
        val firstPage = pages[0]
        assertTrue(firstPage.paragraphs.any { it.isChapterTitle })

        // If the body paragraph didn't fit with the title, it must cleanly appear on page 2 without word loss
        val allWords = pages.flatMap { it.paragraphs }
            .filter { !it.isChapterTitle }
            .flatMap { it.text.split(Regex("\\s+")) }
            .filter { it.isNotBlank() }
        val originalWords = bodyPara.split(Regex("\\s+")).filter { it.isNotBlank() }
        assertEquals(originalWords, allWords)
    }

    @Test
    fun `paginate maintains word fidelity across multi-paragraph chapter across various viewport heights`() {
        val sentence1 = "She hasn't yet explored, but she thinks the castle ruins are hidden deep within the whispering forest."
        val sentence2 = "The twilight shadows lengthened across the stone path as the cool evening wind stirred the autumn leaves."
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = listOf(sentence1, sentence2)
            )
        )

        // Multiple viewport heights to test boundary edge cases
        for (vpHeight in listOf(280, 320, 360, 420, 500)) {
            val pages = ReaderPaginator.paginate(
                chapters = chapters,
                settings = ReaderSettings(fontSizeSp = 18f, lineHeightMultiplier = 1.4f, bottomMarginDp = 16),
                viewportWidthDp = 320,
                viewportHeightDp = vpHeight
            )

            val recoveredWords = pages.flatMap { it.paragraphs }
                .filter { !it.isChapterTitle }
                .flatMap { it.text.split(Regex("\\s+")) }
                .filter { it.isNotBlank() }

            val expectedWords = (sentence1.split(Regex("\\s+")) + sentence2.split(Regex("\\s+"))).filter { it.isNotBlank() }
            assertEquals("Word continuity must be 100% exact for viewport height $vpHeight", expectedWords, recoveredWords)
        }
    }

    @Test
    fun `findSafeWordSplitIndex never cuts inside a word or drops characters`() {
        val testText = "She hasn't yet explored, but she thinks"
        val splitAtP = testText.indexOf("expl") + 2 // index of 'p' in 'explored'
        val safeSplit = ReaderPaginator.findSafeWordSplitIndex(testText, splitAtP)
        val firstPart = testText.substring(0, safeSplit).trimEnd()
        val secondPart = testText.substring(safeSplit).trimStart()

        assertEquals("She hasn't yet", firstPart)
        assertEquals("explored, but she thinks", secondPart)
    }

    @Test
    fun `BookContentParser preserves user alignment when wrapper div has text-align center`() {
        val html = """
            <html><body>
              <style>.wrapper { text-align: center; }</style>
              <div class="wrapper">
                <h1>Chapter 1</h1>
                <p>First body paragraph should use user alignment, not wrapper center.</p>
                <p style="text-align: center">* * *</p>
                <p>Second body paragraph.</p>
              </div>
            </body></html>
        """.trimIndent()
        val extract = BookContentParser.extractHtmlHeadingAndParagraphs(html)
        assertEquals("Chapter 1", extract.heading)
        val bodyPara1 = extract.blocks.first { it.text.contains("First body paragraph") }
        assertEquals(null, bodyPara1.textAlignOverride)
        val asterism = extract.blocks.first { it.text.contains("* * *") }
        assertEquals("CENTER", asterism.textAlignOverride)
    }

    @Test
    fun `BookContentParser strips soft hyphens so words do not break mid-word unexpectedly`() {
        val html = """
            <html><body>
              <h1>Chapter 1</h1>
              <p>She hasn't yet ex&shy;plored&#173; the an&#xAD;cient library.</p>
            </body></html>
        """.trimIndent()
        val extract = BookContentParser.extractHtmlHeadingAndParagraphs(html)
        val bodyPara = extract.blocks.first { it.text.contains("explored") }
        assertEquals("She hasn't yet explored the ancient library.", bodyPara.text)
    }

    @Test
    fun `paginate respects breakParagraphsAcrossPages setting when disabled`() {
        val longPara1 = "First paragraph. " + "Words that span multiple lines on a compact viewport. ".repeat(6)
        val longPara2 = "Second paragraph. " + "More words that also span multiple lines on the page. ".repeat(6)
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = listOf(longPara1, longPara2)
            )
        )

        val pagesNoSplit = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 20f, breakParagraphsAcrossPages = false),
            viewportWidthDp = 340,
            viewportHeightDp = 420
        )
        assertTrue(pagesNoSplit.size >= 2)
        // When paragraph fits on a single page on its own, it should not be split across pages
        assertFalse(pagesNoSplit[0].paragraphs.last().continuesOnNextPage)
    }

    @Test
    fun `findWordBoundsAt preserves leading and trailing punctuation for reader highlights`() {
        val text = "“Hello, world!” (Test)"
        val firstBounds = findWordBoundsAt(text, 2)
        assertEquals("“Hello,", text.substring(firstBounds.first, firstBounds.second))

        val secondBounds = findWordBoundsAt(text, 9)
        assertEquals("world!”", text.substring(secondBounds.first, secondBounds.second))

        val thirdBounds = findWordBoundsAt(text, 17)
        assertEquals("(Test)", text.substring(thirdBounds.first, thirdBounds.second))
    }

    @Test
    fun `findPageIndexForPosition handles charOffset in gap between consecutive pages without resetting to page 0`() {
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = List(12) { idx ->
                    "Paragraph $idx. " + "This paragraph fills space so multiple pages are produced in chapter one. ".repeat(3)
                }
            )
        )

        val pages = ReaderPaginator.paginate(
            chapters = chapters,
            settings = ReaderSettings(fontSizeSp = 18f, bottomMarginDp = 16),
            viewportWidthDp = 360,
            viewportHeightDp = 500
        )
        assertTrue("Expected at least 3 pages", pages.size >= 3)

        // Pick an offset right at the exclusive end of page 1 (which sits in the whitespace/newline gap before page 2)
        val gapOffset = pages[1].endCharInChapter
        assertTrue("Expected page 2 to start at or after page 1 end", pages[2].startCharInChapter >= gapOffset)

        val resolved = ReaderPaginator.findPageIndexForPosition(
            pages = pages,
            chapterIndex = 0,
            paragraphIndex = gapOffset,
            charOffset = gapOffset
        )
        assertEquals("Offset in gap between page 1 and page 2 must resolve to page 2, not page 0", 2, resolved)
    }

    @Test
    fun `selectFresherBookProgress picks newest lastReadAt and ignores other book IDs`() {
        val staleLibraryBook = sampleSeriesBook(id = 42, title = "Current Title", idx = 1.0).copy(
            currentChapter = 3,
            currentOffset = 1200,
            progressPercent = 25f,
            lastReadAt = 1_000L
        )
        val fresherDbBook = sampleSeriesBook(id = 42, title = "Old Title", idx = 1.0).copy(
            currentChapter = 7,
            currentOffset = 4850,
            progressPercent = 62f,
            lastReadAt = 2_000L
        )
        val unrelatedBook = sampleSeriesBook(id = 99, title = "Other Book", idx = 2.0).copy(
            currentChapter = 20,
            currentOffset = 9999,
            progressPercent = 99f,
            lastReadAt = 9_999L
        )

        val resolved = selectFresherBookProgress(staleLibraryBook, fresherDbBook, unrelatedBook)
        assertEquals(42L, resolved.id)
        assertEquals("Current Title", resolved.title)
        assertEquals(7, resolved.currentChapter)
        assertEquals(4850, resolved.currentOffset)
        assertEquals(62f, resolved.progressPercent, 0.01f)
        assertEquals(2_000L, resolved.lastReadAt)
    }

    @Test
    fun `searchInChapters produces unique matchOffsetInParagraph keys when short paragraph has repeated matches`() {
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = listOf("The cat sat on the mat in the sun.")
            )
        )

        val hits = ReaderPaginator.searchInChapters(chapters, "the")
        assertEquals(3, hits.size)
        // All 3 matches clamp to the identical snippet, so matchOffsetInParagraph must differentiate them
        assertEquals(1, hits.map { it.snippet }.distinct().size)
        val keys = hits.map { "${it.chapterIndex}_${it.paragraphIndex}_${it.matchOffsetInParagraph}" }
        assertEquals(hits.size, keys.distinct().size)
    }

    @Test
    fun `findPageIndexForHighlight lands on exact page at boundary without off-by-one`() {
        val page0 = com.librilux.app.domain.ReaderPage(
            globalPageIndex = 0,
            chapterIndex = 0,
            chapterTitle = "Ch 1",
            pageInChapter = 1,
            totalPagesInChapter = 2,
            startParagraphIndex = 0,
            endParagraphIndex = 0,
            startCharInChapter = 0,
            endCharInChapter = 100,
            paragraphs = listOf(
                com.librilux.app.domain.PageParagraph(
                    chapterIndex = 0,
                    paragraphIndex = 0,
                    text = "a".repeat(100),
                    charStartInChapter = 0,
                    charEndInChapter = 100
                )
            )
        )
        val page1 = com.librilux.app.domain.ReaderPage(
            globalPageIndex = 1,
            chapterIndex = 0,
            chapterTitle = "Ch 1",
            pageInChapter = 2,
            totalPagesInChapter = 2,
            startParagraphIndex = 1,
            endParagraphIndex = 1,
            startCharInChapter = 100,
            endCharInChapter = 200,
            paragraphs = listOf(
                com.librilux.app.domain.PageParagraph(
                    chapterIndex = 0,
                    paragraphIndex = 1,
                    text = "Target highlight text on page 2",
                    charStartInChapter = 100,
                    charEndInChapter = 200
                )
            )
        )

        // Highlight starts right at boundary offset 100 (equal to page0.endCharInChapter) -> MUST land on page 1
        val resolvedBoundary = ReaderPaginator.findPageIndexForHighlight(
            pages = listOf(page0, page1),
            chapterIndex = 0,
            startOffset = 100,
            endOffset = 131,
            selectedText = "Target highlight text on page 2"
        )
        assertEquals(1, resolvedBoundary)
    }

    @Test
    fun `estimatedChapterTimeLeftLabel computes time from remaining chapter words and avg wpm`() {
        val words400 = List(400) { "word" }.joinToString(" ")
        val page0 = com.librilux.app.domain.ReaderPage(
            globalPageIndex = 0,
            chapterIndex = 0,
            chapterTitle = "Ch 1",
            pageInChapter = 1,
            totalPagesInChapter = 2,
            startParagraphIndex = 0,
            endParagraphIndex = 0,
            paragraphs = listOf(
                com.librilux.app.domain.PageParagraph(0, 0, words400)
            )
        )
        val page1 = com.librilux.app.domain.ReaderPage(
            globalPageIndex = 1,
            chapterIndex = 0,
            chapterTitle = "Ch 1",
            pageInChapter = 2,
            totalPagesInChapter = 2,
            startParagraphIndex = 1,
            endParagraphIndex = 1,
            paragraphs = listOf(
                com.librilux.app.domain.PageParagraph(0, 1, words400)
            )
        )
        val state = com.librilux.app.ui.reader.ReaderUiState(
            book = sampleSeriesBook(1, "Test", 1.0),
            pages = listOf(page0, page1),
            currentPageIndex = 0,
            avgReadingWpm = 200
        )
        // 800 words remaining at 200 WPM = ~4m
        assertEquals("~4m", state.estimatedChapterTimeLeftLabel)
        // On last page: 400 words remaining at 200 WPM = ~2m
        assertEquals("~2m", state.copy(currentPageIndex = 1).estimatedChapterTimeLeftLabel)
    }

    @Test
    fun `resolveHighlightLocalRange highlights only the targeted phrase instance across paragraphs and within a paragraph`() {
        val para0Text = "The storm arrived before dawn, and the storm raged all night."
        val para1Text = "Later, the storm returned even stronger than before."
        val para0 = PageParagraph(
            chapterIndex = 0,
            paragraphIndex = 0,
            text = para0Text,
            charStartInChapter = 0,
            charEndInChapter = para0Text.length
        )
        val para1Base = para0Text.length + 1
        val para1 = PageParagraph(
            chapterIndex = 0,
            paragraphIndex = 1,
            text = para1Text,
            charStartInChapter = para1Base,
            charEndInChapter = para1Base + para1Text.length
        )

        // Highlight ONLY the second "the storm" in para0
        val secondIdxInPara0 = para0Text.indexOf("the storm", ignoreCase = false)
        assertTrue(secondIdxInPara0 > 0)
        val hlInPara0 = HighlightEntity(
            id = 1L,
            bookId = 1L,
            bookHash = "h",
            bookTitle = "Book",
            bookAuthor = "Author",
            chapterIndex = 0,
            startOffset = secondIdxInPara0,
            endOffset = secondIdxInPara0 + "the storm".length,
            selectedText = "the storm"
        )

        // para0 gets ONLY the exact second occurrence; para1 MUST NOT be highlighted even though it also contains "the storm"
        assertEquals(secondIdxInPara0 to (secondIdxInPara0 + "the storm".length), resolveHighlightLocalRange(para0, hlInPara0))
        assertNull(resolveHighlightLocalRange(para1, hlInPara0))

        // Highlight ONLY "the storm" in para1
        val idxInPara1 = para1Text.indexOf("the storm")
        val hlInPara1 = hlInPara0.copy(
            id = 2L,
            startOffset = para1Base + idxInPara1,
            endOffset = para1Base + idxInPara1 + "the storm".length
        )
        assertNull(resolveHighlightLocalRange(para0, hlInPara1))
        assertEquals(idxInPara1 to (idxInPara1 + "the storm".length), resolveHighlightLocalRange(para1, hlInPara1))
    }

    @Test
    fun `resolveHighlightLocalRange supports cross-page highlight and legacy paragraph-index highlight without leaking`() {
        val slice1Text = "First half of a long sentence with magic words"
        val slice2Text = "magic words continuing on the next page."
        val otherParaText = "Unrelated paragraph that also mentions magic words."

        val slice1 = PageParagraph(
            chapterIndex = 0,
            paragraphIndex = 2,
            text = slice1Text,
            charStartInChapter = 100,
            charEndInChapter = 100 + slice1Text.length
        )
        val slice2Start = 100 + slice1Text.length + 1
        val slice2 = PageParagraph(
            chapterIndex = 0,
            paragraphIndex = 2,
            text = slice2Text,
            charStartInChapter = slice2Start,
            charEndInChapter = slice2Start + slice2Text.length
        )
        val otherParaStart = slice2Start + slice2Text.length + 1
        val otherPara = PageParagraph(
            chapterIndex = 0,
            paragraphIndex = 3,
            text = otherParaText,
            charStartInChapter = otherParaStart,
            charEndInChapter = otherParaStart + otherParaText.length
        )

        val crossPageHl = HighlightEntity(
            id = 10L,
            bookId = 1L,
            bookHash = "h",
            bookTitle = "Book",
            bookAuthor = "Author",
            chapterIndex = 0,
            startOffset = 100 + slice1Text.indexOf("magic words"),
            endOffset = slice2Start + "magic words".length,
            selectedText = "magic words"
        )
        assertEquals(slice1Text.indexOf("magic words") to slice1Text.length, resolveHighlightLocalRange(slice1, crossPageHl))
        assertEquals(0 to "magic words".length, resolveHighlightLocalRange(slice2, crossPageHl))
        assertNull(resolveHighlightLocalRange(otherPara, crossPageHl))

        // Legacy highlight (startOffset == endOffset == paragraphIndex 3) must match only paragraphIndex 3
        val legacyHl = HighlightEntity(
            id = 11L,
            bookId = 1L,
            bookHash = "h",
            bookTitle = "Book",
            bookAuthor = "Author",
            chapterIndex = 0,
            startOffset = 3,
            endOffset = 3,
            selectedText = "magic words"
        )
        assertNull(resolveHighlightLocalRange(slice1, legacyHl))
        assertNull(resolveHighlightLocalRange(slice2, legacyHl))
        val legacyIdx = otherParaText.indexOf("magic words")
        assertEquals(legacyIdx to (legacyIdx + "magic words".length), resolveHighlightLocalRange(otherPara, legacyHl))
    }

    private fun sampleSeriesBook(id: Long, title: String, idx: Double) = BookItem(
        id = id,
        title = title,
        author = "TurtleMe",
        seriesName = null,
        seriesIndex = idx,
        releaseDate = null,
        addedAt = 0L,
        lastReadAt = null,
        fileUri = "content://books/$id",
        relativePath = title,
        fileHash = "hash_$id",
        fileSize = 1000L,
        format = BookFormat.EPUB,
        coverUri = null,
        progressPercent = 0f,
        currentChapter = 0,
        currentOffset = 0,
        totalLocations = 10,
        isFinished = false
    )
}
