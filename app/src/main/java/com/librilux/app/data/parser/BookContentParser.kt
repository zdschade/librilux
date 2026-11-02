package com.librilux.app.data.parser

import android.content.ContentResolver
import android.net.Uri
import com.librilux.app.data.storage.EpubImageCache
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.InlineStyleSpan
import com.librilux.app.domain.model.ParsedBookContent
import com.librilux.app.domain.model.RichTextStyles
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
 * Extracts structured [BookChapter]s with rich inline formatting (`bold`, `italic`, `underline`, etc.)
 * and embedded EPUB images (`<img>`, `<svg><image>`) with zero third-party reader SDKs.
 */
object BookContentParser {

    // Pre-compiled regexes for fast reuse across chapters
    private val CSS_COMMENT_REGEX = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
    private val CSS_RULE_REGEX = Regex("""([^{}]+)\{([^{}]+)\}""")
    private val CSS_CLASS_SELECTOR_REGEX = Regex("""\.([A-Za-z0-9_-]+)""")
    private val STYLE_BLOCK_REGEX = Regex("""<style\b[^>]*>(.*?)</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NAV_LINK_REGEX = Regex(
        """<a\b[^>]+href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HTML_CHAPTER_SPLIT_REGEX = Regex(
        """(?:<mbp:pagebreak\s*/?>|(?=<h[12]\b[^>]*>))""",
        RegexOption.IGNORE_CASE
    )
    private val TXT_PARAGRAPH_SPLIT_REGEX = Regex("""\n\s*\n+""")
    private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")
    private val TXT_CHAPTER_HEADING_REGEX = Regex(
        """^(?:CHAPTER|BOOK|PART|PROLOGUE|EPILOGUE|ACT|VOLUME)\b.*$""",
        RegexOption.IGNORE_CASE
    )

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
     * Parses an EPUB archive stream into ordered [BookChapter]s based on the OPF `<spine>`,
     * maps chapter titles from NCX/Nav, extracts CSS typography rules, and caches embedded images.
     */
    internal fun parseEpubStream(
        inputStream: InputStream,
        fallbackTitle: String
    ): ParsedBookContent {
        val textEntries = mutableMapOf<String, ByteArray>()
        val imageAspectRatios = mutableMapOf<String, Float>()
        val imageDimensions = mutableMapOf<String, Pair<Int, Int>>()
        val cssClassStyles = mutableMapOf<String, Int>()

        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = normalizeZipPath(entry.name)
                    val lower = name.lowercase()
                    when {
                        lower.endsWith(".opf") ||
                            lower.endsWith(".ncx") ||
                            lower.endsWith(".xhtml") ||
                            lower.endsWith(".html") ||
                            lower.endsWith(".htm") ||
                            lower.endsWith(".xml") -> {
                            val bytes = readBoundedBytes(zis, maxBytes = 8 * 1024 * 1024)
                            if (bytes != null) {
                                textEntries[name] = bytes
                            }
                        }
                        lower.endsWith(".css") -> {
                            val bytes = readBoundedBytes(zis, maxBytes = 2 * 1024 * 1024)
                            if (bytes != null) {
                                parseCssStyles(String(bytes, Charsets.UTF_8), cssClassStyles)
                            }
                        }
                        lower.endsWith(".jpg") ||
                            lower.endsWith(".jpeg") ||
                            lower.endsWith(".png") ||
                            lower.endsWith(".webp") ||
                            lower.endsWith(".gif") ||
                            lower.endsWith(".bmp") ||
                            lower.endsWith(".svg") -> {
                            val bytes = readBoundedBytes(zis, maxBytes = 10 * 1024 * 1024)
                            if (bytes != null && bytes.isNotEmpty()) {
                                val dims = EpubImageCache.readImageDimensions(bytes)
                                val aspect = if (dims != null && dims.first > 0 && dims.second > 0) {
                                    imageDimensions[name] = dims
                                    (dims.first.toFloat() / dims.second.toFloat()).coerceIn(0.2f, 15.0f)
                                } else {
                                    EpubImageCache.readImageAspectRatio(bytes)
                                }
                                imageAspectRatios[name] = aspect
                                EpubImageCache.putCompressedImage(name, bytes)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val hasDrm = textEntries.keys.any {
            it.equals("META-INF/rights.xml", ignoreCase = true) ||
                (it.equals("META-INF/encryption.xml", ignoreCase = true) &&
                    String(textEntries[it] ?: ByteArray(0)).contains("EncryptedData"))
        }
        if (hasDrm) {
            return ParsedBookContent(
                chapters = emptyList(),
                isDrmProtected = true,
                errorMessage = "This EPUB is DRM-encrypted and cannot be opened."
            )
        }

        val containerBytes = textEntries.entries.firstOrNull {
            it.key.equals("META-INF/container.xml", ignoreCase = true)
        }?.value

        val opfPath = containerBytes?.let { EpubMetadataParser.extractOpfPathFromContainer(it) }
            ?.let { normalizeZipPath(it) }
            ?: textEntries.keys.firstOrNull { it.lowercase().endsWith(".opf") }
            ?: return ParsedBookContent(emptyList(), errorMessage = "Missing OPF package in EPUB.")

        val opfBytes = textEntries[opfPath]
            ?: textEntries.entries.firstOrNull { it.key.equals(opfPath, ignoreCase = true) }?.value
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
            val ncxBytes = resolveZipEntry(ncxHref, opfDir, textEntries)
            if (ncxBytes != null) {
                parseNcxTocMap(ncxBytes, opfDir, ncxHref, pathToTocTitle)
            }
        }
        if (navHref != null) {
            val navBytes = resolveZipEntry(navHref, opfDir, textEntries)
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
            val bytes = resolveZipEntry(href, opfDir, textEntries) ?: continue
            val cleanHref = decodeUrlPath(href.substringBefore('#'))
            val resolvedKey = normalizeZipPath(if (opfDir.isEmpty()) cleanHref else "$opfDir/$cleanHref")
            val chapterDir = resolvedKey.substringBeforeLast('/', "")

            val tocTitle = pathToTocTitle[resolvedKey]
                ?: pathToTocTitle[resolvedKey.substringBefore('#')]
                ?: pathToTocTitle.entries.firstOrNull {
                    it.key.endsWith("/$cleanHref", ignoreCase = true)
                }?.value

            val html = String(bytes, Charsets.UTF_8)
            val extracted = extractHtmlHeadingAndParagraphs(
                html = html,
                chapterDir = chapterDir,
                cssClassStyles = cssClassStyles,
                imageAspectRatios = imageAspectRatios,
                imageDimensions = imageDimensions
            )
            if (extracted.blocks.isEmpty()) continue

            val chapterIndex = chapters.size
            val chapterTitle = tocTitle?.takeIf { it.isNotBlank() }
                ?: extracted.heading?.takeIf { it.isNotBlank() }
                ?: "Chapter ${chapterIndex + 1}"

            chapters.add(
                BookChapter(
                    index = chapterIndex,
                    title = chapterTitle,
                    paragraphs = extracted.paragraphs,
                    blocks = extracted.blocks,
                    headingAlignOverride = extracted.headingAlignOverride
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
     * and extracting chapters and rich-formatted paragraphs.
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
                1 -> slice
                2 -> decompressPalmDocLz77(slice)
                else -> slice
            }
            rawTextOut.write(decompressed)
        }

        val fullMarkup = String(rawTextOut.toByteArray(), charset)
        return splitHtmlIntoChapters(fullMarkup, fallbackTitle)
    }

    /**
     * Decompresses a single PalmDOC LZ77 compressed record using a fast pre-allocated byte array.
     */
    internal fun decompressPalmDocLz77(input: ByteArray): ByteArray {
        var temp = ByteArray(maxOf(4096, input.size * 2))
        var outPos = 0
        fun ensureCapacity(extra: Int) {
            if (outPos + extra > temp.size) {
                temp = temp.copyOf(maxOf(temp.size * 2, outPos + extra))
            }
        }

        var i = 0
        val len = input.size
        while (i < len) {
            val b = input[i].toInt() and 0xFF
            i++
            when {
                b == 0x00 -> {
                    ensureCapacity(1)
                    temp[outPos++] = 0
                }
                b in 0x01..0x08 -> {
                    val count = minOf(b, len - i)
                    ensureCapacity(count)
                    System.arraycopy(input, i, temp, outPos, count)
                    outPos += count
                    i += count
                }
                b in 0x09..0x7F -> {
                    ensureCapacity(1)
                    temp[outPos++] = b.toByte()
                }
                b in 0x80..0xBF -> {
                    if (i >= len) break
                    val next = input[i].toInt() and 0xFF
                    i++
                    val pair = ((b shl 8) or next) and 0x3FFF
                    val distance = pair ushr 3
                    val copyLen = (pair and 0x07) + 3
                    if (distance in 1..outPos) {
                        ensureCapacity(copyLen)
                        val srcStart = outPos - distance
                        for (c in 0 until copyLen) {
                            temp[outPos++] = temp[srcStart + c]
                        }
                    }
                }
                b in 0xC0..0xFF -> {
                    ensureCapacity(2)
                    temp[outPos++] = ' '.code.toByte()
                    temp[outPos++] = (b xor 0x80).toByte()
                }
            }
        }
        return temp.copyOf(outPos)
    }

    private fun trimMobiTrailingData(
        bytes: ByteArray,
        start: Int,
        end: Int,
        extraDataFlags: Int
    ): Int {
        var currentEnd = end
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

        val rawParagraphs = if (text.contains("\n\n")) {
            text.split(TXT_PARAGRAPH_SPLIT_REGEX)
                .map { it.replace(WHITESPACE_COLLAPSE_REGEX, " ").trim() }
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

        val chapters = mutableListOf<BookChapter>()
        var currentTitle = fallbackTitle
        var currentParas = mutableListOf<String>()

        for (para in rawParagraphs) {
            val isHeading = para.length <= 90 && TXT_CHAPTER_HEADING_REGEX.matches(para)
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
        val cssClassStyles = mutableMapOf<String, Int>()
        for (m in STYLE_BLOCK_REGEX.findAll(fullHtml)) {
            parseCssStyles(m.groupValues[1], cssClassStyles)
        }

        val rawSegments = fullHtml.split(HTML_CHAPTER_SPLIT_REGEX)
        val chapters = mutableListOf<BookChapter>()
        for (segment in rawSegments) {
            val extracted = extractHtmlHeadingAndParagraphs(
                html = segment,
                cssClassStyles = cssClassStyles
            )
            if (extracted.blocks.isEmpty()) continue
            val idx = chapters.size
            val title = extracted.heading?.takeIf { it.isNotBlank() }
                ?: if (idx == 0) fallbackTitle else "Chapter ${idx + 1}"
            chapters.add(
                BookChapter(
                    index = idx,
                    title = title,
                    paragraphs = extracted.paragraphs,
                    blocks = extracted.blocks,
                    headingAlignOverride = extracted.headingAlignOverride
                )
            )
        }

        if (chapters.isEmpty()) {
            val single = extractHtmlHeadingAndParagraphs(fullHtml, cssClassStyles = cssClassStyles)
            chapters.add(
                BookChapter(
                    index = 0,
                    title = single.heading ?: fallbackTitle,
                    paragraphs = single.paragraphs.ifEmpty { listOf("No readable text content found.") },
                    blocks = single.blocks.ifEmpty { listOf(ChapterBlock(text = "No readable text content found.")) }
                )
            )
        }

        return ParsedBookContent(chapters = chapters)
    }

    internal data class HtmlChapterExtract(
        val heading: String?,
        val paragraphs: List<String>,
        val blocks: List<ChapterBlock> = emptyList(),
        val headingAlignOverride: String? = null
    )

    private data class StyleFrame(
        val tagName: String,
        val flags: Int,
        val startOffset: Int
    )

    /**
     * Single-pass linear HTML scanner that extracts:
     * - Chapter heading (`<h1>`..`<h3>`)
     * - Rich inline formatting spans (`bold`, `italic`, `underline`, `strikethrough`, `monospace`, `sup`, `sub`)
     *   from semantic tags, inline `style="..."` attributes, and CSS classes (`cssClassStyles`)
     * - Embedded images (`<img src="...">` and SVG `<image xlink:href="...">`)
     */
    internal fun extractHtmlHeadingAndParagraphs(
        html: String,
        chapterDir: String = "",
        cssClassStyles: Map<String, Int> = emptyMap(),
        imageAspectRatios: Map<String, Float> = emptyMap(),
        imageDimensions: Map<String, Pair<Int, Int>> = emptyMap()
    ): HtmlChapterExtract {
        // Parse any local <style> blocks inside this chapter's HTML
        val mergedCss = if (html.contains("<style", ignoreCase = true)) {
            val localMap = cssClassStyles.toMutableMap()
            for (m in STYLE_BLOCK_REGEX.findAll(html)) {
                parseCssStyles(m.groupValues[1], localMap)
            }
            localMap
        } else {
            cssClassStyles
        }

        val blocks = mutableListOf<ChapterBlock>()
        var chapterHeading: String? = null
        var chapterHeadingAlignOverride: String? = null

        val currentText = StringBuilder(256)
        val currentSpans = mutableListOf<InlineStyleSpan>()
        val styleStack = ArrayDeque<StyleFrame>()
        var currentBlockIsSubheading = false
        var currentBlockAlignOverride: String? = null
        var inHeadingLevel = 0
        val headingBuilder = StringBuilder()

        var ignoredTagDepth = 0
        var lastWasSpace = true

        fun flushCurrentParagraph() {
            // Close any still-open inline spans at end of paragraph
            val rawLen = currentText.length
            if (rawLen == 0) {
                currentSpans.clear()
                styleStack.clear()
                currentBlockIsSubheading = false
                currentBlockAlignOverride = null
                lastWasSpace = true
                return
            }

            // Trim trailing space
            var trimmedEnd = rawLen
            while (trimmedEnd > 0 && currentText[trimmedEnd - 1] == ' ') {
                trimmedEnd--
            }
            var trimmedStart = 0
            while (trimmedStart < trimmedEnd && currentText[trimmedStart] == ' ') {
                trimmedStart++
            }

            if (trimmedEnd > trimmedStart) {
                val finalString = currentText.substring(trimmedStart, trimmedEnd)
                // Finalize any open style frames
                for (frame in styleStack) {
                    if (frame.flags != 0 && trimmedEnd > frame.startOffset) {
                        currentSpans.add(InlineStyleSpan(frame.startOffset, trimmedEnd, frame.flags))
                    }
                }
                val adjustedSpans = currentSpans.mapNotNull { sp ->
                    val s = (sp.start - trimmedStart).coerceIn(0, finalString.length)
                    val e = (sp.end - trimmedStart).coerceIn(0, finalString.length)
                    if (e > s && sp.styleFlags != 0) InlineStyleSpan(s, e, sp.styleFlags) else null
                }
                blocks.add(
                    ChapterBlock(
                        text = finalString,
                        spans = adjustedSpans,
                        isSubheading = currentBlockIsSubheading,
                        textAlignOverride = currentBlockAlignOverride
                    )
                )
            }

            currentText.setLength(0)
            currentSpans.clear()
            styleStack.clear()
            currentBlockIsSubheading = false
            currentBlockAlignOverride = null
            lastWasSpace = true
        }

        var i = 0
        val len = html.length
        while (i < len) {
            val ch = html[i]
            if (ch == '<') {
                // Comment <!-- ... -->
                if (html.startsWith("<!--", i)) {
                    val endComment = html.indexOf("-->", i + 4)
                    i = if (endComment >= 0) endComment + 3 else len
                    continue
                }
                // CDATA or DOCTYPE or XML declaration
                if (i + 1 < len && (html[i + 1] == '!' || html[i + 1] == '?')) {
                    val closeIdx = html.indexOf('>', i + 2)
                    i = if (closeIdx >= 0) closeIdx + 1 else len
                    continue
                }

                val tagClose = html.indexOf('>', i + 1)
                if (tagClose < 0) break

                val rawTagContent = html.substring(i + 1, tagClose).trim()
                i = tagClose + 1
                if (rawTagContent.isEmpty()) continue

                val isClosing = rawTagContent[0] == '/'
                val isSelfClosing = rawTagContent.endsWith('/')
                val cleanTagContent = rawTagContent.trimStart('/').trimEnd('/').trim()
                if (cleanTagContent.isEmpty()) continue

                // Extract tag name
                var nameEnd = 0
                while (nameEnd < cleanTagContent.length && !cleanTagContent[nameEnd].isWhitespace()) {
                    nameEnd++
                }
                val rawTagName = cleanTagContent.substring(0, nameEnd).lowercase()
                val localTagName = rawTagName.substringAfterLast(':')
                val attrString = if (nameEnd < cleanTagContent.length) cleanTagContent.substring(nameEnd) else ""

                // Ignored metadata/style/script tags (note: NOT svg so we can extract <svg><image>)
                if (localTagName == "head" || localTagName == "style" ||
                    localTagName == "script" || localTagName == "title"
                ) {
                    if (isClosing) {
                        ignoredTagDepth = (ignoredTagDepth - 1).coerceAtLeast(0)
                    } else if (!isSelfClosing) {
                        ignoredTagDepth++
                    }
                    continue
                }

                if (ignoredTagDepth > 0) continue

                // Check for embedded image: <img> or SVG <image>
                if (!isClosing && (localTagName == "img" || localTagName == "image")) {
                    val rawSrc = extractAttributeValue(attrString, "src")
                        ?: extractAttributeValue(attrString, "xlink:href")
                        ?: extractAttributeValue(attrString, "href")
                    if (!rawSrc.isNullOrBlank() && !rawSrc.startsWith("data:", ignoreCase = true)) {
                        flushCurrentParagraph()
                        val resolved = resolveImageEntryPath(rawSrc, chapterDir, imageAspectRatios.keys)
                        val aspect = imageAspectRatios[resolved] ?: 0.75f
                        val dims = imageDimensions[resolved]
                        val intrinsicW = dims?.first ?: 0
                        val intrinsicH = dims?.second ?: 0
                        blocks.add(
                            ChapterBlock(
                                text = "",
                                imageEntryPath = resolved,
                                imageAspectRatio = aspect,
                                imageIntrinsicWidth = intrinsicW,
                                imageIntrinsicHeight = intrinsicH
                            )
                        )
                    }
                    continue
                }

                // Line break
                if (localTagName == "br") {
                    while (currentText.isNotEmpty() && currentText.last() == ' ') {
                        currentText.deleteCharAt(currentText.length - 1)
                    }
                    if (currentText.isNotEmpty() && !currentText.endsWith("\n\n")) {
                        currentText.append('\n')
                        lastWasSpace = true
                    }
                    continue
                }

                // Block-level elements
                val isBlock = localTagName == "p" || localTagName == "div" ||
                    localTagName == "h1" || localTagName == "h2" || localTagName == "h3" ||
                    localTagName == "h4" || localTagName == "h5" || localTagName == "h6" ||
                    localTagName == "li" || localTagName == "blockquote" ||
                    localTagName == "section" || localTagName == "article" ||
                    localTagName == "tr" || localTagName == "hr" || localTagName == "pre"

                if (isBlock) {
                    val isContainerBlock = localTagName == "div" || localTagName == "blockquote" ||
                        localTagName == "section" || localTagName == "article"
                    if (isClosing) {
                        if (inHeadingLevel in 1..3 && chapterHeading == null) {
                            val hText = headingBuilder.toString().trim()
                            if (hText.length in 1..120) {
                                chapterHeading = hText
                                chapterHeadingAlignOverride = currentBlockAlignOverride
                            }
                        }
                        inHeadingLevel = 0
                        headingBuilder.setLength(0)
                        flushCurrentParagraph()
                        val idxInStack = styleStack.indexOfLast { it.tagName == localTagName }
                        if (idxInStack >= 0) {
                            styleStack.removeAt(idxInStack)
                        }
                    } else {
                        flushCurrentParagraph()
                        val tagDefaultFlags = mergedCss["tag:$localTagName"] ?: 0
                        val attrFlags = tagDefaultFlags or extractStyleFlagsFromAttributes(attrString, mergedCss)
                        val alignOverride = when {
                            (attrFlags and RichTextStyles.ALIGN_LEFT) != 0 -> "LEFT"
                            (attrFlags and RichTextStyles.ALIGN_RIGHT) != 0 -> "RIGHT"
                            (attrFlags and RichTextStyles.ALIGN_CENTER) != 0 -> "CENTER"
                            else -> null
                        }
                        if (alignOverride != null || !isContainerBlock) {
                            currentBlockAlignOverride = alignOverride
                        }
                        if (localTagName.length == 2 && localTagName[0] == 'h' && localTagName[1] in '1'..'6') {
                            inHeadingLevel = localTagName[1] - '0'
                            currentBlockIsSubheading = true
                            styleStack.addLast(StyleFrame(localTagName, RichTextStyles.BOLD, 0))
                        } else if (localTagName == "blockquote") {
                            styleStack.addLast(StyleFrame(localTagName, RichTextStyles.ITALIC, 0))
                        } else if (localTagName == "pre") {
                            styleStack.addLast(StyleFrame(localTagName, RichTextStyles.MONOSPACE, 0))
                        }
                        if (attrFlags != 0) {
                            styleStack.addLast(StyleFrame(localTagName, attrFlags, 0))
                        }
                    }
                    continue
                }

                // Inline elements
                if (isClosing) {
                    val idxInStack = styleStack.indexOfLast { it.tagName == localTagName }
                    if (idxInStack >= 0) {
                        val frame = styleStack.removeAt(idxInStack)
                        if (frame.flags != 0 && currentText.length > frame.startOffset) {
                            currentSpans.add(
                                InlineStyleSpan(
                                    start = frame.startOffset,
                                    end = currentText.length,
                                    styleFlags = frame.flags
                                )
                            )
                        }
                    }
                } else if (!isSelfClosing) {
                    var flags = when (localTagName) {
                        "b", "strong", "th" -> RichTextStyles.BOLD
                        "i", "em", "cite", "dfn", "var" -> RichTextStyles.ITALIC
                        "u", "ins" -> RichTextStyles.UNDERLINE
                        "s", "strike", "del" -> RichTextStyles.STRIKETHROUGH
                        "code", "tt", "kbd", "samp" -> RichTextStyles.MONOSPACE
                        "sup" -> RichTextStyles.SUPERSCRIPT
                        "sub" -> RichTextStyles.SUBSCRIPT
                        else -> 0
                    }
                    flags = flags or extractStyleFlagsFromAttributes(attrString, mergedCss)
                    if (flags != 0 || localTagName == "span" || localTagName == "font" || localTagName == "a") {
                        styleStack.addLast(StyleFrame(localTagName, flags, currentText.length))
                    }
                }
            } else if (ignoredTagDepth > 0) {
                i++
            } else if (ch == '&') {
                val semi = html.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = html.substring(i + 1, semi)
                    val decoded = decodeSingleEntity(entity)
                    if (decoded != null) {
                        appendCollapsedText(decoded, currentText, headingBuilder, inHeadingLevel) { lastWasSpace = it }
                            .also { lastWasSpace = it }
                        i = semi + 1
                        continue
                    }
                }
                if (lastWasSpace && ch.isWhitespace()) {
                    i++
                } else {
                    currentText.append('&')
                    if (inHeadingLevel in 1..3) headingBuilder.append('&')
                    lastWasSpace = false
                    i++
                }
            } else {
                if (ch == '\u00AD' || ch == '\u200B' || ch == '\uFEFF') {
                    // Strip invisible soft-hyphen and zero-width characters so Compose Hyphens.Auto handles line breaks cleanly
                } else if (ch.isWhitespace() || ch == '\u00A0') {
                    if (!lastWasSpace && currentText.isNotEmpty()) {
                        currentText.append(' ')
                        if (inHeadingLevel in 1..3) headingBuilder.append(' ')
                        lastWasSpace = true
                    }
                } else {
                    currentText.append(ch)
                    if (inHeadingLevel in 1..3) headingBuilder.append(ch)
                    lastWasSpace = false
                }
                i++
            }
        }

        flushCurrentParagraph()

        val cleanedBlocks = mutableListOf<ChapterBlock>()
        for (block in blocks) {
            if (block.isAsterism && cleanedBlocks.isNotEmpty() && cleanedBlocks.last().isImage) {
                // An image block directly precedes a text scene break indicator (* * *).
                // Remove the redundant preceding image block so the clean *** text indicator
                // renders directly without leaving a gap!
                cleanedBlocks.removeAt(cleanedBlocks.lastIndex)
            } else if (block.isImage && cleanedBlocks.isNotEmpty() && cleanedBlocks.last().isAsterism) {
                // An image block directly follows a text scene break indicator (* * *).
                continue
            }
            cleanedBlocks.add(block)
        }

        val textParagraphs = cleanedBlocks.mapNotNull { block ->
            if (block.isImage) null else block.text.takeIf { it.isNotEmpty() }
        }

        return HtmlChapterExtract(
            heading = chapterHeading,
            paragraphs = textParagraphs,
            blocks = cleanedBlocks,
            headingAlignOverride = chapterHeadingAlignOverride
        )
    }

    private inline fun appendCollapsedText(
        decoded: String,
        currentText: StringBuilder,
        headingBuilder: StringBuilder,
        inHeadingLevel: Int,
        updateSpace: (Boolean) -> Unit
    ): Boolean {
        var spaceState = currentText.isEmpty() || currentText.last() == ' '
        for (c in decoded) {
            if (c.isWhitespace() || c == '\u00A0') {
                if (!spaceState && currentText.isNotEmpty()) {
                    currentText.append(' ')
                    if (inHeadingLevel in 1..3) headingBuilder.append(' ')
                    spaceState = true
                }
            } else {
                currentText.append(c)
                if (inHeadingLevel in 1..3) headingBuilder.append(c)
                spaceState = false
            }
        }
        updateSpace(spaceState)
        return spaceState
    }

    internal fun parseCssStyles(cssText: String, outClassStyles: MutableMap<String, Int>) {
        val cleanCss = cssText.replace(CSS_COMMENT_REGEX, "")
        for (ruleMatch in CSS_RULE_REGEX.findAll(cleanCss)) {
            val selectors = ruleMatch.groupValues[1]
            val body = ruleMatch.groupValues[2].lowercase()
            val flags = parseStyleDeclarationFlags(body)
            if (flags != 0) {
                for (clsMatch in CSS_CLASS_SELECTOR_REGEX.findAll(selectors)) {
                    val className = clsMatch.groupValues[1].lowercase()
                    outClassStyles[className] = (outClassStyles[className] ?: 0) or flags
                }
                for (sel in selectors.split(',')) {
                    val cleanSel = sel.trim().lowercase()
                    if (cleanSel in listOf("h1", "h2", "h3", "h4", "h5", "h6")) {
                        outClassStyles["tag:$cleanSel"] = (outClassStyles["tag:$cleanSel"] ?: 0) or flags
                    }
                }
            }
        }
    }

    private fun extractStyleFlagsFromAttributes(
        attrString: String,
        cssClassStyles: Map<String, Int>
    ): Int {
        if (attrString.isEmpty()) return 0
        var flags = 0
        val classAttr = extractAttributeValue(attrString, "class")
        if (!classAttr.isNullOrBlank()) {
            for (cls in classAttr.split(' ')) {
                val lower = cls.trim().lowercase()
                if (lower.isEmpty()) continue
                cssClassStyles[lower]?.let { flags = flags or it }
                if (lower.contains("italic") || lower.contains("oblique")) {
                    flags = flags or RichTextStyles.ITALIC
                }
                if (lower.contains("bold")) {
                    flags = flags or RichTextStyles.BOLD
                }
                if (lower.contains("underline")) {
                    flags = flags or RichTextStyles.UNDERLINE
                }
            }
        }
        val alignAttr = extractAttributeValue(attrString, "align")?.lowercase()
        if (!alignAttr.isNullOrBlank()) {
            when (alignAttr) {
                "left", "start" -> flags = flags or RichTextStyles.ALIGN_LEFT
                "center", "middle" -> flags = flags or RichTextStyles.ALIGN_CENTER
                "right", "end" -> flags = flags or RichTextStyles.ALIGN_RIGHT
            }
        }
        val styleAttr = extractAttributeValue(attrString, "style")
        if (!styleAttr.isNullOrBlank()) {
            flags = flags or parseStyleDeclarationFlags(styleAttr.lowercase())
        }
        return flags
    }

    private fun parseStyleDeclarationFlags(lowerStyleBody: String): Int {
        var flags = 0
        if (lowerStyleBody.contains("font-style")) {
            if (lowerStyleBody.contains("italic") || lowerStyleBody.contains("oblique")) {
                flags = flags or RichTextStyles.ITALIC
            }
        }
        if (lowerStyleBody.contains("font-weight")) {
            if (lowerStyleBody.contains("bold") ||
                lowerStyleBody.contains("600") ||
                lowerStyleBody.contains("700") ||
                lowerStyleBody.contains("800") ||
                lowerStyleBody.contains("900")
            ) {
                flags = flags or RichTextStyles.BOLD
            }
        }
        if (lowerStyleBody.contains("text-decoration")) {
            if (lowerStyleBody.contains("underline")) {
                flags = flags or RichTextStyles.UNDERLINE
            }
            if (lowerStyleBody.contains("line-through")) {
                flags = flags or RichTextStyles.STRIKETHROUGH
            }
        }
        if (lowerStyleBody.contains("monospace") || lowerStyleBody.contains("courier")) {
            flags = flags or RichTextStyles.MONOSPACE
        }
        if (lowerStyleBody.contains("vertical-align")) {
            val afterValign = lowerStyleBody.substringAfter("vertical-align").substringBefore(';')
            when {
                afterValign.contains("super") -> flags = flags or RichTextStyles.SUPERSCRIPT
                afterValign.contains("sub") -> flags = flags or RichTextStyles.SUBSCRIPT
            }
        }
        if (lowerStyleBody.contains("text-align")) {
            val afterAlign = lowerStyleBody.substringAfter("text-align").substringBefore(';')
            when {
                afterAlign.contains("left") || afterAlign.contains("start") -> {
                    flags = flags or RichTextStyles.ALIGN_LEFT
                }
                afterAlign.contains("right") || afterAlign.contains("end") -> {
                    flags = flags or RichTextStyles.ALIGN_RIGHT
                }
                afterAlign.contains("center") -> {
                    flags = flags or RichTextStyles.ALIGN_CENTER
                }
            }
        }
        return flags
    }

    private fun extractAttributeValue(attrString: String, attrName: String): String? {
        val search = "$attrName="
        val idx = attrString.indexOf(search, ignoreCase = true)
        if (idx < 0) return null
        var pos = idx + search.length
        while (pos < attrString.length && attrString[pos].isWhitespace()) pos++
        if (pos >= attrString.length) return null
        val quote = attrString[pos]
        return if (quote == '"' || quote == '\'') {
            val endQuote = attrString.indexOf(quote, pos + 1)
            if (endQuote > pos) attrString.substring(pos + 1, endQuote).trim() else null
        } else {
            var end = pos
            while (end < attrString.length && !attrString[end].isWhitespace()) end++
            attrString.substring(pos, end).trim()
        }
    }

    private fun resolveImageEntryPath(
        rawSrc: String,
        chapterDir: String,
        knownImagePaths: Set<String>
    ): String {
        val clean = decodeUrlPath(rawSrc.substringBefore('#').substringBefore('?'))
            .replace('\\', '/')
            .trimStart('/')
        val combined = normalizeZipPath(if (chapterDir.isEmpty()) clean else "$chapterDir/$clean")
        if (knownImagePaths.contains(combined)) return combined
        if (knownImagePaths.contains(clean)) return clean
        return knownImagePaths.firstOrNull {
            it.equals(combined, ignoreCase = true) ||
                it.equals(clean, ignoreCase = true) ||
                it.endsWith("/$clean", ignoreCase = true)
        } ?: combined
    }

    internal fun stripInlineTagsAndDecode(rawHtmlFragment: String): String {
        val noTags = rawHtmlFragment.replace(Regex("""<[^>]+>"""), "")
        val decoded = decodeHtmlEntities(noTags)
        return decoded.replace(WHITESPACE_COLLAPSE_REGEX, " ").trim()
    }

    internal fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val decoded = decodeSingleEntity(input.substring(i + 1, semi))
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(input[i])
            i++
        }
        return sb.toString()
    }

    private fun decodeSingleEntity(entity: String): String? {
        if (entity.startsWith("#x") || entity.startsWith("#X")) {
            val code = entity.substring(2).toIntOrNull(16)
            if (code == 0xAD || code == 0x200B || code == 0xFEFF) return ""
            return if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else null
        }
        if (entity.startsWith("#")) {
            val code = entity.substring(1).toIntOrNull()
            if (code == 173 || code == 8203 || code == 65279) return ""
            return if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else null
        }
        return when (entity.lowercase()) {
            "shy", "zwsp" -> ""
            "nbsp" -> " "
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos", "#39" -> "'"
            "rsquo" -> "’"
            "lsquo" -> "‘"
            "rdquo" -> "”"
            "ldquo" -> "“"
            "mdash" -> "—"
            "ndash" -> "–"
            "hellip" -> "…"
            "copy" -> "©"
            "reg" -> "®"
            "trade" -> "™"
            else -> null
        }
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
                    labelText = child.textContent?.replace(WHITESPACE_COLLAPSE_REGEX, " ")?.trim()
                } else if (matchesLocalTag(child.tagName, "content")) {
                    contentSrc = child.getAttribute("src")
                }
            }
            if (!labelText.isNullOrBlank() && !contentSrc.isNullOrBlank()) {
                val decoded = decodeUrlPath(contentSrc)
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
        for (m in NAV_LINK_REGEX.findAll(html)) {
            val rawHref = m.groupValues[1].trim()
            val label = stripInlineTagsAndDecode(m.groupValues[2])
            if (rawHref.isNotEmpty() && label.isNotEmpty()) {
                val decoded = decodeUrlPath(rawHref)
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
        val cleanHref = decodeUrlPath(rawHref)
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

    private fun decodeUrlPath(raw: String): String {
        return if (raw.contains('%')) {
            runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        } else {
            raw
        }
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
