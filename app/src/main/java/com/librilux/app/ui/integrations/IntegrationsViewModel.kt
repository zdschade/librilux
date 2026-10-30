package com.librilux.app.ui.integrations

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.integrations.BookTrackerMetadata
import com.librilux.app.data.integrations.OpdsAcquisitionLink
import com.librilux.app.data.integrations.OpdsBreadcrumb
import com.librilux.app.data.integrations.OpdsClient
import com.librilux.app.data.integrations.OpdsNavigationItem
import com.librilux.app.data.integrations.OpdsPublicationItem
import com.librilux.app.data.integrations.ShelfMarkAndTrackersManager
import com.librilux.app.data.integrations.ShelfMarkRequestItem
import com.librilux.app.data.integrations.TrackerReadingStatus
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.storage.LibraryStorageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

enum class IntegrationsTab(val label: String) {
    OPDS("OPDS Catalog"),
    SHELFMARK("ShelfMark"),
    TRACKERS("Trackers")
}

data class LocalTrackerBookItem(
    val bookId: Long,
    val title: String,
    val author: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val progressPercent: Float,
    val isFinished: Boolean,
    val status: TrackerReadingStatus,
    val starRating: Float?,
    val reviewText: String?
)

data class IntegrationsUiState(
    val activeTab: IntegrationsTab = IntegrationsTab.OPDS,
    // Configuration state
    val libraryTreeUri: String? = null,
    val opdsServerUrl: String = "",
    val opdsUsername: String = "",
    val opdsPassword: String = "",
    val shelfMarkUrl: String = "",
    val shelfMarkApiKey: String = "",
    val storyGraphEnabled: Boolean = false,
    val goodreadsEnabled: Boolean = false,
    // OPDS Catalog state
    val isLoadingFeed: Boolean = false,
    val isLoadingMore: Boolean = false,
    val feedTitle: String = "OPDS Catalog",
    val currentFeedUrl: String = "",
    val navigationItems: List<OpdsNavigationItem> = emptyList(),
    val publications: List<OpdsPublicationItem> = emptyList(),
    val nextPageUrl: String? = null,
    val searchTemplateUrl: String? = null,
    val openSearchDescriptionUrl: String? = null,
    val breadcrumbs: List<OpdsBreadcrumb> = emptyList(),
    val opdsSearchQuery: String = "",
    val opdsErrorMessage: String? = null,
    val downloadingKeys: Set<String> = emptySet(),
    val downloadedBytesByKey: Map<String, Long> = emptyMap(),
    val localBookTitleKeys: Map<String, Long> = emptyMap(),
    // ShelfMark state
    val isSubmittingRequest: Boolean = false,
    val requestDraftTitle: String = "",
    val requestDraftAuthor: String = "",
    val requestDraftIsbn: String = "",
    val requestDraftFormat: String = "EPUB",
    val requestDraftNotes: String = "",
    val shelfMarkHistory: List<ShelfMarkRequestItem> = emptyList(),
    // Trackers state
    val isProcessingCsv: Boolean = false,
    val trackerFilterQuery: String = "",
    val trackerStatusFilter: TrackerReadingStatus? = null,
    val localTrackerBooks: List<LocalTrackerBookItem> = emptyList(),
    // General status banner
    val statusMessage: String? = null,
    val isStatusError: Boolean = false
)

class IntegrationsViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    val preferences = AppPreferences(appContext)
    private val database = LibriluxDatabase.getInstance(appContext)
    private val bookDao = database.bookDao()
    private val storageManager = LibraryStorageManager(
        context = appContext,
        bookDao = bookDao,
        readerDataDao = database.readerDataDao()
    )
    val trackersManager = ShelfMarkAndTrackersManager(appContext, database, preferences)

    private val _uiState = MutableStateFlow(
        IntegrationsUiState(
            libraryTreeUri = preferences.libraryTreeUri.value,
            opdsServerUrl = preferences.opdsServerUrl.value,
            opdsUsername = preferences.opdsUsername.value,
            opdsPassword = preferences.opdsPassword.value,
            shelfMarkUrl = preferences.shelfMarkUrl.value,
            shelfMarkApiKey = preferences.shelfMarkApiKey.value,
            storyGraphEnabled = preferences.storyGraphEnabled.value,
            goodreadsEnabled = preferences.goodreadsEnabled.value,
            shelfMarkHistory = trackersManager.loadShelfMarkRequestHistory()
        )
    )
    val uiState: StateFlow<IntegrationsUiState> = _uiState.asStateFlow()

    init {
        // Observe preferences changes
        viewModelScope.launch {
            preferences.libraryTreeUri.collect { uri ->
                _uiState.update { it.copy(libraryTreeUri = uri) }
            }
        }
        viewModelScope.launch {
            preferences.opdsServerUrl.collect { url ->
                val prev = _uiState.value.opdsServerUrl
                _uiState.update { it.copy(opdsServerUrl = url) }
                if (url.isNotBlank() && (prev != url || _uiState.value.currentFeedUrl.isBlank())) {
                    loadRootCatalog()
                }
            }
        }
        viewModelScope.launch {
            preferences.opdsUsername.collect { user ->
                _uiState.update { it.copy(opdsUsername = user) }
            }
        }
        viewModelScope.launch {
            preferences.opdsPassword.collect { pass ->
                _uiState.update { it.copy(opdsPassword = pass) }
            }
        }
        viewModelScope.launch {
            preferences.shelfMarkUrl.collect { url ->
                _uiState.update { it.copy(shelfMarkUrl = url) }
            }
        }
        viewModelScope.launch {
            preferences.shelfMarkApiKey.collect { key ->
                _uiState.update { it.copy(shelfMarkApiKey = key) }
            }
        }
        viewModelScope.launch {
            preferences.storyGraphEnabled.collect { enabled ->
                _uiState.update { it.copy(storyGraphEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            preferences.goodreadsEnabled.collect { enabled ->
                _uiState.update { it.copy(goodreadsEnabled = enabled) }
            }
        }

        // Observe local library books to cross-reference "In Library" badges and populate the Trackers list
        viewModelScope.launch {
            bookDao.observeAllBooksWithShelves().collect { booksWithShelves ->
                val titleKeyMap = mutableMapOf<String, Long>()
                val trackerItems = booksWithShelves.map { bws ->
                    val b = bws.book
                    val normTitle = normalizeTitleKey(b.title)
                    if (normTitle.isNotEmpty()) {
                        titleKeyMap[normTitle] = b.id
                    }
                    val meta: BookTrackerMetadata = trackersManager.parseBookTrackerMetadata(b.externalIdsJson)
                    val derivedStatus = meta.readingStatus?.let {
                        runCatching { TrackerReadingStatus.valueOf(it) }.getOrNull()
                    } ?: when {
                        b.isFinished || b.progressPercent >= 99.5f -> TrackerReadingStatus.READ
                        b.progressPercent > 0f -> TrackerReadingStatus.CURRENTLY_READING
                        else -> TrackerReadingStatus.TO_READ
                    }
                    LocalTrackerBookItem(
                        bookId = b.id,
                        title = b.title,
                        author = b.author,
                        seriesName = b.seriesName,
                        seriesIndex = b.seriesIndex,
                        progressPercent = b.progressPercent,
                        isFinished = b.isFinished,
                        status = derivedStatus,
                        starRating = meta.starRating,
                        reviewText = meta.reviewText
                    )
                }
                _uiState.update {
                    it.copy(
                        localBookTitleKeys = titleKeyMap,
                        localTrackerBooks = trackerItems
                    )
                }
            }
        }

        if (preferences.opdsServerUrl.value.isNotBlank()) {
            loadRootCatalog()
        }
    }

    fun selectTab(tab: IntegrationsTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == IntegrationsTab.OPDS &&
            _uiState.value.opdsServerUrl.isNotBlank() &&
            _uiState.value.currentFeedUrl.isBlank() &&
            !_uiState.value.isLoadingFeed
        ) {
            loadRootCatalog()
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null, isStatusError = false) }
    }

    // =========================================================================
    // 1. OPDS 1.2 / 2.0 CATALOG ACTIONS
    // =========================================================================

    fun saveOpdsConnectionSettings(serverUrl: String, username: String, password: String) {
        preferences.setOpdsConfig(
            serverUrl = serverUrl.trim(),
            username = username.trim(),
            password = password
        )
        _uiState.update {
            it.copy(
                opdsServerUrl = serverUrl.trim(),
                opdsUsername = username.trim(),
                opdsPassword = password
            )
        }
        if (serverUrl.isNotBlank()) {
            loadRootCatalog(overrideUrl = serverUrl.trim())
        }
    }

    fun loadRootCatalog(overrideUrl: String? = null) {
        val rawUrl = (overrideUrl ?: _uiState.value.opdsServerUrl).trim()
        if (rawUrl.isEmpty()) {
            _uiState.update {
                it.copy(
                    opdsErrorMessage = "Enter your OPDS Server URL (e.g. Calibre-Web) to browse and download books."
                )
            }
            return
        }
        loadFeedInternal(
            targetUrl = rawUrl,
            breadcrumbTitle = "Root",
            resetBreadcrumbs = true
        )
    }

    fun openNavigationItem(item: OpdsNavigationItem) {
        loadFeedInternal(
            targetUrl = item.href,
            breadcrumbTitle = item.title,
            resetBreadcrumbs = false
        )
    }

    fun openPublicationSubsection(pub: OpdsPublicationItem) {
        val subHref = pub.subsectionHref ?: return
        loadFeedInternal(
            targetUrl = subHref,
            breadcrumbTitle = pub.title,
            resetBreadcrumbs = false
        )
    }

    fun navigateToBreadcrumb(index: Int) {
        val crumbs = _uiState.value.breadcrumbs
        if (index !in crumbs.indices) return
        val target = crumbs[index]
        val truncated = crumbs.take(index + 1)
        _uiState.update { it.copy(breadcrumbs = truncated) }
        loadFeedInternal(
            targetUrl = target.url,
            breadcrumbTitle = target.title,
            resetBreadcrumbs = false,
            keepExistingBreadcrumbs = true
        )
    }

    /**
     * Steps back one level in the OPDS breadcrumb trail. Returns `true` if handled.
     */
    fun navigateBreadcrumbUp(): Boolean {
        val crumbs = _uiState.value.breadcrumbs
        if (crumbs.size <= 1) return false
        navigateToBreadcrumb(crumbs.size - 2)
        return true
    }

    fun updateOpdsSearchQuery(query: String) {
        _uiState.update { it.copy(opdsSearchQuery = query) }
    }

    fun executeOpdsSearch() {
        val state = _uiState.value
        val query = state.opdsSearchQuery.trim()
        if (query.isEmpty()) {
            loadRootCatalog()
            return
        }
        val baseUrl = state.currentFeedUrl.ifBlank { state.opdsServerUrl }
        if (baseUrl.isBlank()) {
            _uiState.update {
                it.copy(opdsErrorMessage = "Configure your OPDS Server URL before searching.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingFeed = true,
                    opdsErrorMessage = null
                )
            }
            val result = OpdsClient.searchFeed(
                baseFeedUrl = baseUrl,
                searchTemplateUrl = state.searchTemplateUrl,
                openSearchDescriptionUrl = state.openSearchDescriptionUrl,
                query = query,
                username = state.opdsUsername,
                password = state.opdsPassword
            )
            result.fold(
                onSuccess = { page ->
                    val rootCrumb = state.breadcrumbs.firstOrNull()
                        ?: OpdsBreadcrumb("Root", state.opdsServerUrl)
                    val searchCrumb = OpdsBreadcrumb("Search: \"$query\"", page.feedUrl)
                    _uiState.update {
                        it.copy(
                            isLoadingFeed = false,
                            feedTitle = "Search: $query",
                            currentFeedUrl = page.feedUrl,
                            navigationItems = page.navigationItems,
                            publications = page.publications,
                            nextPageUrl = page.nextPageUrl,
                            breadcrumbs = listOf(rootCrumb, searchCrumb),
                            opdsErrorMessage = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingFeed = false,
                            opdsErrorMessage = err.message ?: "Search failed."
                        )
                    }
                }
            )
        }
    }

    fun loadNextPage() {
        val state = _uiState.value
        val nextUrl = state.nextPageUrl ?: return
        if (state.isLoadingMore || state.isLoadingFeed) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            val result = OpdsClient.fetchFeed(
                rawUrl = nextUrl,
                username = state.opdsUsername,
                password = state.opdsPassword
            )
            result.fold(
                onSuccess = { nextPage ->
                    _uiState.update { current ->
                        current.copy(
                            isLoadingMore = false,
                            navigationItems = (current.navigationItems + nextPage.navigationItems)
                                .distinctBy { it.href },
                            publications = (current.publications + nextPage.publications)
                                .distinctBy { "${it.id}|${it.title}" },
                            nextPageUrl = nextPage.nextPageUrl
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            statusMessage = "Failed to load next page: ${err.message}",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    private fun loadFeedInternal(
        targetUrl: String,
        breadcrumbTitle: String,
        resetBreadcrumbs: Boolean,
        keepExistingBreadcrumbs: Boolean = false
    ) {
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingFeed = true,
                    opdsErrorMessage = null
                )
            }
            val result = OpdsClient.fetchFeed(
                rawUrl = targetUrl,
                username = state.opdsUsername,
                password = state.opdsPassword
            )
            result.fold(
                onSuccess = { page ->
                    val updatedBreadcrumbs = when {
                        keepExistingBreadcrumbs -> _uiState.value.breadcrumbs
                        resetBreadcrumbs -> listOf(
                            OpdsBreadcrumb(
                                title = page.title.ifBlank { "Root" },
                                url = page.feedUrl
                            )
                        )
                        else -> {
                            val existing = _uiState.value.breadcrumbs
                            val crumb = OpdsBreadcrumb(
                                title = breadcrumbTitle.ifBlank { page.title },
                                url = page.feedUrl
                            )
                            if (existing.lastOrNull()?.url == page.feedUrl) existing
                            else existing + crumb
                        }
                    }

                    _uiState.update { current ->
                        current.copy(
                            isLoadingFeed = false,
                            feedTitle = page.title,
                            currentFeedUrl = page.feedUrl,
                            navigationItems = page.navigationItems,
                            publications = page.publications,
                            nextPageUrl = page.nextPageUrl,
                            searchTemplateUrl = page.searchTemplateUrl ?: current.searchTemplateUrl,
                            openSearchDescriptionUrl = page.openSearchDescriptionUrl
                                ?: current.openSearchDescriptionUrl,
                            breadcrumbs = updatedBreadcrumbs,
                            opdsErrorMessage = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingFeed = false,
                            opdsErrorMessage = err.message ?: "Failed to load OPDS catalog."
                        )
                    }
                }
            )
        }
    }

    /**
     * Streams a book directly from the OPDS acquisition link into `<LibraryRoot>/<Author>/<Title>/<Filename>`
     * inside the user's SAF Book Storage Directory, saves its cover in `<LibraryRoot>/.covers/<fileHash>.jpg`,
     * and indexes it in Room.
     */
    fun downloadOpdsPublication(pub: OpdsPublicationItem, link: OpdsAcquisitionLink) {
        val treeUriStr = _uiState.value.libraryTreeUri
        if (treeUriStr.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    statusMessage = "Please select a Book Storage Directory in Library or Settings before downloading books.",
                    isStatusError = true
                )
            }
            return
        }

        val downloadKey = "${pub.id}|${link.format.name}"
        if (downloadKey in _uiState.value.downloadingKeys) return

        val username = _uiState.value.opdsUsername
        val password = _uiState.value.opdsPassword

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    downloadingKeys = it.downloadingKeys + downloadKey,
                    downloadedBytesByKey = it.downloadedBytesByKey + (downloadKey to 0L),
                    statusMessage = "Downloading \"${pub.title}\" (${link.format.badgeLabel})...",
                    isStatusError = false
                )
            }

            // Optionally fetch OPDS cover bytes as fallback in case the ebook file lacks an embedded cover
            val fallbackCoverBytes = OpdsClient.fetchCoverBytes(
                url = pub.coverUrl,
                username = username,
                password = password
            )

            val streamResult = OpdsClient.openAcquisitionStream(
                acquisitionUrl = link.href,
                username = username,
                password = password
            ) { networkStream ->
                storageManager.saveDownloadedOpdsBookToLibrary(
                    libraryTreeUri = Uri.parse(treeUriStr),
                    bookInputStream = networkStream,
                    format = link.format,
                    opdsTitle = pub.title,
                    opdsAuthor = pub.author,
                    opdsSeriesName = pub.seriesName,
                    opdsSeriesIndex = pub.seriesIndex,
                    opdsReleaseDate = pub.releaseDate,
                    fallbackCoverBytes = fallbackCoverBytes,
                    onBytesCopied = { bytesCopied ->
                        _uiState.update { state ->
                            state.copy(
                                downloadedBytesByKey = state.downloadedBytesByKey + (downloadKey to bytesCopied)
                            )
                        }
                    }
                ).getOrThrow()
            }

            streamResult.fold(
                onSuccess = {
                    _uiState.update { state ->
                        state.copy(
                            downloadingKeys = state.downloadingKeys - downloadKey,
                            downloadedBytesByKey = state.downloadedBytesByKey - downloadKey,
                            statusMessage = "Saved \"${pub.title}\" to <LibraryRoot>/${LibraryStorageManager.sanitizePathSegment(pub.author)}/${LibraryStorageManager.sanitizePathSegment(pub.title)}/",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            downloadingKeys = state.downloadingKeys - downloadKey,
                            downloadedBytesByKey = state.downloadedBytesByKey - downloadKey,
                            statusMessage = "Download failed: ${err.message}",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    /**
     * Checks if an OPDS publication is already present in the user's local library, returning its `bookId` if so.
     */
    fun findMatchingLocalBookId(pub: OpdsPublicationItem): Long? {
        val key = normalizeTitleKey(pub.title)
        return _uiState.value.localBookTitleKeys[key]
    }

    // =========================================================================
    // 2. SHELFMARK BOOK REQUEST ACTIONS
    // =========================================================================

    fun prefillAndOpenShelfMarkRequest(title: String, author: String = "") {
        _uiState.update {
            it.copy(
                activeTab = IntegrationsTab.SHELFMARK,
                requestDraftTitle = title.trim(),
                requestDraftAuthor = author.trim()
            )
        }
    }

    fun updateShelfMarkDraft(
        title: String = _uiState.value.requestDraftTitle,
        author: String = _uiState.value.requestDraftAuthor,
        isbn: String = _uiState.value.requestDraftIsbn,
        format: String = _uiState.value.requestDraftFormat,
        notes: String = _uiState.value.requestDraftNotes
    ) {
        _uiState.update {
            it.copy(
                requestDraftTitle = title,
                requestDraftAuthor = author,
                requestDraftIsbn = isbn,
                requestDraftFormat = format,
                requestDraftNotes = notes
            )
        }
    }

    fun saveShelfMarkSettings(serverUrl: String, apiKey: String) {
        preferences.setShelfMarkConfig(serverUrl.trim(), apiKey.trim())
        _uiState.update {
            it.copy(
                shelfMarkUrl = serverUrl.trim(),
                shelfMarkApiKey = apiKey.trim(),
                statusMessage = "Saved ShelfMark server settings.",
                isStatusError = false
            )
        }
    }

    fun submitShelfMarkRequest() {
        val state = _uiState.value
        if (state.isSubmittingRequest) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingRequest = true, statusMessage = null) }
            val result = trackersManager.submitShelfMarkRequest(
                title = state.requestDraftTitle,
                author = state.requestDraftAuthor,
                isbnOrId = state.requestDraftIsbn,
                preferredFormat = state.requestDraftFormat,
                notes = state.requestDraftNotes
            )
            result.fold(
                onSuccess = { item ->
                    _uiState.update {
                        it.copy(
                            isSubmittingRequest = false,
                            requestDraftTitle = "",
                            requestDraftAuthor = "",
                            requestDraftIsbn = "",
                            requestDraftNotes = "",
                            shelfMarkHistory = trackersManager.loadShelfMarkRequestHistory(),
                            statusMessage = "Book request submitted for \"${item.title}\".",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmittingRequest = false,
                            statusMessage = err.message ?: "Failed to submit ShelfMark request.",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    fun deleteShelfMarkRequestHistoryItem(id: String) {
        trackersManager.deleteShelfMarkHistoryItem(id)
        _uiState.update {
            it.copy(shelfMarkHistory = trackersManager.loadShelfMarkRequestHistory())
        }
    }

    // =========================================================================
    // 3. STORYGRAPH & GOODREADS TRACKER ACTIONS
    // =========================================================================

    fun setStoryGraphEnabled(enabled: Boolean) {
        preferences.setStoryGraphEnabled(enabled)
    }

    fun setGoodreadsEnabled(enabled: Boolean) {
        preferences.setGoodreadsEnabled(enabled)
    }

    fun updateTrackerFilterQuery(query: String) {
        _uiState.update { it.copy(trackerFilterQuery = query) }
    }

    fun updateTrackerStatusFilter(status: TrackerReadingStatus?) {
        _uiState.update { it.copy(trackerStatusFilter = status) }
    }

    fun updateBookTrackerStatusAndRating(
        bookId: Long,
        status: TrackerReadingStatus?,
        starRating: Float?,
        reviewText: String? = null
    ) {
        viewModelScope.launch {
            trackersManager.updateBookTrackerMetadata(
                bookId = bookId,
                status = status,
                starRating = starRating,
                reviewText = reviewText
            )
        }
    }

    fun importTrackerCsv(sourceUri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingCsv = true,
                    statusMessage = "Importing reading tracker CSV...",
                    isStatusError = false
                )
            }
            val result = trackersManager.importTrackerCsvFromUri(sourceUri)
            result.fold(
                onSuccess = { summary ->
                    _uiState.update {
                        it.copy(
                            isProcessingCsv = false,
                            statusMessage = "Imported ${summary.providerName} CSV: ${summary.matchedBooksUpdated} library books updated, ${summary.archivedBooksSaved} read records archived, ${summary.shelvesCreated} shelves created.",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isProcessingCsv = false,
                            statusMessage = "CSV import failed: ${err.message}",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    fun exportTrackerCsv(targetUri: Uri, forStoryGraph: Boolean) {
        val label = if (forStoryGraph) "StoryGraph" else "Goodreads"
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingCsv = true,
                    statusMessage = "Exporting $label CSV...",
                    isStatusError = false
                )
            }
            val result = trackersManager.exportTrackerCsvToUri(targetUri, forStoryGraph)
            result.fold(
                onSuccess = { count ->
                    _uiState.update {
                        it.copy(
                            isProcessingCsv = false,
                            statusMessage = "Exported $count books to $label CSV.",
                            isStatusError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isProcessingCsv = false,
                            statusMessage = "CSV export failed: ${err.message}",
                            isStatusError = true
                        )
                    }
                }
            )
        }
    }

    private fun normalizeTitleKey(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("""\s*\([^)]*\)\s*$"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
    }
}

