package com.librilux.app.data.integrations

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import android.util.Xml
import com.librilux.app.BuildConfig
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * Lightweight, zero-dependency OPDS 1.2 (Atom XML) and OPDS 2.0 (JSON) client
 * built with Android's native [HttpURLConnection] and [XmlPullParser].
 * Tested for Calibre-Web, Komga, Kavita, and standard OPDS catalogs.
 */
object OpdsClient {

    private val json = Json { ignoreUnknownKeys = true }

    // Strictly in-memory cover bitmap cache for OPDS catalog browsing (max ~10 MB)
    private val remoteCoverCache = object : LruCache<String, Bitmap>(10 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.AllocationByteCountCompat() / 1024).coerceAtLeast(1)
    }

    private fun Bitmap.AllocationByteCountCompat(): Int = runCatching { allocationByteCount }.getOrDefault(byteCount)

    fun getCachedCoverBitmap(url: String): Bitmap? {
        if (url.isBlank()) return null
        synchronized(remoteCoverCache) {
            return remoteCoverCache.get(url)
        }
    }

    suspend fun fetchCoverBitmap(
        url: String,
        username: String = "",
        password: String = ""
    ): Bitmap? = withContext(Dispatchers.IO) {
        getCachedCoverBitmap(url)?.let { return@withContext it }
        runCatching {
            val bytes = fetchRawBytes(url, username, password, maxBytes = 4 * 1024 * 1024)
            if (bytes.isEmpty()) return@runCatching null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 360 || bounds.outHeight / sampleSize > 520) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            if (bmp != null) {
                synchronized(remoteCoverCache) {
                    remoteCoverCache.put(url, bmp)
                }
            }
            bmp
        }.getOrNull()
    }

    suspend fun fetchCoverBytes(
        url: String?,
        username: String = "",
        password: String = ""
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank()) return@withContext null
        runCatching {
            fetchRawBytes(url, username, password, maxBytes = 4 * 1024 * 1024).takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * Fetches and parses an OPDS 1.2 or OPDS 2.0 feed from [rawUrl].
     * Automatically handles Calibre-Web `/opds` suffix discovery if the user entered the base web URL.
     */
    suspend fun fetchFeed(
        rawUrl: String,
        username: String = "",
        password: String = ""
    ): Result<OpdsFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedUrl = normalizeInitialServerUrl(rawUrl)
            val (finalUrl, contentType, bodyBytes) = executeGetWithRedirects(normalizedUrl, username, password)
            val bodyPreview = String(bodyBytes, 0, minOf(bodyBytes.size, 512), Charsets.UTF_8).trimStart()

            // If user entered http://calibre-host:8083 without /opds and received an HTML login/home page,
            // automatically try appending /opds
            if ((contentType.contains("text/html", ignoreCase = true) ||
                    bodyPreview.startsWith("<!DOCTYPE html", ignoreCase = true) ||
                    bodyPreview.startsWith("<html", ignoreCase = true)) &&
                !finalUrl.trimEnd('/').endsWith("/opds", ignoreCase = true)
            ) {
                val fallbackOpdsUrl = finalUrl.trimEnd('/') + "/opds"
                val (retryUrl, retryType, retryBytes) = executeGetWithRedirects(fallbackOpdsUrl, username, password)
                return@runCatching parseFeedPayload(retryUrl, retryType, retryBytes, username, password)
            }

            parseFeedPayload(finalUrl, contentType, bodyBytes, username, password)
        }
    }

    /**
     * Executes an OPDS search query against [searchTemplateOrFeedUrl].
     * Supports OpenSearch `{searchTerms}` templates as well as Calibre-Web `/opds/search?query=` conventions.
     */
    suspend fun searchFeed(
        baseFeedUrl: String,
        searchTemplateUrl: String?,
        openSearchDescriptionUrl: String?,
        query: String,
        username: String = "",
        password: String = ""
    ): Result<OpdsFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedQuery = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")

            var resolvedTemplate = searchTemplateUrl
            if (resolvedTemplate.isNullOrBlank() && !openSearchDescriptionUrl.isNullOrBlank()) {
                resolvedTemplate = runCatching {
                    fetchOpenSearchTemplate(openSearchDescriptionUrl, username, password)
                }.getOrNull()
            }

            val targetSearchUrl = when {
                !resolvedTemplate.isNullOrBlank() && resolvedTemplate.contains("{searchTerms}") -> {
                    resolvedTemplate.replace("{searchTerms}", encodedQuery)
                        .replace("{searchTerms?}", encodedQuery)
                }
                !resolvedTemplate.isNullOrBlank() -> {
                    if (resolvedTemplate.contains("?")) "$resolvedTemplate&query=$encodedQuery"
                    else "${resolvedTemplate.trimEnd('/')}/$encodedQuery"
                }
                else -> {
                    // Calibre-Web & standard OPDS fallback: <opdsRoot>/search?query=... or /opds/search/...
                    val baseRoot = if (baseFeedUrl.contains("/opds")) {
                        baseFeedUrl.substringBefore("/opds") + "/opds"
                    } else {
                        baseFeedUrl.trimEnd('/')
                    }
                    "$baseRoot/search?query=$encodedQuery"
                }
            }

            val firstTry = runCatching { fetchFeed(targetSearchUrl, username, password).getOrThrow() }
            if (firstTry.isSuccess) return@runCatching firstTry.getOrThrow()

            // Secondary Calibre-Web path-based search fallback: /opds/search/<query>
            val baseRoot = if (baseFeedUrl.contains("/opds")) {
                baseFeedUrl.substringBefore("/opds") + "/opds"
            } else {
                baseFeedUrl.trimEnd('/')
            }
            fetchFeed("$baseRoot/search/$encodedQuery", username, password).getOrThrow()
        }
    }

    /**
     * Opens a streaming connection to an acquisition link and invokes [consumer] with the [InputStream].
     */
    suspend fun <T> openAcquisitionStream(
        acquisitionUrl: String,
        username: String = "",
        password: String = "",
        consumer: suspend (InputStream) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnectionWithRedirects(acquisitionUrl, username, password)
            try {
                conn.inputStream.use { stream ->
                    consumer(stream)
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun parseFeedPayload(
        feedUrl: String,
        contentType: String,
        bytes: ByteArray,
        username: String,
        password: String
    ): OpdsFeedPage {
        val textStart = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart()
        val isJson = contentType.contains("json", ignoreCase = true) ||
            textStart.startsWith("{")

        return if (isJson) {
            parseOpds2JsonFeed(feedUrl, String(bytes, Charsets.UTF_8))
        } else {
            val page = parseOpds1AtomXmlFeed(feedUrl, bytes)
            // If an OpenSearch description document link was found without a direct template, resolve it eagerly
            if (page.searchTemplateUrl == null && !page.openSearchDescriptionUrl.isNullOrBlank()) {
                val resolved = runCatching {
                    fetchOpenSearchTemplate(page.openSearchDescriptionUrl, username, password)
                }.getOrNull()
                if (!resolved.isNullOrBlank()) {
                    return page.copy(searchTemplateUrl = resolved)
                }
            }
            page
        }
    }

    private fun fetchOpenSearchTemplate(
        osdUrl: String,
        username: String,
        password: String
    ): String? {
        val (finalOsdUrl, _, bytes) = executeGetWithRedirects(osdUrl, username, password)
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), null)

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name.substringAfterLast(':').lowercase()
                if (tag == "url") {
                    val template = parser.getAttributeValue(null, "template")
                    val type = parser.getAttributeValue(null, "type") ?: ""
                    if (!template.isNullOrBlank() &&
                        (type.contains("atom", ignoreCase = true) ||
                            type.contains("opds", ignoreCase = true) ||
                            type.isEmpty())
                    ) {
                        return resolveRelativeUrl(finalOsdUrl, template)
                    }
                }
            }
            event = parser.next()
        }
        return null
    }

    /**
     * Parses an OPDS 1.2 Atom XML feed (`<feed>` and `<entry>` elements).
     */
    internal fun parseOpds1AtomXmlFeed(
        feedUrl: String,
        xmlBytes: ByteArray
    ): OpdsFeedPage {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), null)

        var feedTitle = "OPDS Catalog"
        var nextPageUrl: String? = null
        var searchTemplateUrl: String? = null
        var openSearchDescriptionUrl: String? = null

        val navigationItems = mutableListOf<OpdsNavigationItem>()
        val publications = mutableListOf<OpdsPublicationItem>()

        var inEntry = false
        var inAuthor = false
        var entryId = ""
        var entryTitle = ""
        var entryAuthors = mutableListOf<String>()
        var entrySummary: String? = null
        var entryContent: String? = null
        var entrySeriesName: String? = null
        var entrySeriesIndex: Double? = null
        var entryIssuedDate: String? = null
        var entryCoverUrl: String? = null
        var entryThumbUrl: String? = null
        var entrySubsectionUrl: String? = null
        var entryAcquisitions = mutableListOf<OpdsAcquisitionLink>()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val rawName = parser.name ?: ""
                    val localName = rawName.substringAfterLast(':').lowercase()

                    if (!inEntry) {
                        when (localName) {
                            "title" -> {
                                val text = safeNextText(parser).trim()
                                if (text.isNotEmpty()) feedTitle = text
                            }
                            "link" -> {
                                val rel = (parser.getAttributeValue(null, "rel") ?: "").lowercase()
                                val type = (parser.getAttributeValue(null, "type") ?: "").lowercase()
                                val href = parser.getAttributeValue(null, "href") ?: ""
                                if (href.isNotBlank()) {
                                    val resolved = resolveRelativeUrl(feedUrl, href)
                                    when {
                                        rel == "next" -> nextPageUrl = resolved
                                        rel == "search" && href.contains("{searchTerms") -> {
                                            searchTemplateUrl = resolved
                                        }
                                        rel == "search" && type.contains("opensearchdescription") -> {
                                            openSearchDescriptionUrl = resolved
                                        }
                                        rel == "search" && searchTemplateUrl == null -> {
                                            searchTemplateUrl = resolved
                                        }
                                    }
                                }
                            }
                            "entry" -> {
                                inEntry = true
                                inAuthor = false
                                entryId = ""
                                entryTitle = ""
                                entryAuthors = mutableListOf()
                                entrySummary = null
                                entryContent = null
                                entrySeriesName = null
                                entrySeriesIndex = null
                                entryIssuedDate = null
                                entryCoverUrl = null
                                entryThumbUrl = null
                                entrySubsectionUrl = null
                                entryAcquisitions = mutableListOf()
                            }
                        }
                    } else {
                        when (localName) {
                            "id" -> entryId = safeNextText(parser).trim()
                            "title" -> {
                                if (!inAuthor) {
                                    entryTitle = safeNextText(parser).trim()
                                }
                            }
                            "author", "creator" -> {
                                if (rawName.startsWith("dc:", ignoreCase = true) || localName == "creator") {
                                    val creator = safeNextText(parser).trim()
                                    if (creator.isNotEmpty()) entryAuthors.add(creator)
                                } else {
                                    inAuthor = true
                                }
                            }
                            "name" -> {
                                if (inAuthor) {
                                    val authorName = safeNextText(parser).trim()
                                    if (authorName.isNotEmpty()) entryAuthors.add(authorName)
                                }
                            }
                            "summary" -> entrySummary = stripHtmlTags(safeNextText(parser)).trim()
                            "content" -> entryContent = stripHtmlTags(safeNextText(parser)).trim()
                            "issued", "published", "date" -> {
                                val dateRaw = safeNextText(parser).trim()
                                if (dateRaw.length >= 4 && entryIssuedDate == null) {
                                    entryIssuedDate = dateRaw.take(10)
                                }
                            }
                            "series" -> {
                                val nameAttr = parser.getAttributeValue(null, "name")
                                    ?: parser.getAttributeValue(null, "title")
                                val posAttr = parser.getAttributeValue(null, "position")
                                    ?: parser.getAttributeValue(null, "index")
                                val textVal = safeNextText(parser).trim()
                                val sName = nameAttr?.takeIf { it.isNotBlank() } ?: textVal.takeIf { it.isNotBlank() }
                                if (sName != null) entrySeriesName = sName
                                posAttr?.toDoubleOrNull()?.let { entrySeriesIndex = it }
                            }
                            "series_index" -> {
                                safeNextText(parser).trim().toDoubleOrNull()?.let {
                                    entrySeriesIndex = it
                                }
                            }
                            "link" -> {
                                val rel = (parser.getAttributeValue(null, "rel") ?: "").lowercase()
                                val type = (parser.getAttributeValue(null, "type") ?: "").lowercase()
                                val href = parser.getAttributeValue(null, "href") ?: ""
                                val titleAttr = parser.getAttributeValue(null, "title")

                                if (href.isNotBlank()) {
                                    val resolved = resolveRelativeUrl(feedUrl, href)

                                    // 1. Check if it's a cover or thumbnail image
                                    if (rel.contains("opds-spec.org/image/thumbnail") ||
                                        rel.contains("thumbnail") ||
                                        rel == "x-stanza-cover-image-thumbnail"
                                    ) {
                                        entryThumbUrl = resolved
                                    } else if (rel.contains("opds-spec.org/image") ||
                                        rel.contains("opds-spec.org/cover") ||
                                        rel == "x-stanza-cover-image" ||
                                        (type.startsWith("image/") && !rel.contains("acquisition"))
                                    ) {
                                        entryCoverUrl = resolved
                                    }

                                    // 2. Check if it's an acquisition link (downloadable ebook format)
                                    val detectedFormat = detectBookFormat(type, href, titleAttr)
                                    val isAcquisition = rel.contains("opds-spec.org/acquisition") ||
                                        rel == "enclosure" ||
                                        (detectedFormat != null && !type.contains("profile=opds-catalog") && !type.contains("atom+xml"))

                                    if (isAcquisition && detectedFormat != null) {
                                        if (entryAcquisitions.none { it.format == detectedFormat && it.href == resolved }) {
                                            entryAcquisitions.add(
                                                OpdsAcquisitionLink(
                                                    href = resolved,
                                                    mimeType = type,
                                                    format = detectedFormat,
                                                    label = detectedFormat.badgeLabel
                                                )
                                            )
                                        }
                                    } else if (type.contains("atom+xml") ||
                                        type.contains("opds+json") ||
                                        rel == "subsection" ||
                                        rel == "alternate" ||
                                        rel.contains("acquisition") ||
                                        rel.isEmpty()
                                    ) {
                                        if (entrySubsectionUrl == null && !type.startsWith("image/")) {
                                            entrySubsectionUrl = resolved
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val localName = (parser.name ?: "").substringAfterLast(':').lowercase()
                    if (localName == "author") {
                        inAuthor = false
                    } else if (localName == "entry" && inEntry) {
                        inEntry = false
                        val cleanTitle = entryTitle.ifBlank { "Untitled" }
                        val desc = entrySummary?.takeIf { it.isNotBlank() } ?: entryContent?.takeIf { it.isNotBlank() }

                        if (entryAcquisitions.isNotEmpty() || entryAuthors.isNotEmpty() || entryCoverUrl != null || entryThumbUrl != null) {
                            val heuristic = if (entrySeriesName.isNullOrBlank()) {
                                SeriesHeuristics.extractFromTitle(cleanTitle)
                            } else null

                            publications.add(
                                OpdsPublicationItem(
                                    id = entryId.ifBlank { cleanTitle },
                                    title = cleanTitle,
                                    author = entryAuthors.joinToString(", ").ifBlank { "Unknown Author" },
                                    summary = desc,
                                    seriesName = entrySeriesName ?: heuristic?.seriesName,
                                    seriesIndex = entrySeriesIndex ?: heuristic?.seriesIndex,
                                    releaseDate = entryIssuedDate,
                                    coverUrl = entryCoverUrl ?: entryThumbUrl,
                                    acquisitions = entryAcquisitions,
                                    subsectionHref = entrySubsectionUrl
                                )
                            )
                        } else if (entrySubsectionUrl != null) {
                            navigationItems.add(
                                OpdsNavigationItem(
                                    id = entryId.ifBlank { entrySubsectionUrl!! },
                                    title = cleanTitle,
                                    subtitle = desc,
                                    href = entrySubsectionUrl!!
                                )
                            )
                        }
                    }
                }
            }
            event = parser.next()
        }

        return OpdsFeedPage(
            title = feedTitle,
            feedUrl = feedUrl,
            navigationItems = navigationItems,
            publications = publications,
            nextPageUrl = nextPageUrl,
            searchTemplateUrl = searchTemplateUrl,
            openSearchDescriptionUrl = openSearchDescriptionUrl
        )
    }

    /**
     * Parses an OPDS 2.0 JSON feed (`navigation`, `publications`, `groups`, `links`).
     */
    internal fun parseOpds2JsonFeed(
        feedUrl: String,
        rawJson: String
    ): OpdsFeedPage {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val feedTitle = root["metadata"]?.jsonObject?.get("title")?.jsonPrimitive?.content ?: "OPDS 2.0 Catalog"

        var nextPageUrl: String? = null
        var searchTemplateUrl: String? = null

        root["links"]?.jsonArray?.forEach { linkEl ->
            val obj = linkEl.jsonObject
            val rel = obj["rel"]?.jsonPrimitive?.content?.lowercase() ?: ""
            val href = obj["href"]?.jsonPrimitive?.content ?: ""
            if (href.isNotBlank()) {
                val resolved = resolveRelativeUrl(feedUrl, href)
                if (rel == "next") nextPageUrl = resolved
                if (rel == "search") searchTemplateUrl = resolved
            }
        }

        val navItems = mutableListOf<OpdsNavigationItem>()
        root["navigation"]?.jsonArray?.forEachIndexed { idx, navEl ->
            val obj = navEl.jsonObject
            val title = obj["title"]?.jsonPrimitive?.content ?: "Section ${idx + 1}"
            val href = obj["href"]?.jsonPrimitive?.content ?: return@forEachIndexed
            navItems.add(
                OpdsNavigationItem(
                    id = href,
                    title = title,
                    href = resolveRelativeUrl(feedUrl, href)
                )
            )
        }

        val publications = mutableListOf<OpdsPublicationItem>()
        fun parsePubObject(pubObj: JsonObject) {
            val meta = pubObj["metadata"]?.jsonObject
            val title = meta?.get("title")?.jsonPrimitive?.content ?: "Untitled"
            val author = extractOpds2Author(meta?.get("author"))
            val summary = meta?.get("description")?.jsonPrimitive?.content?.let { stripHtmlTags(it) }
            val published = meta?.get("published")?.jsonPrimitive?.content?.take(10)

            var coverUrl: String? = null
            pubObj["images"]?.jsonArray?.firstOrNull()?.jsonObject?.get("href")?.jsonPrimitive?.content?.let {
                coverUrl = resolveRelativeUrl(feedUrl, it)
            }

            val acquisitions = mutableListOf<OpdsAcquisitionLink>()
            pubObj["links"]?.jsonArray?.forEach { linkEl ->
                val lObj = linkEl.jsonObject
                val href = lObj["href"]?.jsonPrimitive?.content ?: return@forEach
                val type = lObj["type"]?.jsonPrimitive?.content ?: ""
                val format = detectBookFormat(type, href, null)
                if (format != null) {
                    acquisitions.add(
                        OpdsAcquisitionLink(
                            href = resolveRelativeUrl(feedUrl, href),
                            mimeType = type,
                            format = format
                        )
                    )
                }
            }

            val heuristic = SeriesHeuristics.extractFromTitle(title)
            publications.add(
                OpdsPublicationItem(
                    id = meta?.get("identifier")?.jsonPrimitive?.content ?: title,
                    title = title,
                    author = author,
                    summary = summary,
                    seriesName = heuristic.seriesName,
                    seriesIndex = heuristic.seriesIndex,
                    releaseDate = published,
                    coverUrl = coverUrl,
                    acquisitions = acquisitions
                )
            )
        }

        root["publications"]?.jsonArray?.forEach { parsePubObject(it.jsonObject) }
        root["groups"]?.jsonArray?.forEach { groupEl ->
            val gObj = groupEl.jsonObject
            gObj["publications"]?.jsonArray?.forEach { parsePubObject(it.jsonObject) }
            gObj["navigation"]?.jsonArray?.forEach { navEl ->
                val obj = navEl.jsonObject
                val title = obj["title"]?.jsonPrimitive?.content ?: "Category"
                val href = obj["href"]?.jsonPrimitive?.content ?: return@forEach
                navItems.add(
                    OpdsNavigationItem(
                        id = href,
                        title = title,
                        href = resolveRelativeUrl(feedUrl, href)
                    )
                )
            }
        }

        return OpdsFeedPage(
            title = feedTitle,
            feedUrl = feedUrl,
            navigationItems = navItems,
            publications = publications,
            nextPageUrl = nextPageUrl,
            searchTemplateUrl = searchTemplateUrl
        )
    }

    private fun extractOpds2Author(authorEl: JsonElement?): String {
        if (authorEl == null) return "Unknown Author"
        return runCatching {
            when (authorEl) {
                is JsonArray -> authorEl.mapNotNull { el ->
                    when (el) {
                        is JsonObject -> el["name"]?.jsonPrimitive?.content
                        else -> el.jsonPrimitive.content
                    }
                }.joinToString(", ")
                is JsonObject -> authorEl["name"]?.jsonPrimitive?.content ?: "Unknown Author"
                else -> authorEl.jsonPrimitive.content
            }
        }.getOrDefault("Unknown Author").ifBlank { "Unknown Author" }
    }

    private fun detectBookFormat(mimeType: String, href: String, titleAttr: String?): BookFormat? {
        val m = mimeType.lowercase()
        val cleanHref = href.substringBefore('?').lowercase()
        val t = (titleAttr ?: "").lowercase()
        return when {
            m.contains("application/epub+zip") || cleanHref.endsWith(".epub") || cleanHref.contains("/epub/") || t == "epub" -> BookFormat.EPUB
            m.contains("x-mobipocket-ebook") || cleanHref.endsWith(".mobi") || cleanHref.contains("/mobi/") || t == "mobi" -> BookFormat.MOBI
            m.contains("x-mobi8-ebook") || cleanHref.endsWith(".azw3") || cleanHref.contains("/azw3/") || t == "azw3" -> BookFormat.AZW3
            m.contains("vnd.amazon.ebook") || cleanHref.endsWith(".azw") || cleanHref.contains("/azw/") || t == "azw" -> BookFormat.AZW
            m.contains("application/pdf") || cleanHref.endsWith(".pdf") || cleanHref.contains("/pdf/") || t == "pdf" -> BookFormat.PDF
            m.contains("text/plain") || cleanHref.endsWith(".txt") || cleanHref.contains("/txt/") || t == "txt" -> BookFormat.TXT
            (m.contains("text/html") && !m.contains("opds")) || cleanHref.endsWith(".html") -> BookFormat.HTML
            else -> null
        }
    }

    fun normalizeInitialServerUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) error("Please enter an OPDS Catalog URL in Settings.")
        return if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "http://$trimmed"
        } else {
            trimmed
        }
    }

    internal fun resolveRelativeUrl(baseUrl: String, href: String): String {
        val cleanHref = href.trim()
        if (cleanHref.startsWith("http://", ignoreCase = true) ||
            cleanHref.startsWith("https://", ignoreCase = true)
        ) {
            return cleanHref
        }
        return runCatching {
            URI(baseUrl).resolve(cleanHref).toString()
        }.getOrElse {
            val baseOrigin = runCatching {
                val u = URL(baseUrl)
                val portPart = if (u.port > 0 && u.port != u.defaultPort) ":${u.port}" else ""
                "${u.protocol}://${u.host}$portPart"
            }.getOrDefault(baseUrl.trimEnd('/'))
            if (cleanHref.startsWith("/")) "$baseOrigin$cleanHref"
            else "${baseUrl.substringBeforeLast('/')}/$cleanHref"
        }
    }

    private fun executeGetWithRedirects(
        url: String,
        username: String,
        password: String
    ): Triple<String, String, ByteArray> {
        val conn = openConnectionWithRedirects(url, username, password)
        try {
            val finalUrl = conn.url.toString()
            val contentType = conn.contentType ?: ""
            val bytes = conn.inputStream.use { readBoundedStream(it, maxBytes = 10 * 1024 * 1024) }
            return Triple(finalUrl, contentType, bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchRawBytes(
        url: String,
        username: String,
        password: String,
        maxBytes: Int
    ): ByteArray {
        val conn = openConnectionWithRedirects(url, username, password)
        return try {
            conn.inputStream.use { readBoundedStream(it, maxBytes) }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionWithRedirects(
        initialUrl: String,
        username: String,
        password: String,
        maxRedirects: Int = 5
    ): HttpURLConnection {
        var currentUrl = initialUrl
        var redirects = 0

        while (redirects <= maxRedirects) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Librilux/${BuildConfig.VERSION_NAME} (Android; OPDS)")
                setRequestProperty(
                    "Accept",
                    "application/atom+xml, application/opds+json, application/xml, text/xml, */*;q=0.8"
                )
                if (username.isNotBlank() || password.isNotBlank()) {
                    val token = Base64.encodeToString(
                        "$username:$password".toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP
                    )
                    setRequestProperty("Authorization", "Basic $token")
                }
            }

            val status = conn.responseCode
            if (status in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("Redirect missing Location header.")
                currentUrl = resolveRelativeUrl(currentUrl, location)
                redirects++
                continue
            }

            if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
                conn.disconnect()
                error("Authentication required (HTTP 401). Check your OPDS username and password in Settings.")
            }
            if (status !in 200..299) {
                conn.disconnect()
                error("Server returned HTTP $status for $currentUrl")
            }

            return conn
        }
        error("Too many redirects while connecting to OPDS catalog.")
    }

    private fun readBoundedStream(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun safeNextText(parser: XmlPullParser): String {
        return runCatching { parser.nextText() }.getOrDefault("")
    }

    private fun stripHtmlTags(raw: String): String {
        return raw.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}

