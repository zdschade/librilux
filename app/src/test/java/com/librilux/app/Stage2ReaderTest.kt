package com.librilux.app

import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ReaderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Stage2ReaderTest {

    @Test
    fun `BookContentParser parses EPUB spine and NCX TOC into chapters and paragraphs`() {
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

        val ch1Html = """
            <html><body>
              <h1>1. The Awakening</h1>
              <p>First paragraph of chapter one &mdash; with a dash.</p>
              <p>Second paragraph of chapter one.</p>
            </body></html>
        """.trimIndent()

        val ch2Html = """
            <html><body>
              <h1>2. The Journey</h1>
              <p>Chapter two begins here.</p>
            </body></html>
        """.trimIndent()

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
                put("OEBPS/ch1.xhtml", ch1Html)
                put("OEBPS/ch2.xhtml", ch2Html)
            }
        }.toByteArray()

        val parsed = BookContentParser.parseEpubStream(
            inputStream = ByteArrayInputStream(epubBytes),
            fallbackTitle = "Test Book"
        )

        assertEquals(2, parsed.chapters.size)
        assertEquals("1. The Awakening", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].paragraphs.any { it.contains("First paragraph of chapter one — with a dash.") })
        assertEquals("2. The Journey", parsed.chapters[1].title)
    }

    @Test
    fun `BookContentParser decompresses PalmDOC LZ77 bytes accurately`() {
        // Construct a compressed stream containing literal ASCII + space-prefixed char (0xC0 xor 'a')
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
    fun `ReaderPaginator paginates chapters, searches text, and finds next book in series`() {
        val chapters = listOf(
            BookChapter(
                index = 0,
                title = "Chapter 1",
                paragraphs = List(25) { idx ->
                    "Paragraph number $idx with some sample text to fill lines on the reader screen."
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

