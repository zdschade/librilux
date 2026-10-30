package com.librilux.app.data.parser

import com.librilux.app.domain.model.ExtractedBookMetadata
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lightweight, zero-dependency native EPUB 2 & EPUB 3 metadata and cover extractor.
 * Reads `META-INF/container.xml`, parses the package `.opf` document, extracts Dublin Core
 * tags (`dc:title`, `dc:creator`, `dc:date`, `dc:description`), Calibre series metadata
 * (`calibre:series`, `calibre:series_index`), EPUB 3 `belongs-to-collection` properties,
 * title-based series patterns via [SeriesHeuristics], and cover image bytes.
 */
object EpubMetadataParser {

    fun parse(
        inputStream: InputStream,
        fallbackTitle: String,
        fallbackAuthor: String = "Unknown Author"
    ): ExtractedBookMetadata {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/')
                    val lower = name.lowercase()
                    val isMetadataFile = lower.endsWith(".opf") ||
                        lower.endsWith("container.xml") ||
                        lower.endsWith("encryption.xml")
                    val isImageFile = lower.endsWith(".jpg") ||
                        lower.endsWith(".jpeg") ||
                        lower.endsWith(".png") ||
                        lower.endsWith(".webp")
                    if (isMetadataFile || isImageFile) {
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

        val containerBytes = entries.entries.firstOrNull {
            it.key.equals("META-INF/container.xml", ignoreCase = true)
        }?.value

        val opfPath = containerBytes?.let { extractOpfPathFromContainer(it) }
            ?: entries.keys.firstOrNull { it.lowercase().endsWith(".opf") }

        if (opfPath == null) {
            val titleSeries = SeriesHeuristics.extractFromTitle(fallbackTitle)
            return ExtractedBookMetadata(
                title = fallbackTitle,
                author = fallbackAuthor,
                seriesName = titleSeries.seriesName,
                seriesIndex = titleSeries.seriesIndex,
                isDrmProtected = hasDrm
            )
        }

        val opfBytes = entries[opfPath]
            ?: entries.entries.firstOrNull { it.key.equals(opfPath, ignoreCase = true) }?.value
            ?: return ExtractedBookMetadata(
                title = fallbackTitle,
                author = fallbackAuthor,
                isDrmProtected = hasDrm
            )

        val opfDir = opfPath.substringBeforeLast('/', "")
        return parseOpfBytes(
            opfBytes = opfBytes,
            opfDir = opfDir,
            zipEntries = entries,
            fallbackTitle = fallbackTitle,
            fallbackAuthor = fallbackAuthor,
            isDrmProtected = hasDrm
        )
    }

    internal fun extractOpfPathFromContainer(containerBytes: ByteArray): String? {
        return runCatching {
            val doc = parseXmlDocument(containerBytes)
            val allNodes = doc.getElementsByTagName("*")
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                if (matchesTag(el.tagName, "rootfile")) {
                    val fullPath = el.getAttribute("full-path")
                    if (fullPath.isNotBlank()) return@runCatching fullPath.replace('\\', '/')
                }
            }
            null
        }.getOrNull()
    }

    internal fun parseOpfBytes(
        opfBytes: ByteArray,
        opfDir: String,
        zipEntries: Map<String, ByteArray>,
        fallbackTitle: String,
        fallbackAuthor: String,
        isDrmProtected: Boolean = false
    ): ExtractedBookMetadata {
        return runCatching {
            val doc = parseXmlDocument(opfBytes)
            val allNodes = doc.getElementsByTagName("*")

            val rawTitle = firstElementText(allNodes, "title", "dc:title")
                ?.takeIf { it.isNotBlank() } ?: fallbackTitle

            val author = firstElementText(allNodes, "creator", "dc:creator")
                ?.takeIf { it.isNotBlank() } ?: fallbackAuthor

            val rawDate = firstElementText(allNodes, "date", "dc:date")
            val releaseDate = normalizeDate(rawDate)

            val description = firstElementText(allNodes, "description", "dc:description")

            var seriesName: String? = null
            var seriesIndex: Double? = null
            var coverMetaId: String? = null

            val collectionIdToName = mutableMapOf<String, String>()
            val collectionIdToPosition = mutableMapOf<String, Double>()

            // Scan all <meta> or <opf:meta> elements
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                if (!matchesTag(el.tagName, "meta")) continue

                val nameAttr = el.getAttribute("name").lowercase().trim()
                val contentAttr = el.getAttribute("content").trim()
                val propertyAttr = el.getAttribute("property").lowercase().trim()
                val idAttr = el.getAttribute("id").trim()
                val refinesAttr = el.getAttribute("refines").removePrefix("#").trim()

                when {
                    (nameAttr == "calibre:series" || nameAttr == "series") && contentAttr.isNotEmpty() -> {
                        seriesName = contentAttr
                    }
                    (nameAttr == "calibre:series_index" || nameAttr == "series_index") && contentAttr.isNotEmpty() -> {
                        seriesIndex = contentAttr.toDoubleOrNull()
                    }
                    nameAttr == "cover" && contentAttr.isNotEmpty() -> {
                        coverMetaId = contentAttr
                    }
                    propertyAttr == "belongs-to-collection" && el.textContent.isNotBlank() -> {
                        val colName = el.textContent.trim()
                        if (seriesName == null) seriesName = colName
                        if (idAttr.isNotEmpty()) collectionIdToName[idAttr] = colName
                    }
                    (propertyAttr == "group-position" || propertyAttr == "calibre:series_index") &&
                        el.textContent.isNotBlank() -> {
                        val pos = el.textContent.trim().toDoubleOrNull()
                        if (pos != null) {
                            if (seriesIndex == null) seriesIndex = pos
                            if (refinesAttr.isNotEmpty()) collectionIdToPosition[refinesAttr] = pos
                        }
                    }
                }
            }

            if (seriesName == null && collectionIdToName.isNotEmpty()) {
                val firstEntry = collectionIdToName.entries.first()
                seriesName = firstEntry.value
                seriesIndex = collectionIdToPosition[firstEntry.key] ?: seriesIndex
            }

            // Also parse series and book number from the title if not explicitly in <meta>
            val titleSeries = SeriesHeuristics.extractFromTitle(rawTitle)
            if (seriesName.isNullOrBlank() && !titleSeries.seriesName.isNullOrBlank()) {
                seriesName = titleSeries.seriesName
            }
            if (seriesIndex == null && titleSeries.seriesIndex != null) {
                seriesIndex = titleSeries.seriesIndex
            }
            if (seriesIndex == null && !seriesName.isNullOrBlank()) {
                seriesIndex = SeriesHeuristics.extractBookNumberOnly(rawTitle)
            }

            // Count spine itemrefs
            var spineCount = 0
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                if (matchesTag(el.tagName, "itemref")) spineCount++
            }
            spineCount = spineCount.coerceAtLeast(1)

