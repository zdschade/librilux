package com.librilux.app.ui.library

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.entity.ShelfEntity
import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.data.storage.LibraryStorageManager
import com.librilux.app.data.storage.RecentBookCache
import com.librilux.app.domain.LibraryOrganizer
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.RemoveBookOptions
import com.librilux.app.domain.model.SeriesGroup
import com.librilux.app.domain.model.Shelf
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val isInitialLoading: Boolean = false,
    val libraryTreeUri: String? = null,
    val isDarkMode: Boolean = true,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val sortField: SortField = SortField.TITLE,
    val sortOrder: SortOrder = SortOrder.ASC,
    val groupBySeries: Boolean = false,
    val searchQuery: String = "",
    val selectedShelfId: Long? = null, // null = All Books
    val allBooksCount: Int = 0,
    val displayedBooks: List<BookItem> = emptyList(),
    val seriesGroups: List<SeriesGroup> = emptyList(),
    val standaloneBooksInGroupedMode: List<BookItem> = emptyList(),
    val shelves: List<Shelf> = emptyList(),
    val activeSeriesName: String? = null,
    val activeSeriesSortField: SortField = SortField.SERIES_INDEX,
    val activeSeriesSortOrder: SortOrder = SortOrder.ASC,
    val activeSeriesBooks: List<BookItem> = emptyList(),
    val isSyncing: Boolean = false,
    val syncStatusMessage: String? = null,
    val statusBannerMessage: String? = null,
    val ignoredFilesCount: Int = 0
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {

    private val database = LibriluxDatabase.getInstance(application)
    private val bookDao = database.bookDao()
    private val shelfDao = database.shelfDao()
    private val readerDataDao = database.readerDataDao()
    val preferences = AppPreferences(application)

    private val storageManager = LibraryStorageManager(
        context = application.applicationContext,
        bookDao = bookDao,
        readerDataDao = readerDataDao
    )

    private val _searchQuery = MutableStateFlow("")
    private val _selectedShelfId = MutableStateFlow<Long?>(null)
    private val _activeSeriesName = MutableStateFlow<String?>(null)
    private val _activeSeriesSortField = MutableStateFlow(SortField.SERIES_INDEX)
    private val _activeSeriesSortOrder = MutableStateFlow(SortOrder.ASC)
    private val _isSyncing = MutableStateFlow(false)
    private val _syncStatusMessage = MutableStateFlow<String?>(null)
    private val _statusBannerMessage = MutableStateFlow<String?>(null)

    init {
        // Automatically repair any books that had shared cover.jpg URIs or missing series tags
        viewModelScope.launch {
            val uriStr = preferences.libraryTreeUri.value ?: return@launch
            val existing = bookDao.getAllBooksOnce()
            val needsRepair = existing.any {
                it.coverUri?.lowercase()?.endsWith("cover.jpg") == true ||
                    it.coverUri?.lowercase()?.endsWith("%2fcover.jpg") == true ||
                    (it.seriesName.isNullOrBlank() && SeriesHeuristics.extractFromTitle(it.title).seriesName != null)
            }
            if (needsRepair) {
                syncLibraryDirectory(includePreviouslyIgnored = false)
            }
        }
    }

    private data class FilterSortState(
        val searchQuery: String,
        val selectedShelfId: Long?,
        val sortField: SortField,
        val sortOrder: SortOrder,
        val groupBySeries: Boolean
    )

    private data class SeriesDrilldownState(
        val activeSeriesName: String?,
        val sortField: SortField,
        val sortOrder: SortOrder
    )

    private val filterSortFlow = combine(
        _searchQuery,
        _selectedShelfId,
        preferences.sortField,
        preferences.sortOrder,
        preferences.groupBySeries
    ) { query, shelfId, sortField, sortOrder, groupBySeries ->
        FilterSortState(query, shelfId, sortField, sortOrder, groupBySeries)
    }

    private val seriesDrilldownFlow = combine(
        _activeSeriesName,
        _activeSeriesSortField,
        _activeSeriesSortOrder
    ) { name, field, order ->
        SeriesDrilldownState(name, field, order)
    }

    private val syncAndStatusFlow = combine(
        _isSyncing,
        _syncStatusMessage,
        _statusBannerMessage,
        bookDao.observeIgnoredFileCount()
    ) { syncing, syncMsg, bannerMsg, ignoredCount ->
        SyncStatusBundle(syncing, syncMsg, bannerMsg, ignoredCount)
    }

    private data class SyncStatusBundle(
        val isSyncing: Boolean,
        val syncStatusMessage: String?,
        val statusBannerMessage: String?,
        val ignoredCount: Int
    )

    val uiState: StateFlow<LibraryUiState> = combine(
        bookDao.observeAllBooksWithShelves(),
        shelfDao.observeAllShelves(),
        filterSortFlow,
        seriesDrilldownFlow,
        combine(
            preferences.libraryTreeUri,
            preferences.isDarkMode,
            preferences.viewMode,
            syncAndStatusFlow
        ) { treeUri, isDark, viewMode, syncBundle ->
            PrefAndSyncBundle(treeUri, isDark, viewMode, syncBundle)
        }
    ) { rawBooksWithShelves, rawShelves, filterSort, seriesDrill, prefBundle ->
        val allBooks = LibraryOrganizer.enrichBooksWithFuzzySeries(
            rawBooksWithShelves.map { it.toDomain() }
        )

        val shelves = rawShelves.map { entity ->
            val count = allBooks.count { book -> book.shelves.any { s -> s.id == entity.id } }
            Shelf(id = entity.id, name = entity.name, bookCount = count, createdAt = entity.createdAt)
        }

        // Persist snapshot in memory & SharedPreferences so subsequent Library renders are 0ms
        preferences.saveCachedLibrarySnapshot(books = allBooks, shelves = shelves)

        // Pre-warm the user's most recently read book in the background for instant resuming
        val mostRecentBook = allBooks.filter { it.lastReadAt != null }
            .maxByOrNull { it.lastReadAt ?: 0L }
            ?: allBooks.firstOrNull()
        if (mostRecentBook != null) {
            RecentBookCache.preloadBookInBackground(getApplication(), mostRecentBook)
        }

        val validSelectedShelfId = filterSort.selectedShelfId?.takeIf { id ->
            shelves.any { it.id == id }
        }

        val filtered = LibraryOrganizer.filterBooks(
            books = allBooks,
            selectedShelfId = validSelectedShelfId,
            searchQuery = filterSort.searchQuery
        )

        val sortedBooks = LibraryOrganizer.sortBooks(
            books = filtered,
            sortField = filterSort.sortField,
            sortOrder = filterSort.sortOrder
        )

        val grouped = LibraryOrganizer.buildSeriesGroupsAndStandalones(
            filteredBooks = filtered,
            sortField = filterSort.sortField,
            sortOrder = filterSort.sortOrder
        )

        val activeSeriesBooks = if (!seriesDrill.activeSeriesName.isNullOrBlank()) {
            val matching = allBooks.filter {
                !it.seriesName.isNullOrBlank() &&
                    SeriesHeuristics.areSeriesNamesFuzzyMatch(it.seriesName, seriesDrill.activeSeriesName)
            }
            LibraryOrganizer.sortBooks(
                books = matching,
                sortField = seriesDrill.sortField,
                sortOrder = seriesDrill.sortOrder
            )
        } else {
            emptyList()
        }

        LibraryUiState(
            isInitialLoading = false,
            libraryTreeUri = prefBundle.treeUri,
            isDarkMode = prefBundle.isDarkMode,
            viewMode = prefBundle.viewMode,
            sortField = filterSort.sortField,
            sortOrder = filterSort.sortOrder,
            groupBySeries = filterSort.groupBySeries,
            searchQuery = filterSort.searchQuery,
            selectedShelfId = validSelectedShelfId,
            allBooksCount = allBooks.size,
            displayedBooks = sortedBooks,
            seriesGroups = grouped.seriesGroups,
            standaloneBooksInGroupedMode = grouped.standaloneBooks,
            shelves = shelves,
            activeSeriesName = seriesDrill.activeSeriesName?.takeIf { activeSeriesBooks.isNotEmpty() },
            activeSeriesSortField = seriesDrill.sortField,
            activeSeriesSortOrder = seriesDrill.sortOrder,
            activeSeriesBooks = activeSeriesBooks,
            isSyncing = prefBundle.syncBundle.isSyncing,
            syncStatusMessage = prefBundle.syncBundle.syncStatusMessage,
            statusBannerMessage = prefBundle.syncBundle.statusBannerMessage,
            ignoredFilesCount = prefBundle.syncBundle.ignoredCount
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = buildInitialStateFromCache()
    )

    private fun buildInitialStateFromCache(): LibraryUiState {
        val sortField = preferences.sortField.value
        val sortOrder = preferences.sortOrder.value
        val groupBySeries = preferences.groupBySeries.value
        val cached = preferences.loadCachedLibrarySnapshot()

        if (cached == null) {
            return LibraryUiState(
                isInitialLoading = true,
                libraryTreeUri = preferences.libraryTreeUri.value,
                isDarkMode = preferences.isDarkMode.value,
                viewMode = preferences.viewMode.value,
                sortField = sortField,
                sortOrder = sortOrder,
                groupBySeries = groupBySeries
            )
        }

        val sortedBooks = LibraryOrganizer.sortBooks(
            books = cached.books,
            sortField = sortField,
            sortOrder = sortOrder
        )
        val grouped = LibraryOrganizer.buildSeriesGroupsAndStandalones(
            filteredBooks = cached.books,
            sortField = sortField,
            sortOrder = sortOrder
        )

        val mostRecentBook = cached.books.filter { it.lastReadAt != null }
            .maxByOrNull { it.lastReadAt ?: 0L }
            ?: cached.books.firstOrNull()
        if (mostRecentBook != null) {
            RecentBookCache.preloadBookInBackground(getApplication(), mostRecentBook)
        }

        return LibraryUiState(
            isInitialLoading = false,
            libraryTreeUri = preferences.libraryTreeUri.value,
            isDarkMode = preferences.isDarkMode.value,
            viewMode = preferences.viewMode.value,
            sortField = sortField,
            sortOrder = sortOrder,
            groupBySeries = groupBySeries,
            allBooksCount = cached.books.size,
            displayedBooks = sortedBooks,
            seriesGroups = grouped.seriesGroups,
            standaloneBooksInGroupedMode = grouped.standaloneBooks,
            shelves = cached.shelves
        )
    }

    private data class PrefAndSyncBundle(
        val treeUri: String?,
        val isDarkMode: Boolean,
        val viewMode: LibraryViewMode,
        val syncBundle: SyncStatusBundle
    )

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectShelf(shelfId: Long?) {
        _selectedShelfId.value = shelfId
    }

    fun setSortField(field: SortField) {
        if (preferences.sortField.value == field) {
            preferences.setSortOrder(preferences.sortOrder.value.toggle())
        } else {
            preferences.setSortField(field)
            val defaultOrder = if (field == SortField.LAST_READ || field == SortField.RELEASE_DATE) {
                SortOrder.DESC
            } else {
                SortOrder.ASC
            }
            preferences.setSortOrder(defaultOrder)
        }
    }

    fun toggleSortOrder() {
        preferences.setSortOrder(preferences.sortOrder.value.toggle())
    }

    fun setGroupBySeries(enabled: Boolean) {
        preferences.setGroupBySeries(enabled)
        if (!enabled) {
            _activeSeriesName.value = null
        }
    }

    fun setViewMode(mode: LibraryViewMode) {
        preferences.setViewMode(mode)
    }

    fun toggleDarkMode() {
        preferences.setDarkMode(!preferences.isDarkMode.value)
    }

    fun openSeriesGroup(seriesName: String) {
        _activeSeriesName.value = seriesName
    }

    fun closeSeriesGroup() {
        _activeSeriesName.value = null
    }

    fun setSeriesSortField(field: SortField) {
        if (_activeSeriesSortField.value == field) {
            _activeSeriesSortOrder.value = _activeSeriesSortOrder.value.toggle()
        } else {
            _activeSeriesSortField.value = field
            _activeSeriesSortOrder.value = if (field == SortField.LAST_READ) SortOrder.DESC else SortOrder.ASC
        }
    }

    fun toggleSeriesSortOrder() {
        _activeSeriesSortOrder.value = _activeSeriesSortOrder.value.toggle()
    }

    fun clearStatusBanner() {
        _statusBannerMessage.value = null
    }

    fun onLibraryDirectorySelected(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            app.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        preferences.setLibraryTreeUri(treeUri.toString())
        syncLibraryDirectory(includePreviouslyIgnored = false)
    }

    fun syncLibraryDirectory(includePreviouslyIgnored: Boolean = false) {
        val uriStr = preferences.libraryTreeUri.value
        if (uriStr.isNullOrBlank()) {
            _statusBannerMessage.value = "Select a library folder first."
            return
        }
        if (_isSyncing.value) return

        viewModelScope.launch {
            _isSyncing.value = true
            _syncStatusMessage.value = "Syncing library folder..."
            runCatching {
                val result = storageManager.syncLibraryFolder(
                    treeUri = Uri.parse(uriStr),
                    includePreviouslyIgnored = includePreviouslyIgnored,
                    onProgress = { msg -> _syncStatusMessage.value = msg }
                )
                val summary = buildString {
                    append("Synced ${result.scannedFiles} files (${result.newlyAdded} added")
                    if (result.updated > 0) append(", ${result.updated} updated")
                    if (result.skippedIgnored > 0) append(", ${result.skippedIgnored} ignored")
                    append(")")
                }
                _statusBannerMessage.value = summary
            }.onFailure { err ->
                _statusBannerMessage.value = "Sync error: ${err.message ?: "Unable to read folder"}"
            }
            _syncStatusMessage.value = null
            _isSyncing.value = false
        }
    }

    fun importExternalBookFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val libraryUriStr = preferences.libraryTreeUri.value
        if (libraryUriStr.isNullOrBlank()) {
            _statusBannerMessage.value = "Please select a library folder before importing books."
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            val libraryTreeUri = Uri.parse(libraryUriStr)
            var importedCount = 0
            var failedCount = 0
            var lastError: String? = null

            for ((idx, sourceUri) in uris.withIndex()) {
                _syncStatusMessage.value = "Importing ${idx + 1}/${uris.size}..."
                val res = storageManager.copyImportBookToLibrary(
                    libraryTreeUri = libraryTreeUri,
                    sourceUri = sourceUri
                )
                if (res.isSuccess) {
                    importedCount++
                } else {
                    failedCount++
                    lastError = res.exceptionOrNull()?.message
                }
            }

            _statusBannerMessage.value = if (failedCount == 0) {
                "Imported $importedCount book(s)"
            } else {
                "Imported $importedCount, failed $failedCount (${lastError ?: "Unknown error"})"
            }
            _syncStatusMessage.value = null
            _isSyncing.value = false
        }
    }

    fun createShelf(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val id = shelfDao.insertShelf(ShelfEntity(name = clean))
            if (id > 0) {
                _statusBannerMessage.value = "Created shelf: $clean"
            } else {
                _statusBannerMessage.value = "Shelf '$clean' already exists"
            }
        }
    }

    fun renameShelf(shelfId: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            shelfDao.renameShelf(shelfId, clean)
        }
    }

    fun deleteShelf(shelfId: Long) {
        viewModelScope.launch {
            if (_selectedShelfId.value == shelfId) {
                _selectedShelfId.value = null
            }
            shelfDao.deleteShelf(shelfId)
            _statusBannerMessage.value = "Shelf deleted"
        }
    }

    fun assignSeriesToShelf(seriesBooks: List<BookItem>, shelfId: Long) {
        viewModelScope.launch {
            shelfDao.assignBooksToShelf(seriesBooks.map { it.id }, shelfId)
            _statusBannerMessage.value = "Added ${seriesBooks.size} books to shelf"
        }
    }

    fun saveBookMetadataAndShelves(
        bookId: Long,
        title: String,
        author: String,
        seriesName: String?,
        seriesIndex: Double?,
        releaseDate: String?,
        shelfIds: Set<Long>
    ) {
        viewModelScope.launch {
            bookDao.updateBookMetadata(
                bookId = bookId,
                title = title.trim().ifEmpty { "Untitled Book" },
                author = author.trim().ifEmpty { "Unknown Author" },
                seriesName = seriesName?.trim()?.takeIf { it.isNotEmpty() },
                seriesIndex = seriesIndex,
                releaseDate = releaseDate?.trim()?.takeIf { it.isNotEmpty() }
            )
            shelfDao.setShelvesForBook(bookId, shelfIds)
            _statusBannerMessage.value = "Metadata saved"
        }
    }

    fun updateBookProgress(book: BookItem, newProgressPercent: Float) {
        val clamped = newProgressPercent.coerceIn(0f, 100f)
        val finished = clamped >= 99.5f
        viewModelScope.launch {
            bookDao.updateReadingProgress(
                bookId = book.id,
                progressPercent = clamped,
                currentChapter = book.currentChapter,
                currentOffset = book.currentOffset,
                isFinished = finished,
                lastReadAt = System.currentTimeMillis()
            )
        }
    }

    fun removeBook(book: BookItem, options: RemoveBookOptions) {
        viewModelScope.launch {
            storageManager.removeBook(book, options)
            _statusBannerMessage.value = if (options.deleteFileFromStorage) {
                "Deleted '${book.title}' from library and storage"
            } else {
                "Removed '${book.title}' from library"
            }
        }
    }
}
