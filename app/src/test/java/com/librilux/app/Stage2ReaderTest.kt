package com.librilux.app

import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.RichTextStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