            // Locate cover image from <manifest>
            var primaryCoverHref: String? = null
            var secondaryCoverHref: String? = null

            for (i in 0 until allNodes.length) {
                val item = allNodes.item(i) as? Element ?: continue
                if (!matchesTag(item.tagName, "item")) continue

                val id = item.getAttribute("id")
                val href = item.getAttribute("href")
                val properties = item.getAttribute("properties").lowercase()
                val mediaType = item.getAttribute("media-type").lowercase()
                val isImage = mediaType.startsWith("image/") ||
                    href.lowercase().let {
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp")
                    }

                if (!isImage) continue

                if (properties.contains("cover-image") ||
                    (coverMetaId != null && (id.equals(coverMetaId, ignoreCase = true) || href.equals(coverMetaId, ignoreCase = true)))
                ) {
                    primaryCoverHref = href
                    break
                }

                if (secondaryCoverHref == null &&
                    (id.contains("cover", ignoreCase = true) || href.contains("cover", ignoreCase = true))
                ) {
                    secondaryCoverHref = href
                }
            }

            val chosenHref = primaryCoverHref ?: secondaryCoverHref ?: coverMetaId
            var coverBytes: ByteArray? = chosenHref?.let { resolveEntryBytes(it, opfDir, zipEntries) }

            // Fallback: if coverHref was not found or pointed to an HTML wrapper, look for any image entry with "cover" in its path
            if (coverBytes == null) {
                coverBytes = zipEntries.entries.firstOrNull { (path, _) ->
                    val lower = path.lowercase()
                    val isImg = lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
                    isImg && lower.contains("cover")
                }?.value
            }

            ExtractedBookMetadata(
                title = rawTitle,
                author = author,
                seriesName = seriesName,
                seriesIndex = seriesIndex,
                releaseDate = releaseDate,
                description = description,
                coverBytes = coverBytes,
                totalLocations = spineCount,
                isDrmProtected = isDrmProtected
            )
        }.getOrElse {
            val titleSeries = SeriesHeuristics.extractFromTitle(fallbackTitle)
            ExtractedBookMetadata(
                title = fallbackTitle,
                author = fallbackAuthor,
                seriesName = titleSeries.seriesName,
                seriesIndex = titleSeries.seriesIndex,
                isDrmProtected = isDrmProtected
            )
        }
    }

    private fun resolveEntryBytes(
        rawHref: String,
        opfDir: String,
        zipEntries: Map<String, ByteArray>
    ): ByteArray? {
        val decodedHref = runCatching { URLDecoder.decode(rawHref, "UTF-8") }.getOrDefault(rawHref)
            .substringBefore('#')
            .replace('\\', '/')
            .trimStart('/')

        val combined = if (opfDir.isEmpty()) decodedHref else "$opfDir/$decodedHref"
        val normalized = normalizeRelativePath(combined)

        return zipEntries[normalized]
            ?: zipEntries[combined]
            ?: zipEntries[decodedHref]
            ?: zipEntries.entries.firstOrNull { (k, _) ->
                k.equals(normalized, ignoreCase = true) ||
                    k.equals(decodedHref, ignoreCase = true) ||
                    k.endsWith("/$decodedHref", ignoreCase = true)
            }?.value
    }

    private fun normalizeRelativePath(path: String): String {
        val parts = mutableListOf<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(segment)
            }
        }
        return parts.joinToString("/")
    }

    private fun matchesTag(actualTagName: String, expectedLocalName: String): Boolean {
        val lower = actualTagName.lowercase()
        return lower == expectedLocalName || lower.endsWith(":$expectedLocalName")
    }

    private fun parseXmlDocument(bytes: ByteArray) =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
        }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun firstElementText(nodes: NodeList, vararg tagSuffixes: String): String? {
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val tagName = el.tagName.lowercase()
            if (tagSuffixes.any { suffix -> tagName == suffix || tagName.endsWith(":$suffix") }) {
                val text = el.textContent?.trim()
                if (!text.isNullOrEmpty()) return text
            }
        }
        return null
    }

    internal fun normalizeDate(rawDate: String?): String? {
        if (rawDate.isNullOrBlank()) return null
        val trimmed = rawDate.trim()
        val isoMatch = Regex("""(\d{4}-\d{2}-\d{2})""").find(trimmed)
        if (isoMatch != null) return isoMatch.groupValues[1]
        val yearMatch = Regex("""(\d{4})""").find(trimmed)
        return yearMatch?.groupValues?.get(1)
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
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
