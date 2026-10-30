package com.librilux.app.data.parser

import com.librilux.app.domain.model.ExtractedBookMetadata
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lightweight, zero-dependency native EPUB 2 & EPUB 3 metadata and cover extractor.
 * Reads `META-INF/container.xml`, parses the package `.opf` document, extracts Dublin Core
 * tags (`dc:title`, `dc:creator`, `dc:date`, `dc:description`), Calibre series metadata
 * (`calibre:series`, `calibre:series_index`), EPUB 3 `belongs-to-collection` properties,
 * spine length, and cover image bytes.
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
                    // Read XML/OPF/NCX files and potential image files up to 4MB
                    val lower = name.lowercase()
                    val isMetadataFile = lower.endsWith(".opf") ||
                        lower.endsWith("container.xml") ||
                        lower.endsWith("encryption.xml")
                    val isImageFile = lower.endsWith(".jpg") ||
                        lower.endsWith(".jpeg") ||
                        lower.endsWith(".png") ||
                        lower.endsWith(".webp")
                    if (isMetadataFile || isImageFile) {
                        val bytes = readBoundedBytes(zis, maxBytes = 4 * 1024 * 1024)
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

        // Locate OPF path via META-INF/container.xml or fallback to first .opf entry
        val containerBytes = entries.entries.firstOrNull {
            it.key.equals("META-INF/container.xml", ignoreCase = true)
        }?.value

        val opfPath = containerBytes?.let { extractOpfPathFromContainer(it) }
            ?: entries.keys.firstOrNull { it.lowercase().endsWith(".opf") }

        if (opfPath == null) {
            return ExtractedBookMetadata(
                title = fallbackTitle,
                author = fallbackAuthor,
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
            val rootfiles = doc.getElementsByTagName("rootfile")
            for (i in 0 until rootfiles.length) {
                val el = rootfiles.item(i) as? Element ?: continue
                val fullPath = el.getAttribute("full-path")
                if (fullPath.isNotBlank()) return@runCatching fullPath.replace('\\', '/')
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

            val title = firstElementText(doc.getElementsByTagName("*"), "title", "dc:title")
                ?.takeIf { it.isNotBlank() } ?: fallbackTitle

            val author = firstElementText(doc.getElementsByTagName("*"), "creator", "dc:creator")
                ?.takeIf { it.isNotBlank() } ?: fallbackAuthor

            val rawDate = firstElementText(doc.getElementsByTagName("*"), "date", "dc:date")
            val releaseDate = normalizeDate(rawDate)

            val description = firstElementText(doc.getElementsByTagName("*"), "description", "dc:description")

            var seriesName: String? = null
            var seriesIndex: Double? = null
            var coverMetaId: String? = null

            // Collect <meta> elements for Calibre and EPUB 3 collection metadata
            val metaNodes = doc.getElementsByTagName("meta")
            val collectionIdToName = mutableMapOf<String, String>()
            val collectionIdToPosition = mutableMapOf<String, Double>()

            for (i in 0 until metaNodes.length) {
                val meta = metaNodes.item(i) as? Element ?: continue
                val nameAttr = meta.getAttribute("name").lowercase()
                val contentAttr = meta.getAttribute("content").trim()
                val propertyAttr = meta.getAttribute("property").lowercase()
                val idAttr = meta.getAttribute("id")
                val refinesAttr = meta.getAttribute("refines").removePrefix("#")

                when {
                    nameAttr == "calibre:series" && contentAttr.isNotEmpty() -> {
                        seriesName = contentAttr
                    }
                    nameAttr == "calibre:series_index" && contentAttr.isNotEmpty() -> {
                        seriesIndex = contentAttr.toDoubleOrNull()
                    }
                    nameAttr == "cover" && contentAttr.isNotEmpty() -> {
                        coverMetaId = contentAttr
                    }
                    propertyAttr == "belongs-to-collection" && meta.textContent.isNotBlank() -> {
                        val colName = meta.textContent.trim()
                        if (seriesName == null) seriesName = colName
                        if (idAttr.isNotEmpty()) collectionIdToName[idAttr] = colName
                    }
                    propertyAttr == "group-position" && meta.textContent.isNotBlank() -> {
                        val pos = meta.textContent.trim().toDoubleOrNull()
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

            // Count spine itemrefs for totalLocations (chapters)
            val spineItems = doc.getElementsByTagName("itemref")
            val spineCount = spineItems.length.coerceAtLeast(1)

            // Locate cover href from <manifest>
            var coverHref: String? = null
            val itemNodes = doc.getElementsByTagName("item")
            for (i in 0 until itemNodes.length) {
                val item = itemNodes.item(i) as? Element ?: continue
                val id = item.getAttribute("id")
                val href = item.getAttribute("href")
                val properties = item.getAttribute("properties").lowercase()
                val mediaType = item.getAttribute("media-type").lowercase()

                if (properties.contains("cover-image") || (coverMetaId != null && id == coverMetaId)) {
                    coverHref = href
                    break
                }
                if (coverHref == null && mediaType.startsWith("image/") &&
                    (id.contains("cover", ignoreCase = true) || href.contains("cover", ignoreCase = true))
                ) {
                    coverHref = href
                }
            }

            val coverBytes = coverHref?.let { href ->
                val resolvedPath = if (opfDir.isEmpty()) href else "$opfDir/$href"
                zipEntries[resolvedPath]
                    ?: zipEntries.entries.firstOrNull {
                        it.key.equals(resolvedPath, ignoreCase = true) ||
                            it.key.endsWith("/$href", ignoreCase = true) ||
                            it.key.equals(href, ignoreCase = true)
                    }?.value
            }

            ExtractedBookMetadata(
                title = title,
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
            ExtractedBookMetadata(
                title = fallbackTitle,
                author = fallbackAuthor,
                isDrmProtected = isDrmProtected
            )
        }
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

