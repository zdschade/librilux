package com.librilux.app

import com.librilux.app.data.parser.BookMetadataParser
import com.librilux.app.data.parser.EpubMetadataParser
import com.librilux.app.data.parser.MobiAzwMetadataParser
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.data.parser.TextHtmlMetadataParser
import com.librilux.app.domain.LibraryOrganizer
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.Shelf
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Stage1LibraryTest {

    @Test
    fun `BookFormat detects all required and nice-to-have formats`() {
        assertEquals(BookFormat.EPUB, BookFormat.fromFileName("Neuromancer.epub"))
        assertEquals(BookFormat.MOBI, BookFormat.fromFileName("Snow_Crash.MOBI"))
        assertEquals(BookFormat.AZW, BookFormat.fromFileName("Dune.azw"))
        assertEquals(BookFormat.AZW3, BookFormat.fromFileName("Hyperion.azw3"))
        assertEquals(BookFormat.PDF, BookFormat.fromFileName("Manual.pdf"))
        assertEquals(BookFormat.TXT, BookFormat.fromFileName("Notes.txt"))
        assertEquals(BookFormat.HTML, BookFormat.fromFileName("Essay.html"))
        assertNull(BookFormat.fromFileName("archive.zip"))
    }

    @Test
    fun `EpubMetadataParser extracts Dublin Core, Calibre series, and cover bytes`() {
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
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:calibre="http://calibre.kovidgoyal.net/2009/metadata">
                <dc:title>Dune Messiah</dc:title>
                <dc:creator>Frank Herbert</dc:creator>
                <dc:date>1969-10-15T00:00:00+00:00</dc:date>
                <meta name="calibre:series" content="Dune Chronicles"/>
                <meta name="calibre:series_index" content="2.0"/>
                <meta name="cover" content="cover-img"/>
              </metadata>
              <manifest>
                <item id="cover-img" href="images/cover.jpg" media-type="image/jpeg"/>
                <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine>
                <itemref idref="ch1"/>
                <itemref idref="ch2"/>
              </spine>
            </package>
        """.trimIndent()

        val fakeCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        val epubBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("META-INF/container.xml"))
                zos.write(containerXml.toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
                zos.write(opfXml.toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/images/cover.jpg"))
                zos.write(fakeCover)
                zos.closeEntry()
            }
        }.toByteArray()

        val meta = EpubMetadataParser.parse(
            inputStream = ByteArrayInputStream(epubBytes),
            fallbackTitle = "Fallback"
        )

        assertEquals("Dune Messiah", meta.title)
        assertEquals("Frank Herbert", meta.author)
        assertEquals("Dune Chronicles", meta.seriesName)
        assertEquals(2.0, meta.seriesIndex ?: 0.0, 0.001)
        assertEquals("1969-10-15", meta.releaseDate)
        assertEquals(2, meta.totalLocations)
        assertNotNull(meta.coverBytes)
        assertEquals(4, meta.coverBytes!!.size)
    }

    @Test
    fun `MobiAzwMetadataParser parses binary PDB, MOBI, and EXTH records`() {
        // Construct a valid minimal MOBI binary header with EXTH records 100 (Author), 503 (Title), 529 (Series), 530 (Index)
        val buffer = ByteBuffer.allocate(1024).order(ByteOrder.BIG_ENDIAN)
        // PDB name
        val pdbName = "Foundation_Book".toByteArray(Charsets.US_ASCII)
        buffer.position(0)
        buffer.put(pdbName)
        // Type/Creator "BOOKMOBI" at offset 60
        buffer.position(60)
        buffer.put("BOOKMOBI".toByteArray(Charsets.US_ASCII))
        // 1 record at offset 76
        buffer.putShort(76, 1)
        val rec0Offset = 100
        buffer.putInt(78, rec0Offset)

        // PalmDOC header at rec0Offset (16 bytes)
        buffer.putShort(rec0Offset + 8, 12) // 12 text records
        buffer.putShort(rec0Offset + 12, 0) // No DRM encryption

        // MOBI header at rec0Offset + 16
        val mobiStart = rec0Offset + 16
        buffer.position(mobiStart)
        buffer.put("MOBI".toByteArray(Charsets.US_ASCII))
        val mobiHeaderLen = 232
        buffer.putInt(mobiStart + 4, mobiHeaderLen)
        buffer.putInt(mobiStart + 12, 65001) // UTF-8
        buffer.putInt(rec0Offset + 128, 0x40) // EXTH flag bit set

        // EXTH header at rec0Offset + 16 + mobiHeaderLen
        val exthStart = rec0Offset + 16 + mobiHeaderLen
        buffer.position(exthStart)
        buffer.put("EXTH".toByteArray(Charsets.US_ASCII))
        buffer.putInt(exthStart + 4, 100) // length
        buffer.putInt(exthStart + 8, 4)   // 4 records

        var pos = exthStart + 12
        fun writeExthString(type: Int, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val len = 8 + bytes.size
            buffer.putInt(pos, type)
            buffer.putInt(pos + 4, len)
            buffer.position(pos + 8)
            buffer.put(bytes)
            pos += len
        }

        writeExthString(100, "Isaac Asimov")
        writeExthString(503, "Foundation and Empire")
        writeExthString(529, "Foundation")
        writeExthString(530, "2")

        val meta = MobiAzwMetadataParser.parse(
            inputStream = ByteArrayInputStream(buffer.array(), 0, pos + 16),
            fallbackTitle = "Fallback"
        )

        assertEquals("Foundation and Empire", meta.title)
        assertEquals("Isaac Asimov", meta.author)
        assertEquals("Foundation", meta.seriesName)
        assertEquals(2.0, meta.seriesIndex ?: 0.0, 0.001)
        assertEquals(12, meta.totalLocations)
    }

    @Test
    fun `TextHtmlMetadataParser and FilenameHeuristics extract series and author accurately`() {
        val txtSample = """
            Title: The Left Hand of Darkness
            Author: Ursula K. Le Guin
            Series: Hainish Cycle #4
            Release Date: 1969-03-01

            Chapter 1...
        """.trimIndent()

        val txtMeta = TextHtmlMetadataParser.parseTxt(
            inputStream = ByteArrayInputStream(txtSample.toByteArray()),
            fallbackTitle = "Fallback"
        )
        assertEquals("The Left Hand of Darkness", txtMeta.title)
        assertEquals("Ursula K. Le Guin", txtMeta.author)
        assertEquals("Hainish Cycle", txtMeta.seriesName)
        assertEquals(4.0, txtMeta.seriesIndex ?: 0.0, 0.001)
        assertEquals("1969-03-01", txtMeta.releaseDate)

        val heuristics = BookMetadataParser.inferFromPathAndFilename(
            fileName = "William Gibson - [Sprawl #1] - Neuromancer (42).epub",
            relativePath = "William Gibson/Neuromancer/William Gibson - [Sprawl #1] - Neuromancer (42).epub"
        )
        assertEquals("Neuromancer", heuristics.title)
        assertEquals("William Gibson", heuristics.author)
        assertEquals("Sprawl", heuristics.seriesName)
        assertEquals(1.0, heuristics.seriesIndex ?: 0.0, 0.001)
    }

    @Test
    fun `LibraryOrganizer sorts, filters by shelf, and groups by series`() {
        val scifiShelf = Shelf(id = 1L, name = "Sci-Fi")
        val books = listOf(
            sampleBook(
                id = 1,
                title = "Children of Dune",
                author = "Frank Herbert",
                series = "Dune Chronicles",
                seriesIdx = 3.0,
                releaseDate = "1976",
                lastReadAt = 100L,
                shelves = listOf(scifiShelf)
            ),
            sampleBook(
                id = 2,
                title = "Dune",
                author = "Frank Herbert",
                series = "Dune Chronicles",
                seriesIdx = 1.0,
                releaseDate = "1965",
                lastReadAt = 500L,
                shelves = listOf(scifiShelf)
            ),
            sampleBook(
                id = 3,
                title = "Project Hail Mary",
                author = "Andy Weir",
                series = null,
                seriesIdx = null,
                releaseDate = "2021",
                lastReadAt = 900L,
                shelves = emptyList()
            )
        )

        // Sort by Last Read DESC
        val byLastRead = LibraryOrganizer.sortBooks(books, SortField.LAST_READ, SortOrder.DESC)
        assertEquals(listOf(3L, 2L, 1L), byLastRead.map { it.id })

        // Group by Series
        val grouped = LibraryOrganizer.buildSeriesGroupsAndStandalones(
            filteredBooks = books,
            sortField = SortField.TITLE,
            sortOrder = SortOrder.ASC
        )
        assertEquals(1, grouped.seriesGroups.size)
        assertEquals("Dune Chronicles", grouped.seriesGroups.first().seriesName)
        // Inside the series, Dune (#1) should precede Children of Dune (#3)
        assertEquals(listOf(2L, 1L), grouped.seriesGroups.first().books.map { it.id })
        assertEquals(1, grouped.standaloneBooks.size)
        assertEquals("Project Hail Mary", grouped.standaloneBooks.first().title)

        // Filter by shelf
        val shelfFiltered = LibraryOrganizer.filterBooks(books, selectedShelfId = 1L, searchQuery = "")
        assertEquals(2, shelfFiltered.size)
        assertTrue(shelfFiltered.all { it.seriesName == "Dune Chronicles" })
    }

    @Test
    fun `SeriesHeuristics and fuzzy enrichment group The Beginning After the End books`() {
        val book8 = SeriesHeuristics.extractFromTitle("Ascension: The Beginning After the End (Book 8)")
        assertEquals("The Beginning After the End", book8.seriesName)
        assertEquals(8.0, book8.seriesIndex ?: 0.0, 0.001)

        val book12 = SeriesHeuristics.extractFromTitle("Apotheosis: The Beginning After the End, Book 12")
        assertEquals("The Beginning After the End", book12.seriesName)
        assertEquals(12.0, book12.seriesIndex ?: 0.0, 0.001)

        val rawBooks = listOf(
            sampleBook(
                id = 10,
                title = "Ascension: The Beginning After the End (Book 8)",
                author = "TurtleMe",
                series = "The Beginning After the End",
                seriesIdx = 8.0,
                releaseDate = "2021",
                lastReadAt = null,
                shelves = emptyList()
            ),
            sampleBook(
                id = 11,
                title = "Apotheosis: The Beginning After the End, Book 12",
                author = "TurtleMe",
                series = null, // Simulates missing OPF series tag
                seriesIdx = null,
                releaseDate = "2025",
                lastReadAt = null,
                shelves = emptyList()
            )
        )

        val enriched = LibraryOrganizer.enrichBooksWithFuzzySeries(rawBooks)
        val grouped = LibraryOrganizer.buildSeriesGroupsAndStandalones(
            filteredBooks = enriched,
            sortField = SortField.TITLE,
            sortOrder = SortOrder.ASC
        )

        assertEquals(1, grouped.seriesGroups.size)
        assertEquals("The Beginning After the End", grouped.seriesGroups.first().seriesName)
        assertEquals(listOf(10L, 11L), grouped.seriesGroups.first().books.map { it.id })
        assertEquals(12.0, grouped.seriesGroups.first().books[1].seriesIndex ?: 0.0, 0.001)
    }

    private fun sampleBook(
        id: Long,
        title: String,
        author: String,
        series: String?,
        seriesIdx: Double?,
        releaseDate: String?,
        lastReadAt: Long?,
        shelves: List<Shelf>
    ) = BookItem(
        id = id,
        title = title,
        author = author,
        seriesName = series,
        seriesIndex = seriesIdx,
        releaseDate = releaseDate,
        addedAt = 1000L,
        lastReadAt = lastReadAt,
        fileUri = "content://books/$id",
        relativePath = "$author/$title.epub",
        fileHash = "hash_$id",
        fileSize = 1024L,
        format = BookFormat.EPUB,
        coverUri = null,
        progressPercent = 0f,
        currentChapter = 0,
        currentOffset = 0,
        totalLocations = 10,
        isFinished = false,
        shelves = shelves
    )
}

