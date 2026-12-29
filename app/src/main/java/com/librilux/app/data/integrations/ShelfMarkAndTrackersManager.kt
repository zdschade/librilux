package com.librilux.app.data.integrations

import android.content.Context
import android.net.Uri
import com.librilux.app.BuildConfig
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.entity.ArchivedProgressEntity
import com.librilux.app.data.local.entity.BookShelfCrossRef
import com.librilux.app.data.local.entity.ShelfEntity
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Handles Stage 4 integrations for:
 * 1. **ShelfMark** book requests (`POST` to configured ShelfMark endpoint + request history tracking).
 * 2. **StoryGraph & Goodreads** CSV import/export, fuzzy title+author matching, and per-book rating/status sync.
 */
class ShelfMarkAndTrackersManager(
    private val context: Context,
    private val database: LibriluxDatabase = LibriluxDatabase.getInstance(context),
    private val preferences: AppPreferences = AppPreferences(context)
) {
    private val bookDao = database.bookDao()
    private val shelfDao = database.shelfDao()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val historyPrefs =
        context.applicationContext.getSharedPreferences(PREFS_INTEGRATIONS_HISTORY, Context.MODE_PRIVATE)

    // =========================================================================
    // 1. SHELFMARK BOOK REQUEST INTEGRATION
    // =========================================================================

    fun loadShelfMarkRequestHistory(): List<ShelfMarkRequestItem> {
        val raw = historyPrefs.getString(KEY_SHELFMARK_HISTORY_JSON, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<ShelfMarkRequestItem>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun saveShelfMarkRequestHistory(items: List<ShelfMarkRequestItem>) {
        val trimmed = items.take(50)
        historyPrefs.edit()
            .putString(KEY_SHELFMARK_HISTORY_JSON, json.encodeToString(trimmed))
            .apply()
    }

    /**
     * Submits a book request to the configured ShelfMark server.
     * Supports:
     * 1. Native ShelfMark (`calibrain/shelfmark`) `GET /api/search?query=...` + `GET /api/download?id=...`
     * 2. Custom JSON `POST` webhook/request endpoints (`/api/requests`, `/api/v1/requests`, `/api/request`)
     * 3. Reachable ShelfMark Web UI fallback (avoids failing with HTTP 405 when root `/` only accepts `GET`).
     */
    suspend fun submitShelfMarkRequest(
        title: String,
        author: String,
        isbnOrId: String,
        preferredFormat: String,
        notes: String
    ): Result<ShelfMarkRequestItem> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanTitle = title.trim()
            val cleanAuthor = author.trim()
            val cleanIsbn = isbnOrId.trim()
            if (cleanTitle.isEmpty()) error("Book title is required.")

            val baseServerUrl = preferences.shelfMarkUrl.value.trim()
            val apiKey = preferences.shelfMarkApiKey.value.trim()
            if (baseServerUrl.isEmpty()) {
                error("Please configure your ShelfMark Server URL in Settings first.")
            }

            val normalizedBase = if (!baseServerUrl.startsWith("http://", true) &&
                !baseServerUrl.startsWith("https://", true)
            ) {
                "http://$baseServerUrl"
            } else {
                baseServerUrl
            }.trimEnd('/')

            // Strip accidental trailing /api/search or /api/requests if user pasted a full endpoint path
            val rootBase = normalizedBase
                .removeSuffix("/api/search")
                .removeSuffix("/api/requests")
                .removeSuffix("/api/request")
                .trimEnd('/')

            var succeeded = false
            var responseStatusLabel = "Requested"
            var lastStatusOrError = ""

            // Step 1: If the user supplied an explicit ShelfMark Book ID / MD5 or we can search via GET /api/search
            val searchTerm = buildString {
                if (cleanIsbn.isNotEmpty()) {
                    append(cleanIsbn)
                } else {
                    append(cleanTitle)
                    if (cleanAuthor.isNotEmpty()) {
                        append(" ")
                        append(cleanAuthor)
                    }
                }
            }
            val encodedQuery = URLEncoder.encode(searchTerm, "UTF-8")
            val searchEndpoints = listOf(
                "$rootBase/api/search?query=$encodedQuery&format=${preferredFormat.lowercase(Locale.ROOT)}",
                "$rootBase/api/search?query=$encodedQuery",
                "$rootBase/api/search?q=$encodedQuery"
            )

            for (searchUrl in searchEndpoints) {
                val searchAttempt = runCatching {
                    val conn = openShelfMarkConnection(searchUrl, "GET", apiKey)
                    try {
                        val code = conn.responseCode
                        if (code in 200..299) {
                            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            val matchedBookId = extractFirstBookIdFromSearchJson(body, preferredFormat)
                            if (!matchedBookId.isNullOrBlank()) {
                                val encodedId = URLEncoder.encode(matchedBookId, "UTF-8")
                                val dlUrl = "$rootBase/api/download?id=$encodedId"
                                val dlConn = openShelfMarkConnection(dlUrl, "GET", apiKey)
                                try {
                                    val dlCode = dlConn.responseCode
                                    if (dlCode in 200..299) {
                                        succeeded = true
                                        responseStatusLabel = "Queued Download"
                                    } else {
                                        // Try POST /api/download if GET returned 405
                                        if (dlCode == 405) {
                                            val dlPostConn = openShelfMarkConnection(dlUrl, "POST", apiKey)
                                            try {
                                                if (dlPostConn.responseCode in 200..299) {
                                                    succeeded = true
                                                    responseStatusLabel = "Queued Download"
                                                }
                                            } finally {
                                                dlPostConn.disconnect()
                                            }
                                        }
                                    }
                                } finally {
                                    dlConn.disconnect()
                                }
                            }
                            if (!succeeded && body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) {
                                succeeded = true
                                responseStatusLabel = "Searched (No exact match)"
                            }
                        } else {
                            lastStatusOrError = "HTTP $code"
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                if (succeeded) break
                if (searchAttempt.isFailure) {
                    lastStatusOrError = searchAttempt.exceptionOrNull()?.message ?: "Connection failed"
                }
            }

            // Step 2: Try POST request endpoints (for custom webhooks, Readarr/Jellyseerr bridges, or custom /api/requests)
            if (!succeeded) {
                val postEndpoints = if (normalizedBase != rootBase) {
                    listOf(normalizedBase)
                } else {
                    listOf(
                        "$rootBase/api/requests",
                        "$rootBase/api/v1/requests",
                        "$rootBase/api/request"
                    )
                }

                val payloadJson = buildJsonObject {
                    put("title", cleanTitle)
                    put("author", cleanAuthor)
                    put("isbn", cleanIsbn)
                    put("query", searchTerm)
                    put("format", preferredFormat)
                    put("notes", notes.trim())
                    put("source", "Librilux")
                    put("requestedAt", System.currentTimeMillis())
                }.toString()

                for (endpoint in postEndpoints) {
                    val attempt = runCatching {
                        val conn = openShelfMarkConnection(endpoint, "POST", apiKey).apply {
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        }
                        try {
                            conn.outputStream.use { out ->
                                out.write(payloadJson.toByteArray(Charsets.UTF_8))
                                out.flush()
                            }
                            val code = conn.responseCode
                            if (code in 200..299) {
                                succeeded = true
                                responseStatusLabel = "Submitted (HTTP $code)"
                            } else {
                                lastStatusOrError = "HTTP $code"
                            }
                        } finally {
                            conn.disconnect()
                        }
                    }
                    if (succeeded) break
                    if (attempt.isFailure) {
                        lastStatusOrError = attempt.exceptionOrNull()?.message ?: "Connection failed"
                    }
                }
            }

            // Step 3: Verify if the ShelfMark Web UI root (`GET <rootBase>`) is reachable (e.g. Web UI mode / login required).
            // Never fail with HTTP 405 when the server is online and serves the ShelfMark Web UI on GET!
            if (!succeeded) {
                runCatching {
                    val webConn = openShelfMarkConnection("$rootBase/?query=$encodedQuery", "GET", apiKey)
                    try {
                        val code = webConn.responseCode
                        if (code in 200..399 || code == 401 || code == 403) {
                            succeeded = true
                            responseStatusLabel = if (code == 401 || code == 403) {
                                "Saved (Auth in Web UI)"
                            } else {
                                "Saved (Open in Web UI)"
                            }
                        } else {
                            lastStatusOrError = "HTTP $code"
                        }
                    } finally {
                        webConn.disconnect()
                    }
                }
            }

            if (!succeeded) {
                error("Could not reach ShelfMark server ($lastStatusOrError). Verify your ShelfMark URL (default port 8084) in Settings.")
            }

            val created = ShelfMarkRequestItem(
                id = UUID.randomUUID().toString(),
                title = cleanTitle,
                author = cleanAuthor.ifEmpty { "Unknown Author" },
                isbnOrId = cleanIsbn,
                preferredFormat = preferredFormat,
                notes = notes.trim(),
                requestedAt = System.currentTimeMillis(),
                status = responseStatusLabel
            )

            val updatedHistory = listOf(created) + loadShelfMarkRequestHistory()
            saveShelfMarkRequestHistory(updatedHistory)
            created
        }
    }

    private fun openShelfMarkConnection(
        url: String,
        method: String,
        apiKeyOrCredentials: String
    ): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json, text/html, */*")
            setRequestProperty("User-Agent", "Librilux/${BuildConfig.VERSION_NAME} (Android; ShelfMark)")
            if (apiKeyOrCredentials.isNotEmpty()) {
                if (apiKeyOrCredentials.contains(':')) {
                    val encodedBasic = Base64.encodeToString(
                        apiKeyOrCredentials.toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP
                    )
                    setRequestProperty("Authorization", "Basic $encodedBasic")
                } else {
                    setRequestProperty("Authorization", "Bearer $apiKeyOrCredentials")
                    setRequestProperty("X-Api-Key", apiKeyOrCredentials)
                }
            }
        }
    }

    private fun extractFirstBookIdFromSearchJson(
        rawJson: String,
        preferredFormat: String
    ): String? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) return null
        return runCatching {
            val element: JsonElement = json.parseToJsonElement(trimmed)
            val array: JsonArray? = when (element) {
                is JsonArray -> element
                is JsonObject -> {
                    (element["results"] as? JsonArray)
                        ?: (element["books"] as? JsonArray)
                        ?: (element["data"] as? JsonArray)
                        ?: (element["items"] as? JsonArray)
                }
                else -> null
            }
            if (array == null || array.isEmpty()) return@runCatching null

            val objects = array.mapNotNull { it as? JsonObject }
            val preferred = objects.firstOrNull { obj ->
                val fmt = (obj["format"] ?: obj["ext"] ?: obj["extension"])
                    ?.jsonPrimitive?.content.orEmpty()
                fmt.equals(preferredFormat, ignoreCase = true)
            } ?: objects.firstOrNull()

            preferred?.let { obj ->
                (obj["id"] ?: obj["book_id"] ?: obj["md5"] ?: obj["hash"])
                    ?.jsonPrimitive?.content
            }
        }.getOrNull()
    }

    fun deleteShelfMarkHistoryItem(id: String) {
        val updated = loadShelfMarkRequestHistory().filterNot { it.id == id }
        saveShelfMarkRequestHistory(updated)
    }

    fun restoreShelfMarkRequestHistory(
        incoming: List<ShelfMarkRequestItem>,
        overwrite: Boolean
    ) {
        if (overwrite) {
            saveShelfMarkRequestHistory(incoming.sortedByDescending { it.requestedAt })
        } else {
            val existing = loadShelfMarkRequestHistory()
            val byId = LinkedHashMap<String, ShelfMarkRequestItem>()
            for (item in (existing + incoming).sortedByDescending { it.requestedAt }) {
                byId.putIfAbsent(item.id, item)
            }
            saveShelfMarkRequestHistory(byId.values.toList())
        }
    }

    // =========================================================================
    // 2. STORYGRAPH & GOODREADS CSV IMPORT & EXPORT + BOOK METADATA SYNC
    // =========================================================================

    fun parseBookTrackerMetadata(externalIdsJson: String?): BookTrackerMetadata {
        if (externalIdsJson.isNullOrBlank()) return BookTrackerMetadata()
        return runCatching {
            json.decodeFromString<BookTrackerMetadata>(externalIdsJson)
        }.getOrDefault(BookTrackerMetadata())
    }

    suspend fun updateBookTrackerMetadata(
        bookId: Long,
        status: TrackerReadingStatus?,
        starRating: Float?,
        reviewText: String?
    ) = withContext(Dispatchers.IO) {
        val bws = bookDao.getBookWithShelvesById(bookId) ?: return@withContext
        val currentMeta = parseBookTrackerMetadata(bws.book.externalIdsJson)
        val updatedMeta = currentMeta.copy(
            readingStatus = status?.name ?: currentMeta.readingStatus,
            starRating = starRating ?: currentMeta.starRating,
            reviewText = reviewText?.trim()?.takeIf { it.isNotEmpty() } ?: currentMeta.reviewText,
            lastSyncedAt = System.currentTimeMillis()
        )
        val encodedMeta = json.encodeToString(updatedMeta)

        val shouldMarkFinished = status == TrackerReadingStatus.READ || bws.book.isFinished
        val newProgress = when {
            status == TrackerReadingStatus.READ -> 100f
            status == TrackerReadingStatus.TO_READ && bws.book.progressPercent >= 99.5f -> 0f
            else -> bws.book.progressPercent
        }

        bookDao.updateBook(
            bws.book.copy(
                externalIdsJson = encodedMeta,
                isFinished = shouldMarkFinished,
                progressPercent = newProgress,
                lastReadAt = bws.book.lastReadAt ?: System.currentTimeMillis()
            )
        )
    }

    /**
     * Imports a Goodreads or StoryGraph CSV export from [sourceUri], matching books in the
     * user's library by Title + Author, updating reading status, ratings, reviews, and shelves.
     */
    suspend fun importTrackerCsvFromUri(sourceUri: Uri): Result<TrackerCsvImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rawCsv = context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                stream.readBytes().toString(Charsets.UTF_8)
            } ?: error("Unable to read selected CSV file.")

            importTrackerCsvString(rawCsv)
        }
    }

    internal suspend fun importTrackerCsvString(rawCsv: String): TrackerCsvImportSummary {
        val rows = parseCsvRows(rawCsv)
        if (rows.size < 2) error("CSV file is empty or missing data rows.")

        val headers = rows.first().map { it.trim().removePrefix("\uFEFF") }
        val headerMap = headers.mapIndexed { idx, name -> name.lowercase(Locale.ROOT) to idx }.toMap()

        val isStoryGraph = headerMap.containsKey("read status") || headerMap.containsKey("isbn/uid")
        val isGoodreads = headerMap.containsKey("exclusive shelf") || headerMap.containsKey("book id")

        val providerName = when {
            isStoryGraph -> "StoryGraph"
            isGoodreads -> "Goodreads"
            else -> "Book Tracker CSV"
        }

        val titleCol = headerMap["title"] ?: error("CSV is missing a 'Title' column.")
        val authorCol = headerMap["author"] ?: headerMap["authors"] ?: -1
        val statusCol = headerMap["read status"] ?: headerMap["exclusive shelf"] ?: -1
        val ratingCol = headerMap["star rating"] ?: headerMap["my rating"] ?: -1
        val reviewCol = headerMap["review"] ?: headerMap["my review"] ?: -1
        val shelvesCol = headerMap["bookshelves"] ?: -1
        val isbnCol = headerMap["isbn13"] ?: headerMap["isbn"] ?: headerMap["isbn/uid"] ?: -1
        val goodreadsIdCol = headerMap["book id"] ?: -1

        val localBooks = bookDao.getAllBooksOnce()
        val existingShelves = shelfDao.getAllShelvesOnce().toMutableList()
        val shelfNameToId = existingShelves.associateBy(
            keySelector = { it.name.trim().lowercase(Locale.ROOT) },
            valueTransform = { it.id }
        ).toMutableMap()

        var matchedCount = 0
        var archivedCount = 0
        var shelvesCreated = 0
        var dataRowsParsed = 0

        for (row in rows.drop(1)) {
            val rawTitle = row.getOrNull(titleCol)?.trim() ?: continue
            if (rawTitle.isEmpty()) continue
            dataRowsParsed++

            val rawAuthor = if (authorCol >= 0) row.getOrNull(authorCol)?.trim() ?: "" else ""
            val rawStatus = if (statusCol >= 0) row.getOrNull(statusCol)?.trim() else null
            val rawRating = if (ratingCol >= 0) row.getOrNull(ratingCol)?.trim()?.toFloatOrNull() else null
            val rawReview = if (reviewCol >= 0) row.getOrNull(reviewCol)?.trim() else null
            val rawIsbn = if (isbnCol >= 0) cleanCsvIsbn(row.getOrNull(isbnCol)) else null
            val rawGrId = if (goodreadsIdCol >= 0) row.getOrNull(goodreadsIdCol)?.trim() else null
            val rawShelves = if (shelvesCol >= 0) row.getOrNull(shelvesCol)?.trim() ?: "" else ""

            val trackerStatus = TrackerReadingStatus.fromRawStatus(rawStatus)
            val validRating = rawRating?.takeIf { it > 0f }

            // Match local book by exact normalized Title+Author or series-stripped Title+Author
            val cleanBaseTitle = stripGoodreadsSeriesSuffix(rawTitle)
            val matchedBook = localBooks.firstOrNull { local ->
                val localBaseTitle = stripGoodreadsSeriesSuffix(local.title)
                val titleMatches = local.title.equals(rawTitle, ignoreCase = true) ||
                    localBaseTitle.equals(cleanBaseTitle, ignoreCase = true) ||
                    local.title.contains(cleanBaseTitle, ignoreCase = true)
                val authorMatches = rawAuthor.isBlank() ||
                    local.author.contains(rawAuthor, ignoreCase = true) ||
                    rawAuthor.contains(local.author, ignoreCase = true)
                titleMatches && authorMatches
            }

            if (matchedBook != null) {
                matchedCount++
                val existingMeta = parseBookTrackerMetadata(matchedBook.externalIdsJson)
                val mergedMeta = existingMeta.copy(
                    readingStatus = trackerStatus?.name ?: existingMeta.readingStatus,
                    starRating = validRating ?: existingMeta.starRating,
                    reviewText = rawReview?.takeIf { it.isNotBlank() } ?: existingMeta.reviewText,
                    isbn = rawIsbn?.takeIf { it.isNotBlank() } ?: existingMeta.isbn,
                    goodreadsBookId = rawGrId?.takeIf { it.isNotBlank() } ?: existingMeta.goodreadsBookId,
                    storyGraphUid = if (isStoryGraph) (rawIsbn ?: existingMeta.storyGraphUid) else existingMeta.storyGraphUid,
                    lastSyncedAt = System.currentTimeMillis()
                )

                val markFinished = trackerStatus == TrackerReadingStatus.READ || matchedBook.isFinished
                val updatedPct = if (trackerStatus == TrackerReadingStatus.READ) {
                    100f
                } else {
                    matchedBook.progressPercent
                }

                bookDao.updateBook(
                    matchedBook.copy(
                        externalIdsJson = json.encodeToString(mergedMeta),
                        isFinished = markFinished,
                        progressPercent = updatedPct
                    )
                )

                // Map custom shelves (excluding default exclusive shelves unless user wants them)
                val customShelfNames = rawShelves.split(",")
                    .map { it.trim() }
                    .filter {
                        it.isNotEmpty() &&
                            !it.equals("to-read", true) &&
                            !it.equals("currently-reading", true) &&
                            !it.equals("read", true)
                    }

                for (shelfLabel in customShelfNames) {
                    val prettyName = shelfLabel.replace("-", " ").trim()
                    val key = prettyName.lowercase(Locale.ROOT)
                    var shelfId = shelfNameToId[key]
                    if (shelfId == null) {
                        val newId = shelfDao.insertShelf(ShelfEntity(name = prettyName))
                        if (newId > 0) {
                            shelfId = newId
                            shelfNameToId[key] = newId
                            shelvesCreated++
                        }
                    }
                    if (shelfId != null && shelfId > 0) {
                        shelfDao.assignBookToShelf(
                            BookShelfCrossRef(bookId = matchedBook.id, shelfId = shelfId)
                        )
                    }
                }
            } else if (trackerStatus == TrackerReadingStatus.READ) {
                val heuristic = com.librilux.app.data.parser.SeriesHeuristics.extractFromTitle(rawTitle)
                val normKey = "${cleanBaseTitle.lowercase(Locale.ROOT)}|${rawAuthor.lowercase(Locale.ROOT)}"
                val syntheticHash = "tracker_${normKey.hashCode()}"
                bookDao.upsertArchivedProgress(
                    ArchivedProgressEntity(
                        fileHash = syntheticHash,
                        normalizedTitleAuthor = normKey,
                        title = cleanBaseTitle,
                        author = rawAuthor.ifBlank { "Unknown Author" },
                        seriesName = heuristic.seriesName,
                        seriesIndex = heuristic.seriesIndex,
                        progressPercent = 100f,
                        currentChapter = 0,
                        currentOffset = 0,
                        isFinished = true,
                        lastReadAt = System.currentTimeMillis()
                    )
                )
                archivedCount++
            }
        }

        return TrackerCsvImportSummary(
            providerName = providerName,
            totalRowsParsed = dataRowsParsed,
            matchedBooksUpdated = matchedCount,
            archivedBooksSaved = archivedCount,
            shelvesCreated = shelvesCreated
        )
    }

    /**
     * Exports the user's library and reading progress as a Goodreads-compatible or StoryGraph-compatible CSV file.
     */
    suspend fun exportTrackerCsvToUri(
        targetUri: Uri,
        forStoryGraph: Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val booksWithShelves = bookDao.getAllBooksWithShelvesOnce()
            val csvText = if (forStoryGraph) {
                buildStoryGraphCsv(booksWithShelves)
            } else {
                buildGoodreadsCsv(booksWithShelves)
            }

            context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                out.write(csvText.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open CSV output stream.")

            booksWithShelves.size
        }
    }

    internal fun buildGoodreadsCsv(booksWithShelves: List<com.librilux.app.data.local.entity.BookWithShelves>): String {
        val dateFormat = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("Book Id,Title,Author,ISBN,ISBN13,My Rating,Average Rating,Publisher,Binding,Number of Pages,Year Published,Original Publication Year,Date Read,Date Added,Bookshelves,Exclusive Shelf,My Review")

        for (bws in booksWithShelves) {
            val b = bws.book
            val meta = parseBookTrackerMetadata(b.externalIdsJson)
            val status = meta.readingStatus?.let { runCatching { TrackerReadingStatus.valueOf(it) }.getOrNull() }
                ?: when {
                    b.isFinished || b.progressPercent >= 99.5f -> TrackerReadingStatus.READ
                    b.progressPercent > 0f -> TrackerReadingStatus.CURRENTLY_READING
                    else -> TrackerReadingStatus.TO_READ
                }

            val ratingInt = (meta.starRating ?: 0f).toInt().coerceIn(0, 5)
            val dateAdded = dateFormat.format(Date(b.addedAt))
            val dateRead = if (status == TrackerReadingStatus.READ) {
                dateFormat.format(Date(b.lastReadAt ?: b.addedAt))
            } else ""
            val yearPub = b.releaseDate?.take(4) ?: ""
            val customShelves = bws.shelves.joinToString(", ") { it.name.lowercase(Locale.ROOT).replace(" ", "-") }

            val fields = listOf(
                meta.goodreadsBookId ?: "",
                b.title,
                b.author,
                meta.isbn ?: "",
                meta.isbn ?: "",
                ratingInt.toString(),
                "",
                "",
                "ebook",
                "",
                yearPub,
                yearPub,
                dateRead,
                dateAdded,
                customShelves,
                status.goodreadsExclusiveShelf,
                meta.reviewText ?: ""
            )
            sb.appendLine(fields.joinToString(",") { escapeCsvField(it) })
        }
        return sb.toString()
    }

    internal fun buildStoryGraphCsv(booksWithShelves: List<com.librilux.app.data.local.entity.BookWithShelves>): String {
        val dateFormat = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("Title,Authors,Contributors,ISBN/UID,Format,Read Status,Date Added,Last Date Read,Dates Read,Read Count,Star Rating,Review,Owned?")

        for (bws in booksWithShelves) {
            val b = bws.book
            val meta = parseBookTrackerMetadata(b.externalIdsJson)
            val status = meta.readingStatus?.let { runCatching { TrackerReadingStatus.valueOf(it) }.getOrNull() }
                ?: when {
                    b.isFinished || b.progressPercent >= 99.5f -> TrackerReadingStatus.READ
                    b.progressPercent > 0f -> TrackerReadingStatus.CURRENTLY_READING
                    else -> TrackerReadingStatus.TO_READ
                }

            val dateAdded = dateFormat.format(Date(b.addedAt))
            val lastRead = b.lastReadAt?.let { dateFormat.format(Date(it)) } ?: ""
            val readCount = if (status == TrackerReadingStatus.READ) "1" else "0"
            val ratingStr = meta.starRating?.let { "%.1f".format(Locale.US, it) } ?: ""

            val fields = listOf(
                b.title,
                b.author,
                "",
                meta.storyGraphUid ?: meta.isbn ?: "",
                "digital",
                status.storyGraphReadStatus,
                dateAdded,
                lastRead,
                lastRead,
                readCount,
                ratingStr,
                meta.reviewText ?: "",
                "Yes"
            )
            sb.appendLine(fields.joinToString(",") { escapeCsvField(it) })
        }
        return sb.toString()
    }

    private fun stripGoodreadsSeriesSuffix(title: String): String {
        return title.replace(Regex("""\s*\([^)]*#\d+[^)]*\)\s*$"""), "")
            .replace(Regex("""\s*\(Book\s+\d+[^)]*\)\s*$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun cleanCsvIsbn(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw.trim()
            .removePrefix("=\"")
            .removeSuffix("\"")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun escapeCsvField(value: String): String {
        if (value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')) {
            return "\"${value.replace("\"", "\"\"")}\""
        }
        return value
    }

    /**
     * RFC-4180 CSV parser handling quoted fields, escaped quotes (`""`), and multiline cells.
     */
    internal fun parseCsvRows(csvText: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val currentField = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = csvText.length

        while (i < len) {
            val c = csvText[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < len && csvText[i + 1] == '"') {
                            currentField.append('"')
                            i += 2
                            continue
                        } else {
                            inQuotes = false
                        }
                    } else {
                        currentField.append(c)
                    }
                }
                c == '"' -> {
                    inQuotes = true
                }
                c == ',' -> {
                    currentRow.add(currentField.toString())
                    currentField.setLength(0)
                }
                c == '\r' || c == '\n' -> {
                    if (c == '\r' && i + 1 < len && csvText[i + 1] == '\n') {
                        i++
                    }
                    currentRow.add(currentField.toString())
                    currentField.setLength(0)
                    if (currentRow.any { it.isNotBlank() }) {
                        rows.add(currentRow)
                    }
                    currentRow = mutableListOf()
                }
                else -> {
                    currentField.append(c)
                }
            }
            i++
        }

        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(currentField.toString())
            if (currentRow.any { it.isNotBlank() }) {
                rows.add(currentRow)
            }
        }
        return rows
    }

    companion object {
        private const val PREFS_INTEGRATIONS_HISTORY = "librilux_integrations_history"
        private const val KEY_SHELFMARK_HISTORY_JSON = "shelfmark_history_json"

        fun buildShelfMarkWebUrl(baseServerUrl: String, query: String = ""): String {
            val raw = baseServerUrl.trim()
            if (raw.isEmpty()) return ""
            val normalized = if (!raw.startsWith("http://", true) && !raw.startsWith("https://", true)) {
                "http://$raw"
            } else {
                raw
            }.trimEnd('/')
                .removeSuffix("/api/search")
                .removeSuffix("/api/requests")
                .removeSuffix("/api/request")
                .trimEnd('/')
            return if (query.isBlank()) {
                normalized
            } else {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                "$normalized/?query=$encoded"
            }
        }

        fun buildStoryGraphSearchUrl(title: String, author: String): String {
            val q = URLEncoder.encode("$title $author".trim(), "UTF-8")
            return "https://app.thestorygraph.com/browse?search_term=$q"
        }

        fun buildGoodreadsSearchUrl(title: String, author: String): String {
            val q = URLEncoder.encode("$title $author".trim(), "UTF-8")
            return "https://www.goodreads.com/search?q=$q"
        }

        fun defaultCsvExportFileName(forStoryGraph: Boolean): String {
            val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            return if (forStoryGraph) {
                "librilux_storygraph_export_$stamp.csv"
            } else {
                "librilux_goodreads_export_$stamp.csv"
            }
        }
    }
}

