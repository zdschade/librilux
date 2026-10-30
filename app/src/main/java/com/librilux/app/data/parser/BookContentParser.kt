package com.librilux.app.data.parser

import android.content.ContentResolver
import android.net.Uri
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.ParsedBookContent
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lightweight native content parser for reflowable ebook formats (`EPUB`, `MOBI`, `AZW`, `AZW3`, `TXT`, `HTML`).
 * Extracts structured [BookChapter]s and paragraphs with zero third-party reader SDKs.
 */
object BookContentParser {

    fun parseBookContent(
        contentResolver: ContentResolver,
        uri: Uri,
        format: BookFormat,
        fallbackTitle: String
    ): ParsedBookContent {
        return runCatching {
            when (format) {
                BookFormat.EPUB -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        parseEpubStream(stream, fallbackTitle)
                    } ?: ParsedBookContent(emptyList(), errorMessage = "Unable to open EPUB file.")
                }
                BookFormat.MOBI, BookFormat.AZW, BookFormat.AZW3 -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        parseMobiAzwStream(stream, fallbackTitle)
                    } ?: ParsedBookContent(emptyList(), errorMessage = "Unable to open MOBI/AZW file.")
                }
                BookFormat.HTML -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        parseHtmlStream(stream, fallbackTitle)
                    } ?: ParsedBookContent(emptyList(), errorMessage = "Unable to open HTML file.")
                }
                BookFormat.TXT -> {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        parseTxtStream(stream, fallbackTitle)
                    } ?: ParsedBookContent(emptyList(), errorMessage = "Unable to open TXT file.")
                }
                BookFormat.PDF -> {
                    // PDF is rendered via PdfRenderer in PdfReaderView
                    ParsedBookContent(emptyList())
                }
            }
        }.getOrElse { err ->
            ParsedBookContent(
                chapters = emptyList(),
                errorMessage = err.message ?: "Failed to parse book content."
            )
        }
    }

    /**
     * Parses an EPUB archive stream into ordered [BookChapter]s based on the OPF `<spine>`
     * and maps chapter titles from the NCX (`toc.ncx`), EPUB 3 `<nav>`, or HTML headings.
     */
    internal fun parseEpubStream(
        inputStream: InputStream,
        fallbackTitle: String
    ): ParsedBookContent {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/')
                    val lower = name.lowercase()
                    val isTextOrXml = lower.endsWith(".opf") ||
                        lower.endsWith(".ncx") ||
                        lower.endsWith(".xhtml") ||
                        lower.endsWith(".html") ||
                        lower.endsWith(".htm") ||
                        lower.endsWith(".xml")
                    if (isTextOrXml) {
                        val bytes = readBoundedBytes(zis, maxBytes = 8 * 1024 * 1024)
                        if (bytes != null) {
                            entries[name] = bytes
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val hasDrm = entries.keys.any {
            it.equals("META-INF/rights.xml", ignoreCase = true) ||
                (it.equals("META-INF/encryption.xml", ignoreCase = true) &&
                    String(entries[it] ?: ByteArray(0)).contains("EncryptedData"))
        }
        if (hasDrm) {
            return ParsedBookContent(
                chapters = emptyList(),
                isDrmProtected = true,
                errorMessage = "This EPUB is DRM-encrypted and cannot be opened."
            )
        }

        val containerBytes = entries.entries.firstOrNull {
            it.key.equals("META-INF/container.xml", ignoreCase = true)
        }?.value

        val opfPath = containerBytes?.let { EpubMetadataParser.extractOpfPathFromContainer(it) }
            ?: entries.keys.firstOrNull { it.lowercase().endsWith(".opf") }
            ?: return ParsedBookContent(emptyList(), errorMessage = "Missing OPF package in EPUB.")

        val opfBytes = entries[opfPath]
            ?: entries.entries.firstOrNull { it.key.equals(opfPath, ignoreCase = true) }?.value
            ?: return ParsedBookContent(emptyList(), errorMessage = "Cannot read OPF package in EPUB.")

        val opfDir = opfPath.substringBeforeLast('/', "")
        val opfDoc = parseXmlSafe(opfBytes)
            ?: return ParsedBookContent(emptyList(), errorMessage = "Invalid OPF XML in EPUB.")

        val allNodes = opfDoc.getElementsByTagName("*")

        // 1. Build manifest id -> href map
        val idToHref = mutableMapOf<String, String>()
        var ncxHref: String? = null
        var navHref: String? = null

        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
            if (!matchesLocalTag(el.tagName, "item")) continue
            val id = el.getAttribute("id")
            val href = el.getAttribute("href")
            val mediaType = el.getAttribute("media-type").lowercase()
            val properties = el.getAttribute("properties").lowercase()
            if (id.isNotBlank() && href.isNotBlank()) {
                idToHref[id] = href
            }
            if (mediaType.contains("dtbncx") || href.lowercase().endsWith(".ncx")) {
                ncxHref = href
            }
            if (properties.split(" ").contains("nav")) {
                navHref = href
            }
        }

        // 2. Parse NCX / Nav TOC labels mapped by normalized path
        val pathToTocTitle = mutableMapOf<String, String>()
        if (ncxHref != null) {
            val ncxBytes = resolveZipEntry(ncxHref, opfDir, entries)
            if (ncxBytes != null) {
                parseNcxTocMap(ncxBytes, opfDir, ncxHref, pathToTocTitle)
            }
        }
        if (navHref != null) {
            val navBytes = resolveZipEntry(navHref, opfDir, entries)
            if (navBytes != null) {
                parseNavTocMap(navBytes, opfDir, navHref, pathToTocTitle)
            }
        }

        // 3. Collect ordered spine itemrefs
        val spineHrefs = mutableListOf<String>()
        for (i in 0 until allNodes.length) {
            val el = allNodes.item(i) as? Element ?: continue
            if (!matchesLocalTag(el.tagName, "itemref")) continue
            val idref = el.getAttribute("idref")
            val linear = el.getAttribute("linear").lowercase()
            if (linear == "no") continue
            val href = idToHref[idref] ?: continue
            spineHrefs.add(href)
        }

        // Fallback if spine was empty
        if (spineHrefs.isEmpty()) {
            spineHrefs.addAll(
                idToHref.values.filter {
                    val l = it.lowercase()
                    l.endsWith(".xhtml") || l.endsWith(".html") || l.endsWith(".htm")
                }
            )
        }

        val chapters = mutableListOf<BookChapter>()
        for (href in spineHrefs) {
            val bytes = resolveZipEntry(href, opfDir, entries) ?: continue
            val resolvedKey = normalizeZipPath(if (opfDir.isEmpty()) href else "$opfDir/$href")
            val tocTitle = pathToTocTitle[resolvedKey]
                ?: pathToTocTitle[resolvedKey.substringBefore('#')]
                ?: pathToTocTitle.entries.firstOrNull {
                    it.key.endsWith("/${href.substringBefore('#')}", ignoreCase = true)
                }?.value

            val html = String(bytes, Charsets.UTF_8)
            val extracted = extractHtmlHeadingAndParagraphs(html)
            if (extracted.paragraphs.isEmpty()) continue

            val chapterIndex = chapters.size
            val chapterTitle = tocTitle?.takeIf { it.isNotBlank() }
                ?: extracted.heading?.takeIf { it.isNotBlank() }
                ?: "Chapter ${chapterIndex + 1}"

            chapters.add(
                BookChapter(
                    index = chapterIndex,
                    title = chapterTitle,
                    paragraphs = extracted.paragraphs
                )
            )
        }

        if (chapters.isEmpty()) {
            return ParsedBookContent(
                chapters = listOf(
                    BookChapter(
                        index = 0,
                        title = fallbackTitle,
                        paragraphs = listOf("No readable text content found in this EPUB.")
                    )
                )
            )
        }

        return ParsedBookContent(chapters = chapters)
    }

    /**
     * Parses MOBI, AZW, and AZW3 (KF8) binary files by decompressing PalmDOC LZ77 records
     * and extracting chapters and paragraphs.
     */
    internal fun parseMobiAzwStream(
        inputStream: InputStream,
        fallbackTitle: String
    ): ParsedBookContent {
        val bytes = inputStream.readBytes()
        if (bytes.size < 78) {
            return ParsedBookContent(emptyList(), errorMessage = "Invalid MOBI/AZW file.")
        }

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val numRecords = buf.getShort(76).toInt() and 0xFFFF
        if (numRecords < 2 || bytes.size < 78 + numRecords * 8) {
            return ParsedBookContent(emptyList(), errorMessage = "Corrupted MOBI/AZW record table.")
        }

        val recordOffsets = IntArray(numRecords)
        for (i in 0 until numRecords) {
            recordOffsets[i] = buf.getInt(78 + i * 8)
        }

        val rec0Start = recordOffsets[0]
        if (rec0Start < 0 || rec0Start + 16 > bytes.size) {
            return ParsedBookContent(emptyList(), errorMessage = "Invalid MOBI header offset.")
        }

        val compressionType = buf.getShort(rec0Start).toInt() and 0xFFFF
        val textRecordCount = buf.getShort(rec0Start + 8).toInt() and 0xFFFF
        val encryptionType = buf.getShort(rec0Start + 12).toInt() and 0xFFFF

        if (encryptionType != 0) {
            return ParsedBookContent(
                chapters = emptyList(),
                isDrmProtected = true,
                errorMessage = "This Kindle/MOBI book is DRM-encrypted and cannot be opened."
            )
        }

        if (compressionType == 17480) {
            return ParsedBookContent(
                chapters = emptyList(),
                errorMessage = "HUFFDIC compression is not supported in this build. Please convert to standard MOBI or EPUB."
            )
        }

        var charset: Charset = Charsets.UTF_8
        var extraDataFlags = 0
        if (rec0Start + 32 <= bytes.size) {
            val magic = String(bytes, rec0Start + 16, 4, Charsets.US_ASCII)
            if (magic == "MOBI") {
                val mobiHeaderLen = buf.getInt(rec0Start + 20)
                val encodingCode = buf.getInt(rec0Start + 28)
                charset = if (encodingCode == 1252) Charsets.ISO_8859_1 else Charsets.UTF_8
                if (mobiHeaderLen >= 0xF4 && rec0Start + 16 + 0xF4 <= bytes.size) {
                    extraDataFlags = buf.getShort(rec0Start + 16 + 0xF2 - 16).toInt() and 0xFFFF
                }
            }
        }

        val maxRec = minOf(textRecordCount, numRecords - 1)
        val rawTextOut = ByteArrayOutputStream(maxRec * 4096)

        for (recIdx in 1..maxRec) {
            val start = recordOffsets[recIdx]
            val end = if (recIdx + 1 < numRecords) recordOffsets[recIdx + 1] else bytes.size
            if (start < 0 || end <= start || end > bytes.size) continue

            val trimmedEnd = trimMobiTrailingData(bytes, start, end, extraDataFlags)
            if (trimmedEnd <= start) continue

            val slice = bytes.copyOfRange(start, trimmedEnd)
            val decompressed = when (compressionType) {
                1 -> slice // Uncompressed
                2 -> decompressPalmDocLz77(slice) // PalmDOC LZ77
                else -> slice
            }
            rawTextOut.write(decompressed)
        }

        val fullMarkup = String(rawTextOut.toByteArray(), charset)
        return splitHtmlIntoChapters(fullMarkup, fallbackTitle)
    }

    /**
     * Decompresses a single PalmDOC LZ77 compressed record.
     */
    internal fun decompressPalmDocLz77(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(4096)
        var i = 0
        val len = input.size
        while (i < len) {
            val b = input[i].toInt() and 0xFF
            i++
            when {
                b == 0x00 -> {
                    out.write(0x00)
                }
                b in 0x01..0x08 -> {
                    // Copy next 1..8 bytes literally
                    val count = minOf(b, len - i)
                    out.write(input, i, count)
                    i += count
                }
                b in 0x09..0x7F -> {
                    // Literal ASCII byte
                    out.write(b)
                }
                b in 0x80..0xBF -> {
                    // Length-distance pair (2 bytes)
                    if (i >= len) break
                    val next = input[i].toInt() and 0xFF
                    i++
                    val pair = ((b shl 8) or next) and 0x3FFF
                    val distance = pair ushr 3
                    val copyLen = (pair and 0x07) + 3
                    val currentBytes = out.toByteArray()
                    if (distance in 1..currentBytes.size) {
                        var srcIdx = currentBytes.size - distance
                        // Note: LZ77 allows overlapping copy so we copy byte-by-byte from growing buffer
                        val temp = ByteArray(currentBytes.size + copyLen)
                        System.arraycopy(currentBytes, 0, temp, 0, currentBytes.size)
                        var destIdx = currentBytes.size
                        for (c in 0 until copyLen) {
                            val copiedByte = temp[srcIdx + c]
                            temp[destIdx++] = copiedByte
                            out.write(copiedByte.toInt())
                        }
                    }
                }
                b in 0xC0..0xFF -> {
                    // Space + (b xor 0x80)
                    out.write(' '.code)
                    out.write(b xor 0x80)
                }
            }
        }
        return out.toByteArray()
    }

    private fun trimMobiTrailingData(
        bytes: ByteArray,
        start: Int,
        end: Int,
        extraDataFlags: Int
    ): Int {
        var currentEnd = end
        // Bits 1..15 represent variable-length trailing entries with backward varint sizes
        var flags = extraDataFlags ushr 1
        while (flags != 0) {
            if ((flags and 1) != 0) {
                val trailSize = readBackwardVarintSize(bytes, start, currentEnd)
                if (trailSize in 1..(currentEnd - start)) {
                    currentEnd -= trailSize
                }
            }
            flags = flags ushr 1
        }
        // Bit 0 represents multibyte character overlap bytes
        if ((extraDataFlags and 1) != 0 && currentEnd > start) {
            val overlap = (bytes[currentEnd - 1].toInt() and 0x03) + 1
            if (currentEnd - overlap >= start) {
                currentEnd -= overlap
            }
        }
        return currentEnd
    }

    private fun readBackwardVarintSize(bytes: ByteArray, start: Int, end: Int): Int {
        var size = 0
        var shift = 0
        var pos = end - 1
        while (pos >= start && shift < 28) {
            val b = bytes[pos].toInt() and 0xFF
            size = size or ((b and 0x7F) shl shift)
            shift += 7
            pos--
            if ((b and 0x80) != 0) break
        }
        return size
    }

    internal fun parseHtmlStream(
        inputStream: InputStream,
        fallbackTitle: String
    ): ParsedBookContent {
        val html = String(inputStream.readBytes(), Charsets.UTF_8)
        return splitHtmlIntoChapters(html, fallbackTitle)
    }

    internal fun parseTxtStream(
        inputStream: InputStream,
        fallbackTitle: String
    ): ParsedBookContent {
        val text = String(inputStream.readBytes(), Charsets.UTF_8)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        // Split into paragraphs (separated by blank lines, or fallback to single lines if no blank lines)
        val rawParagraphs = if (text.contains("\n\n")) {
            text.split(Regex("""\n\s*\n+"""))
                .map { it.replace(Regex("""\s+"""), " ").trim() }
                .filter { it.isNotEmpty() }
        } else {
            text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
        }

        if (rawParagraphs.isEmpty()) {
            return ParsedBookContent(
                listOf(BookChapter(0, fallbackTitle, listOf("Empty text file.")))
            )
        }

        // Detect chapter headings in plain text (e.g., "Chapter 1", "PART I", "Prologue")
        val chapterHeadingRegex = Regex(
            """^(?:CHAPTER|BOOK|PART|PROLOGUE|EPILOGUE|ACT|VOLUME)\b.*$""",
            RegexOption.IGNORE_CASE
        )

        val chapters = mutableListOf<BookChapter>()
        var currentTitle = fallbackTitle
        var currentParas = mutableListOf<String>()

        for (para in rawParagraphs) {
            val isHeading = para.length <= 90 && chapterHeadingRegex.matches(para)
            if (isHeading && currentParas.size >= 3) {
                chapters.add(
                    BookChapter(
                        index = chapters.size,
                        title = currentTitle,
                        paragraphs = currentParas
                    )
                )
                currentTitle = para
                currentParas = mutableListOf(para)
            } else {
                currentParas.add(para)
                // If a plain text file has no chapter markers and exceeds 80 paragraphs, chunk cleanly
                if (currentParas.size >= 80 && chapters.size < 200) {
                    chapters.add(
                        BookChapter(
                            index = chapters.size,
                            title = if (chapters.isEmpty() && currentTitle == fallbackTitle) "Section 1" else currentTitle,
                            paragraphs = currentParas
                        )
                    )
                    currentTitle = "Section ${chapters.size + 1}"
                    currentParas = mutableListOf()
                }
            }
        }

        if (currentParas.isNotEmpty()) {
            chapters.add(
                BookChapter(
                    index = chapters.size,
                    title = currentTitle,
                    paragraphs = currentParas
                )
            )
        }

        return ParsedBookContent(chapters = chapters)
    }

    private fun splitHtmlIntoChapters(
        fullHtml: String,
        fallbackTitle: String
    ): ParsedBookContent {
        // Split by <mbp:pagebreak/> or <h1>/<h2> tags
        val rawSegments = fullHtml.split(
            Regex("""(?:<mbp:pagebreak\s*/?>|(?=<h[12]\b[^>]*>))""", RegexOption.IGNORE_CASE)
        )

        val chapters = mutableListOf<BookChapter>()
        for (segment in rawSegments) {
            val extracted = extractHtmlHeadingAndParagraphs(segment)
            if (extracted.paragraphs.isEmpty()) continue
            val idx = chapters.size
            val title = extracted.heading?.takeIf { it.isNotBlank() }
                ?: if (idx == 0) fallbackTitle else "Chapter ${idx + 1}"
            chapters.add(
                BookChapter(
                    index = idx,
                    title = title,
                    paragraphs = extracted.paragraphs
                )
            )
        }

        if (chapters.isEmpty()) {
            val single = extractHtmlHeadingAndParagraphs(fullHtml)
            chapters.add(
                BookChapter(
                    index = 0,
                    title = single.heading ?: fallbackTitle,
                    paragraphs = single.paragraphs.ifEmpty { listOf("No readable text content found.") }
                )
            )
        }

        return ParsedBookContent(chapters = chapters)
    }

    private data class HtmlChapterExtract(
        val heading: String?,
        val paragraphs: List<String>
    )

    internal fun extractHtmlHeadingAndParagraphs(html: String): HtmlChapterExtract {
        // Remove <head>, <style>, <script>, <svg> blocks
        val withoutNoise = html
            .replace(Regex("""<(head|style|script|svg)\b[^>]*>.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        val headingMatch = Regex(
            """<h[1-3]\b[^>]*>(.*?)</h[1-3]>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(withoutNoise)

        val heading = headingMatch?.groupValues?.get(1)
            ?.let { stripInlineTagsAndDecode(it) }
            ?.takeIf { it.length in 1..120 }

        // Replace block-level closing/opening tags and <br> with paragraph breaks
        val blockSegmented = withoutNoise
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(
                Regex("""</?(?:p|div|h[1-6]|li|blockquote|section|article|tr)\b[^>]*>""", RegexOption.IGNORE_CASE),
                "\n\n"
            )

        val rawLines = blockSegmented.split(Regex("""\n\s*\n|\n"""))
        val paragraphs = mutableListOf<String>()
        for (raw in rawLines) {
            val cleaned = stripInlineTagsAndDecode(raw)
            if (cleaned.isNotEmpty()) {
                paragraphs.add(cleaned)
            }
        }

        return HtmlChapterExtract(heading = heading, paragraphs = paragraphs)
    }

    internal fun stripInlineTagsAndDecode(rawHtmlFragment: String): String {
        val noTags = rawHtmlFragment.replace(Regex("""<[^>]+>"""), "")
        val decoded = decodeHtmlEntities(noTags)
        return decoded.replace(Regex("""\s+"""), " ").trim()
    }

    internal fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        var s = input
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")

        // Numeric decimal entities &#8212;
        s = Regex("""&#(\d+);""").replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        // Numeric hex entities &#x2014;
        s = Regex("""&#x([0-9a-fA-F]+);""").replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return s
    }

    private fun parseNcxTocMap(
        ncxBytes: ByteArray,
        opfDir: String,
        ncxHref: String,
        outMap: MutableMap<String, String>
    ) {
        val doc = parseXmlSafe(ncxBytes) ?: return
        val ncxFull = normalizeZipPath(if (opfDir.isEmpty()) ncxHref else "$opfDir/$ncxHref")
        val ncxDir = ncxFull.substringBeforeLast('/', "")

        val allNodes = doc.getElementsByTagName("*")
        for (i in 0 until allNodes.length) {
            val navPoint = allNodes.item(i) as? Element ?: continue
            if (!matchesLocalTag(navPoint.tagName, "navpoint")) continue

            var labelText: String? = null
            var contentSrc: String? = null
            val children = navPoint.childNodes
            for (c in 0 until children.length) {
                val child = children.item(c) as? Element ?: continue
                if (matchesLocalTag(child.tagName, "navlabel")) {
                    labelText = child.textContent?.replace(Regex("""\s+"""), " ")?.trim()
                } else if (matchesLocalTag(child.tagName, "content")) {
                    contentSrc = child.getAttribute("src")
                }
            }
            if (!labelText.isNullOrBlank() && !contentSrc.isNullOrBlank()) {
                val decoded = runCatching { URLDecoder.decode(contentSrc, "UTF-8") }.getOrDefault(contentSrc)
                val fullKey = normalizeZipPath(if (ncxDir.isEmpty()) decoded else "$ncxDir/$decoded")
                outMap.putIfAbsent(fullKey, labelText)
                outMap.putIfAbsent(fullKey.substringBefore('#'), labelText)
            }
        }
    }

    private fun parseNavTocMap(
        navBytes: ByteArray,
        opfDir: String,
        navHref: String,
        outMap: MutableMap<String, String>
    ) {
        val navFull = normalizeZipPath(if (opfDir.isEmpty()) navHref else "$opfDir/$navHref")
        val navDir = navFull.substringBeforeLast('/', "")
        val html = String(navBytes, Charsets.UTF_8)
        val linkRegex = Regex(
            """<a\b[^>]+href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in linkRegex.findAll(html)) {
            val rawHref = m.groupValues[1].trim()
            val label = stripInlineTagsAndDecode(m.groupValues[2])
            if (rawHref.isNotEmpty() && label.isNotEmpty()) {
                val decoded = runCatching { URLDecoder.decode(rawHref, "UTF-8") }.getOrDefault(rawHref)
                val fullKey = normalizeZipPath(if (navDir.isEmpty()) decoded else "$navDir/$decoded")
                outMap.putIfAbsent(fullKey, label)
                outMap.putIfAbsent(fullKey.substringBefore('#'), label)
            }
        }
    }

    private fun resolveZipEntry(
        rawHref: String,
        opfDir: String,
        entries: Map<String, ByteArray>
    ): ByteArray? {
        val cleanHref = runCatching { URLDecoder.decode(rawHref, "UTF-8") }
            .getOrDefault(rawHref)
            .substringBefore('#')
            .replace('\\', '/')
            .trimStart('/')

        val combined = normalizeZipPath(if (opfDir.isEmpty()) cleanHref else "$opfDir/$cleanHref")
        return entries[combined]
            ?: entries[cleanHref]
            ?: entries.entries.firstOrNull { (k, _) ->
                k.equals(combined, ignoreCase = true) ||
                    k.equals(cleanHref, ignoreCase = true) ||
                    k.endsWith("/$cleanHref", ignoreCase = true)
            }?.value
    }

    private fun normalizeZipPath(path: String): String {
        val parts = mutableListOf<String>()
        for (seg in path.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    private fun matchesLocalTag(tagName: String, expected: String): Boolean {
        val lower = tagName.lowercase()
        return lower == expected || lower.endsWith(":$expected")
    }

    private fun parseXmlSafe(bytes: ByteArray) = runCatching {
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
        }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }.getOrNull()

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

