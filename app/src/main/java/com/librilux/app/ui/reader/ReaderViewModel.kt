package com.librilux.app.ui.reader

import android.app.Application
import android.net.Uri
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.data.storage.PaginationLayoutKey
import com.librilux.app.data.storage.RecentBookCache
import com.librilux.app.domain.ReaderPage
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.stats.ReadingSessionTracker
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderTextColorPreset
import com.librilux.app.domain.model.ReaderThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReaderReturnTarget(
    val pageIndex: Int,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val pageNumber: Int
)

data class ReaderUiState(
    val book: BookItem? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val isDrmProtected: Boolean = false,
    val settings: ReaderSettings = ReaderSettings(),
    val chapters: List<BookChapter> = emptyList(),
    val pages: List<ReaderPage> = emptyList(),
    val currentPageIndex: Int = 0,
    val currentChapterIndex: Int = 0,
    val currentParagraphIndex: Int = 0,
    val currentCharOffset: Int = 0,
    val pdfPageCount: Int = 1,
    val progressPercent: Float = 0f,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val highlights: List<HighlightEntity> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<InBookSearchResult> = emptyList(),
    val activeHighlightQuery: String = "",
    val nextBookInSeries: BookItem? = null,
    val showSeriesCompletionPrompt: Boolean = false,
    val returnTarget: ReaderReturnTarget? = null,
    /** Average reading speed in words per minute derived from reading stats (defaults to 230 WPM). */
    val avgReadingWpm: Int = 230,
    /**
     * [PaginationLayoutKey] the current [pages] were measured for. `null` until the first
     * pagination pass finishes, so the Reader can avoid painting text with a stale layout.
     */
    val paginationKey: PaginationLayoutKey? = null
) {
    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title
            ?: if (book?.format == BookFormat.PDF) "Page ${currentPageIndex + 1} of $pdfPageCount"
            else book?.title ?: ""

    /**
     * Pages remaining in the chapter being read (excluding the page currently on screen),
     * or `null` when it cannot be determined (e.g. PDFs).
     */
    val pagesLeftInChapter: Int?
        get() {
            if (book?.format == BookFormat.PDF) return null
            val page = pages.getOrNull(currentPageIndex) ?: return null
            if (page.totalPagesInChapter <= 0) return null
            return (page.totalPagesInChapter - page.pageInChapter).coerceAtLeast(0)
        }

    /**
     * Estimated reading time remaining in the current chapter based on remaining words and
     * the user's average WPM from reading statistics.
     */
    val estimatedChapterTimeLeftLabel: String?
        get() {
            if (book?.format == BookFormat.PDF) return null
            val current = pages.getOrNull(currentPageIndex) ?: return null
            val wpm = avgReadingWpm.coerceAtLeast(80)
            var remainingWords = 0
            for (i in currentPageIndex until pages.size) {
                val p = pages[i]
                if (p.chapterIndex != current.chapterIndex) break
                remainingWords += ReadingSessionTracker.countWordsInPage(p)
            }
            if (remainingWords <= 0) return null
            val minutes = kotlin.math.ceil(remainingWords.toDouble() / wpm.toDouble()).toInt().coerceAtLeast(1)
            return if (minutes >= 60) {
                val hrs = minutes / 60
                val remMins = minutes % 60
                if (remMins > 0) "~${hrs}h ${remMins}m" else "~${hrs}h"
            } else {
                "~${minutes}m"
            }
        }

    val currentPositionBookmark: BookmarkEntity?
        get() = bookmarks.firstOrNull { b ->
            b.chapterIndex == currentChapterIndex &&
                kotlin.math.abs(b.textOffset - currentParagraphIndex) <= 2
        }

    val isCurrentPositionBookmarked: Boolean
        get() = currentPositionBookmark != null
}

class ReaderViewModel(application: Application) : AndroidViewModel(application) {

    private val database = LibriluxDatabase.getInstance(application)
    private val bookDao = database.bookDao()
    private val readerDataDao = database.readerDataDao()
    private val readingStatsDao = database.readingStatsDao()
    val preferences = AppPreferences(application)

    private val _uiState = MutableStateFlow(
        ReaderUiState(settings = preferences.readerSettings.value)
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var bookmarkObserverJob: Job? = null
    private var highlightObserverJob: Job? = null
    private var progressPersistJob: Job? = null
    private var paginationJob: Job? = null
    private var statsTickJob: Job? = null
    private var searchJob: Job? = null

    // Dedicated IO scope for flushing final reading progress so writes finish even if
    // the Activity is backgrounded or viewModelScope is cancelled.
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var hasUserNavigatedInCurrentBook: Boolean = false

    @Volatile
    private var hasPendingProgressWrite: Boolean = false

    @Volatile
    private var lastSeenRestoreGeneration: Long = preferences.currentBackupRestoreGeneration()

    private val sessionTracker = ReadingSessionTracker(
        onEmitBucketDelta = { delta ->
            viewModelScope.launch(Dispatchers.IO) {
                readingStatsDao.incrementBucket(
                    dateIso = delta.dateIso,
                    dateEpochDay = delta.dateEpochDay,
                    hourOfDay = delta.hourOfDay,
                    bookHash = delta.bookHash,
                    bookTitle = delta.bookTitle,
                    bookAuthor = delta.bookAuthor,
                    deltaReadingTimeMs = delta.deltaReadingTimeMs,
                    deltaPagesRead = delta.deltaPagesRead,
                    deltaWordsRead = delta.deltaWordsRead,
                    deltaWordsHighlighted = delta.deltaWordsHighlighted,
                    updatedAt = delta.updatedAt
                )
            }
        },
        onEmitBookCompletion = { completion ->
            viewModelScope.launch(Dispatchers.IO) {
                val totalBookTime = readingStatsDao.getTotalReadingTimeForBook(completion.bookHash)
                readingStatsDao.insertCompletionIfAbsent(
                    BookCompletionEntity(
                        bookHash = completion.bookHash,
                        bookTitle = completion.bookTitle,
                        bookAuthor = completion.bookAuthor,
                        completedAt = completion.completedAt,
                        completedDateIso = completion.completedDateIso,
                        completedEpochDay = completion.completedEpochDay,
                        completedHour = completion.completedHour,
                        totalReadingTimeMs = totalBookTime,
                        source = completion.source,
                        updatedAt = completion.completedAt
                    )
                )
            }
        }
    )

    fun onReaderForegrounded() {
        sessionTracker.onForegrounded()
        statsTickJob?.cancel()
        statsTickJob = viewModelScope.launch {
            while (true) {
                delay(30_000L)
                sessionTracker.onPeriodicTick()
            }
        }
    }

    fun onReaderBackgrounded() {
        statsTickJob?.cancel()
        statsTickJob = null
        sessionTracker.onBackgrounded()
        flushPendingProgressNow(onlyIfPending = true)
    }

    fun onReaderUserInteraction() {
        sessionTracker.onUserInteraction()
    }

    init {
        viewModelScope.launch {
            preferences.readerSettings.collectLatest { newSettings ->
                _uiState.update { it.copy(settings = newSettings) }
            }
        }
        viewModelScope.launch {
            readingStatsDao.observeReadingSpeedTotals().collectLatest { totals ->
                val computedWpm = if (totals.totalReadingTimeMs >= 60_000L && totals.totalWordsRead >= 100L) {
                    val minutes = totals.totalReadingTimeMs / 60_000.0
                    kotlin.math.round(totals.totalWordsRead / minutes).toInt().coerceIn(80, 800)
                } else {
                    230
                }
                _uiState.update { it.copy(avgReadingWpm = computedWpm) }
            }
        }
    }

    /**
     * Reopens a book by ID on app cold startup if the user was reading when the app was closed.
     */
    fun openBookByIdOnStartup(bookId: Long, onMissingBook: () -> Unit) {
        val currentRestoreGen = preferences.currentBackupRestoreGeneration()
        val restoreOccurred = currentRestoreGen != lastSeenRestoreGeneration
        if (restoreOccurred) {
            lastSeenRestoreGeneration = currentRestoreGen
        }

        // Guard against Activity recreation (e.g. configuration change): if this book is already
        // open in the live ViewModel and no backup restore invalidated it, preserve its exact position.
        val currentState = _uiState.value
        if (!restoreOccurred &&
            currentState.book?.id == bookId &&
            (currentState.chapters.isNotEmpty() || currentState.book.format == BookFormat.PDF || currentState.isLoading)
        ) {
            return
        }

        // Fast path: if cached library snapshot has this book, open synchronously in 0ms
        val cachedSnapshot = if (restoreOccurred) null else preferences.loadCachedLibrarySnapshot()
        val cachedTarget = cachedSnapshot?.books?.firstOrNull { it.id == bookId }
        if (cachedTarget != null) {
            openBook(cachedTarget, cachedSnapshot.books)
        }

        viewModelScope.launch {
            val targetWithShelves = withContext(Dispatchers.IO) {
                bookDao.getBookWithShelvesById(bookId)
            }
            if (targetWithShelves == null) {
                preferences.setLastOpenBookId(null)
                onMissingBook()
                return@launch
            }
            val dbBook = targetWithShelves.toDomain()
            if (cachedTarget == null) {
                val allEntities = withContext(Dispatchers.IO) {
                    bookDao.getAllBooksOnce()
                }
                val allDomainBooks = allEntities.map { entity ->
                    val format = runCatching { BookFormat.valueOf(entity.formatName) }.getOrDefault(BookFormat.EPUB)
                    BookItem(
                        id = entity.id,
                        title = entity.title,
                        author = entity.author,
                        seriesName = entity.seriesName,
                        seriesIndex = entity.seriesIndex,
                        releaseDate = entity.releaseDate,
                        addedAt = entity.addedAt,
                        lastReadAt = entity.lastReadAt,
                        fileUri = entity.fileUri,
                        relativePath = entity.relativePath,
                        fileHash = entity.fileHash,
                        fileSize = entity.fileSize,
                        format = format,
                        coverUri = entity.coverUri,
                        progressPercent = entity.progressPercent,
                        currentChapter = entity.currentChapter,
                        currentOffset = entity.currentOffset,
                        totalLocations = entity.totalLocations,
                        isFinished = entity.isFinished,
                        isDrmProtected = entity.isDrmProtected
                    )
                }
                openBook(dbBook, allDomainBooks)
            } else {
                // Reconcile cached snapshot vs Room DB so a stale snapshot never resets the user
                // to an older session, and a stale DB row never overwrites a newer snapshot.
                val dbTs = dbBook.lastReadAt ?: 0L
                val cachedTs = cachedTarget.lastReadAt ?: 0L
                val positionDiffers = dbBook.currentChapter != cachedTarget.currentChapter ||
                    dbBook.currentOffset != cachedTarget.currentOffset

                if (dbTs > cachedTs && positionDiffers && !hasUserNavigatedInCurrentBook) {
                    applyReconciledBookPosition(dbBook)
                } else if (cachedTs > dbTs && positionDiffers) {
                    withContext(Dispatchers.IO) {
                        bookDao.updateReadingProgress(
                            bookId = cachedTarget.id,
                            progressPercent = cachedTarget.progressPercent,
                            currentChapter = cachedTarget.currentChapter,
                            currentOffset = cachedTarget.currentOffset,
                            isFinished = cachedTarget.isFinished,
                            lastReadAt = cachedTs
                        )
                    }
                }
            }
        }
    }

    private fun applyReconciledBookPosition(freshBook: BookItem) {
        val state = _uiState.value
        if (state.book?.id != freshBook.id) return

        val validChapter = if (state.chapters.isNotEmpty()) {
            freshBook.currentChapter.coerceIn(0, state.chapters.lastIndex)
        } else {
            freshBook.currentChapter.coerceAtLeast(0)
        }
        val validOffset = freshBook.currentOffset.coerceAtLeast(0)

        if (freshBook.format == BookFormat.PDF) {
            val clampedPage = validOffset.coerceIn(0, (state.pdfPageCount - 1).coerceAtLeast(0))
            _uiState.update {
                it.copy(
                    book = freshBook,
                    currentPageIndex = clampedPage,
                    currentChapterIndex = 0,
                    currentParagraphIndex = clampedPage,
                    progressPercent = freshBook.progressPercent
                )
            }
        } else if (state.pages.isNotEmpty()) {
            val targetPage = ReaderPaginator.findPageIndexForPosition(
                pages = state.pages,
                chapterIndex = validChapter,
                paragraphIndex = validOffset,
                charOffset = validOffset
            )
            val targetP = state.pages.getOrNull(targetPage)
            val computedPct = if (state.pages.size <= 1) {
                100f
            } else {
                ((targetPage + 1).toFloat() / state.pages.size.toFloat() * 100f).coerceIn(0f, 100f)
            }
            _uiState.update {
                it.copy(
                    book = freshBook,
                    currentPageIndex = targetPage,
                    currentChapterIndex = targetP?.chapterIndex ?: validChapter,
                    currentParagraphIndex = targetP?.startParagraphIndex ?: validOffset,
                    currentCharOffset = targetP?.startCharInChapter ?: validOffset,
                    progressPercent = computedPct
                )
            }
            sessionTracker.onPageAnchorUpdated(targetPage, ReadingSessionTracker.countWordsInPage(targetP))
        } else {
            _uiState.update {
                it.copy(
                    book = freshBook,
                    currentChapterIndex = validChapter,
                    currentParagraphIndex = validOffset,
                    currentCharOffset = validOffset,
                    progressPercent = freshBook.progressPercent
                )
            }
        }

        updateCachedBookProgressInSnapshot(
            bookId = freshBook.id,
            chapterIndex = freshBook.currentChapter,
            offset = freshBook.currentOffset,
            progressPercent = freshBook.progressPercent,
            isFinished = freshBook.isFinished,
            lastReadAt = freshBook.lastReadAt ?: System.currentTimeMillis()
        )
    }

    fun openBook(book: BookItem, allLibraryBooks: List<BookItem>) {
        bookmarkObserverJob?.cancel()
        highlightObserverJob?.cancel()
        progressPersistJob?.cancel()
        paginationJob?.cancel()
        hasUserNavigatedInCurrentBook = false
        hasPendingProgressWrite = false

        val currentRestoreGen = preferences.currentBackupRestoreGeneration()
        val restoreOccurred = currentRestoreGen != lastSeenRestoreGeneration
        if (restoreOccurred) {
            lastSeenRestoreGeneration = currentRestoreGen
        }

        val existingState = _uiState.value
        val cachedBook = if (restoreOccurred) null else preferences.loadCachedLibrarySnapshot()?.books?.firstOrNull { it.id == book.id }
        val resolvedBook = if (restoreOccurred) {
            book
        } else {
            selectFresherBookProgress(
                primary = book,
                existingState.book,
                cachedBook
            )
        }

        // Record that this book is actively open in the Reader so cold-start reopens here
        preferences.setLastOpenBookId(resolvedBook.id)

        sessionTracker.openBook(
            bookHash = resolvedBook.fileHash,
            bookTitle = resolvedBook.title,
            bookAuthor = resolvedBook.author,
            initialPageIndex = if (resolvedBook.format == BookFormat.PDF) resolvedBook.currentOffset.coerceAtLeast(0) else -1,
            initialPageWordCount = 0,
            isInitiallyFinished = resolvedBook.isFinished || resolvedBook.progressPercent >= ReadingSessionTracker.COMPLETION_THRESHOLD_PERCENT
        )

        val app = getApplication<Application>()
        val currentSettings = preferences.readerSettings.value
        val nextInSeries = ReaderPaginator.findNextBookInSeries(resolvedBook, allLibraryBooks)

        // Check if this book is already active in _uiState or cached in RecentBookCache for 0ms resume
        val inMemoryParsed = if (existingState.book?.fileHash == resolvedBook.fileHash && existingState.chapters.isNotEmpty()) {
            com.librilux.app.domain.model.ParsedBookContent(chapters = existingState.chapters)
        } else {
            RecentBookCache.getOrLoadCachedChapters(app, resolvedBook.fileHash)
        }

        if (inMemoryParsed != null && inMemoryParsed.chapters.isNotEmpty() && resolvedBook.format != BookFormat.PDF) {
            val validChapter = resolvedBook.currentChapter.coerceIn(0, (inMemoryParsed.chapters.size - 1).coerceAtLeast(0))
            val validOffset = resolvedBook.currentOffset.coerceAtLeast(0)
            // `pages` is intentionally left empty: pagination depends on the on-screen viewport,
            // which only exists after the first composition. Reusing pages measured for a different
            // viewport made the reader paint text at one layout and then visibly re-flow/resize it
            // once the real pagination pass landed. Empty pages keep the loading state up until
            // [onViewportAndStyleReady] has produced the layout that is actually rendered.
            _uiState.update {
                ReaderUiState(
                    book = resolvedBook,
                    isLoading = false,
                    settings = currentSettings,
                    chapters = inMemoryParsed.chapters,
                    pages = emptyList(),
                    currentPageIndex = 0,
                    currentChapterIndex = validChapter,
                    currentParagraphIndex = validOffset,
                    currentCharOffset = validOffset,
                    progressPercent = resolvedBook.progressPercent,
                    bookmarks = if (!restoreOccurred && existingState.book?.fileHash == resolvedBook.fileHash) existingState.bookmarks else emptyList(),
                    highlights = if (!restoreOccurred && existingState.book?.fileHash == resolvedBook.fileHash) existingState.highlights else emptyList(),
                    nextBookInSeries = nextInSeries,
                    showSeriesCompletionPrompt = false,
                    avgReadingWpm = existingState.avgReadingWpm
                )
            }

            // If loaded from persisted snapshot rather than live memory, warm embedded images in background
            if (RecentBookCache.getMemoryParsedContent(resolvedBook.fileHash) == null) {
                RecentBookCache.preloadBookInBackground(app, resolvedBook)
            }
        } else {
            _uiState.update {
                ReaderUiState(
                    book = resolvedBook,
                    isLoading = true,
                    settings = currentSettings,
                    currentChapterIndex = resolvedBook.currentChapter.coerceAtLeast(0),
                    currentParagraphIndex = resolvedBook.currentOffset.coerceAtLeast(0),
                    currentCharOffset = resolvedBook.currentOffset.coerceAtLeast(0),
                    progressPercent = resolvedBook.progressPercent,
                    nextBookInSeries = nextInSeries,
                    showSeriesCompletionPrompt = false,
                    avgReadingWpm = existingState.avgReadingWpm
                )
            }
        }

        bookmarkObserverJob = viewModelScope.launch {
            readerDataDao.observeBookmarksForBook(resolvedBook.fileHash).collectLatest { list ->
                _uiState.update { it.copy(bookmarks = list) }
            }
        }

        highlightObserverJob = viewModelScope.launch {
            readerDataDao.observeHighlightsForBook(resolvedBook.fileHash).collectLatest { list ->
                _uiState.update { it.copy(highlights = list) }
            }
        }

        if (resolvedBook.format == BookFormat.PDF) {
            val savedPage = resolvedBook.currentOffset.coerceAtLeast(0)
            val total = resolvedBook.totalLocations.coerceAtLeast(1)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    pdfPageCount = total,
                    currentPageIndex = savedPage.coerceAtMost(total - 1),
                    currentChapterIndex = 0,
                    currentParagraphIndex = savedPage
                )
            }
            return
        }

        if (inMemoryParsed != null && inMemoryParsed.chapters.isNotEmpty()) {
            // Already populated synchronously from cache above
            return
        }

        viewModelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                BookContentParser.parseBookContent(
                    contentResolver = app.contentResolver,
                    uri = Uri.parse(resolvedBook.fileUri),
                    format = resolvedBook.format,
                    fallbackTitle = resolvedBook.title
                )
            }

            if (parsed.errorMessage != null && parsed.chapters.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isDrmProtected = parsed.isDrmProtected,
                        errorMessage = parsed.errorMessage
                    )
                }
                return@launch
            }

            RecentBookCache.putParsedContent(app, resolvedBook.fileHash, parsed, persistAsMostRecent = true)

            val latestBook = _uiState.value.book?.takeIf { it.id == resolvedBook.id } ?: resolvedBook
            val validChapter = latestBook.currentChapter.coerceIn(0, (parsed.chapters.size - 1).coerceAtLeast(0))
            val validOffset = latestBook.currentOffset.coerceAtLeast(0)

            _uiState.update {
                it.copy(
                    isLoading = false,
                    chapters = parsed.chapters,
                    currentChapterIndex = validChapter,
                    currentParagraphIndex = validOffset,
                    currentCharOffset = validOffset
                )
            }
        }
    }

    /**
     * Called when the user explicitly closes the Reader to return to the Library.
     * Clears `lastOpenBookId` so the next app launch opens to the Library.
     */
    fun onExitReaderToLibrary() {
        preferences.setLastOpenBookId(null)
        statsTickJob?.cancel()
        statsTickJob = null
        sessionTracker.closeBook()
        flushPendingProgressNow()
    }

    override fun onCleared() {
        statsTickJob?.cancel()
        sessionTracker.closeBook()
        flushPendingProgressNow(onlyIfPending = true)
        super.onCleared()
    }

    /**
     * Performs pixel-accurate dynamic pagination using Compose's [TextMeasurer] and exact
     * reading box dimensions (`usableWidthPx`, `usableHeightPx`).
     * Reuses cached pages from [RecentBookCache] when available, or performs an instant
     * active-chapter-first measurement followed by full-book measurement in the background.
     */
    fun onViewportAndStyleReady(
        settings: ReaderSettings,
        textMeasurer: TextMeasurer,
        bodyFirstLineStyle: TextStyle,
        bodyContinuationStyle: TextStyle,
        headingStyle: TextStyle,
        subheadingStyle: TextStyle,
        usableWidthPx: Int,
        usableHeightPx: Int,
        paraGapPx: Int,
        headingBottomPadPx: Int
    ) {
        val state = _uiState.value
        val book = state.book ?: return
        val chapters = state.chapters
        if (chapters.isEmpty() || usableWidthPx <= 50 || usableHeightPx <= 50) return

        val layoutKey = PaginationLayoutKey.from(
            fileHash = book.fileHash,
            settings = settings,
            usableWidthPx = usableWidthPx,
            usableHeightPx = usableHeightPx
        )

        val exactCached = RecentBookCache.getCachedPages(layoutKey)
        if (exactCached != null) {
            if (state.pages !== exactCached) {
                val targetPage = ReaderPaginator.findPageIndexForPosition(
                    pages = exactCached,
                    chapterIndex = state.currentChapterIndex,
                    paragraphIndex = state.currentParagraphIndex,
                    charOffset = state.currentCharOffset
                )
                val targetP = exactCached.getOrNull(targetPage)
                val computedPct = if (exactCached.size <= 1) {
                    100f
                } else {
                    ((targetPage + 1).toFloat() / exactCached.size.toFloat() * 100f).coerceIn(0f, 100f)
                }
                _uiState.update {
                    it.copy(
                        settings = settings,
                        pages = exactCached,
                        paginationKey = layoutKey,
                        currentPageIndex = targetPage,
                        currentParagraphIndex = targetP?.startParagraphIndex ?: it.currentParagraphIndex,
                        currentCharOffset = targetP?.startCharInChapter ?: it.currentCharOffset,
                        progressPercent = computedPct
                    )
                }
                sessionTracker.onPageAnchorUpdated(targetPage, ReadingSessionTracker.countWordsInPage(targetP))
            } else if (state.paginationKey != layoutKey) {
                _uiState.update { it.copy(paginationKey = layoutKey) }
            }
            return
        }

        paginationJob?.cancel()
        paginationJob = viewModelScope.launch {
            val curChap = _uiState.value.currentChapterIndex
            val curPara = _uiState.value.currentParagraphIndex
            val curChar = _uiState.value.currentCharOffset

            // Fast first pass: if pages are currently empty and book has multiple chapters,
            // measure only the active chapter & neighbors first (~3ms) so the screen renders immediately!
            if (_uiState.value.pages.isEmpty() && chapters.size > 3) {
                val activeWindow = setOf(
                    (curChap - 1).coerceAtLeast(0),
                    curChap,
                    (curChap + 1).coerceAtMost(chapters.lastIndex)
                )
                val quickPages = withContext(Dispatchers.Default) {
                    ReaderPaginator.paginateWithMeasurer(
                        chapters = chapters,
                        textMeasurer = textMeasurer,
                        bodyFirstLineStyle = bodyFirstLineStyle,
                        bodyContinuationStyle = bodyContinuationStyle,
                        headingStyle = headingStyle,
                        subheadingStyle = subheadingStyle,
                        usableWidthPx = usableWidthPx,
                        usableHeightPx = usableHeightPx,
                        paraGapPx = paraGapPx,
                        headingBottomPadPx = headingBottomPadPx,
                        breakParagraphsAcrossPages = settings.breakParagraphsAcrossPages,
                        exactChapterIndices = activeWindow
                    )
                }
                val quickTarget = ReaderPaginator.findPageIndexForPosition(
                    pages = quickPages,
                    chapterIndex = curChap,
                    paragraphIndex = curPara,
                    charOffset = curChar
                )
                val quickP = quickPages.getOrNull(quickTarget)
                val quickPct = if (quickPages.size <= 1) {
                    100f
                } else {
                    ((quickTarget + 1).toFloat() / quickPages.size.toFloat() * 100f).coerceIn(0f, 100f)
                }
                _uiState.update {
                    it.copy(
                        settings = settings,
                        pages = quickPages,
                        paginationKey = layoutKey,
                        currentPageIndex = quickTarget,
                        currentParagraphIndex = quickP?.startParagraphIndex ?: it.currentParagraphIndex,
                        currentCharOffset = quickP?.startCharInChapter ?: it.currentCharOffset,
                        progressPercent = quickPct
                    )
                }
                sessionTracker.onPageAnchorUpdated(quickTarget, ReadingSessionTracker.countWordsInPage(quickP))
            }

            // Full-book pass in background
            val pages = withContext(Dispatchers.Default) {
                ReaderPaginator.paginateWithMeasurer(
                    chapters = chapters,
                    textMeasurer = textMeasurer,
                    bodyFirstLineStyle = bodyFirstLineStyle,
                    bodyContinuationStyle = bodyContinuationStyle,
                    headingStyle = headingStyle,
                    subheadingStyle = subheadingStyle,
                    usableWidthPx = usableWidthPx,
                    usableHeightPx = usableHeightPx,
                    paraGapPx = paraGapPx,
                    headingBottomPadPx = headingBottomPadPx,
                    breakParagraphsAcrossPages = settings.breakParagraphsAcrossPages,
                    exactChapterIndices = null
                )
            }
            RecentBookCache.putCachedPages(layoutKey, pages)

            val latestChap = _uiState.value.currentChapterIndex
            val latestPara = _uiState.value.currentParagraphIndex
            val latestChar = _uiState.value.currentCharOffset
            val targetPage = ReaderPaginator.findPageIndexForPosition(
                pages = pages,
                chapterIndex = latestChap,
                paragraphIndex = latestPara,
                charOffset = latestChar
            )
            val finalP = pages.getOrNull(targetPage)
            val computedPct = if (pages.size <= 1) {
                100f
            } else {
                ((targetPage + 1).toFloat() / pages.size.toFloat() * 100f).coerceIn(0f, 100f)
            }
            _uiState.update {
                it.copy(
                    settings = settings,
                    pages = pages,
                    paginationKey = layoutKey,
                    currentPageIndex = targetPage,
                    currentParagraphIndex = finalP?.startParagraphIndex ?: it.currentParagraphIndex,
                    currentCharOffset = finalP?.startCharInChapter ?: it.currentCharOffset,
                    progressPercent = computedPct
                )
            }
            sessionTracker.onPageAnchorUpdated(targetPage, ReadingSessionTracker.countWordsInPage(finalP))
        }
    }

    /**
     * Called when the user settles on [pageIndex] in Paged mode.
     */
    fun onPageChanged(pageIndex: Int, isJump: Boolean = false) {
        val state = _uiState.value
        val pages = state.pages
        if (pages.isEmpty()) return
        hasUserNavigatedInCurrentBook = true
        val clamped = pageIndex.coerceIn(0, pages.lastIndex)
        val page = pages[clamped]

        val pct = if (pages.size <= 1) {
            100f
        } else {
            ((clamped + 1).toFloat() / pages.size.toFloat() * 100f).coerceIn(0f, 100f)
        }

        val pageWords = ReadingSessionTracker.countWordsInPage(page)
        if (isJump) {
            sessionTracker.onJumpToPosition(clamped, pageWords)
        } else {
            sessionTracker.onSequentialPageChanged(clamped, pageWords)
        }
        sessionTracker.onProgressUpdated(pct, viaJump = isJump)

        val isAtEnd = clamped == pages.lastIndex
        val returnTarget = state.returnTarget
        val updatedReturnTarget = if (returnTarget != null && clamped == returnTarget.pageIndex) {
            null
        } else {
            returnTarget
        }
        _uiState.update {
            it.copy(
                currentPageIndex = clamped,
                currentChapterIndex = page.chapterIndex,
                currentParagraphIndex = page.startParagraphIndex,
                currentCharOffset = page.startCharInChapter,
                progressPercent = pct,
                showSeriesCompletionPrompt = isAtEnd && it.nextBookInSeries != null,
                returnTarget = updatedReturnTarget
            )
        }

        persistReadingProgressDebounced(
            chapterIndex = page.chapterIndex,
            offset = page.startCharInChapter,
            progressPercent = pct
        )
    }

    /**
     * Called when the user scrolls in Infinite Scroll mode.
     */
    fun onInfiniteScrollPositionChanged(
        chapterIndex: Int,
        paragraphIndex: Int,
        charOffset: Int,
        overallProgressPercent: Float,
        isAtEnd: Boolean
    ) {
        val state = _uiState.value
        if (chapterIndex != state.currentChapterIndex || charOffset != state.currentCharOffset) {
            hasUserNavigatedInCurrentBook = true
        }
        val targetPage = ReaderPaginator.findPageIndexForPosition(
            pages = state.pages,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex,
            charOffset = charOffset
        )
        val clampedPct = overallProgressPercent.coerceIn(0f, 100f)

        val pageWords = ReadingSessionTracker.countWordsInPage(state.pages.getOrNull(targetPage))
        sessionTracker.onSequentialPageChanged(targetPage, pageWords)
        sessionTracker.onProgressUpdated(clampedPct, viaJump = false)

        _uiState.update {
            it.copy(
                currentPageIndex = targetPage,
                currentChapterIndex = chapterIndex,
                currentParagraphIndex = paragraphIndex,
                currentCharOffset = charOffset,
                progressPercent = clampedPct,
                showSeriesCompletionPrompt = (isAtEnd || clampedPct >= ReadingSessionTracker.COMPLETION_THRESHOLD_PERCENT) && it.nextBookInSeries != null
            )
        }

        persistReadingProgressDebounced(
            chapterIndex = chapterIndex,
            offset = if (charOffset >= 0) charOffset else paragraphIndex,
            progressPercent = clampedPct
        )
    }

    /**
     * Called when viewing a PDF and the page count or active page changes.
     */
    fun onPdfPageChanged(pageIndex: Int, totalPages: Int, isJump: Boolean = false) {
        val validTotal = totalPages.coerceAtLeast(1)
        val clampedPage = pageIndex.coerceIn(0, validTotal - 1)
        if (clampedPage != _uiState.value.currentPageIndex) {
            hasUserNavigatedInCurrentBook = true
        }
        val pct = if (validTotal <= 1) {
            100f
        } else {
            ((clampedPage + 1).toFloat() / validTotal.toFloat() * 100f).coerceIn(0f, 100f)
        }

        if (isJump) {
            sessionTracker.onJumpToPosition(clampedPage, 0)
        } else {
            sessionTracker.onSequentialPageChanged(clampedPage, 0)
        }
        sessionTracker.onProgressUpdated(pct, viaJump = isJump)

        val isAtEnd = clampedPage == validTotal - 1
        val returnTarget = _uiState.value.returnTarget
        val updatedReturnTarget = if (returnTarget != null && clampedPage == returnTarget.pageIndex) {
            null
        } else {
            returnTarget
        }

        _uiState.update {
            it.copy(
                pdfPageCount = validTotal,
                currentPageIndex = clampedPage,
                currentChapterIndex = 0,
                currentParagraphIndex = clampedPage,
                progressPercent = pct,
                showSeriesCompletionPrompt = isAtEnd && it.nextBookInSeries != null,
                returnTarget = updatedReturnTarget
            )
        }

        persistReadingProgressDebounced(
            chapterIndex = 0,
            offset = clampedPage,
            progressPercent = pct
        )
    }

    /**
     * Jumps directly to a specific `(chapterIndex, paragraphIndex)` from TOC, Bookmarks,
     * Highlights, or Search Results.
     */
    fun jumpToPosition(
        chapterIndex: Int,
        paragraphIndex: Int = 0,
        highlightQuery: String = "",
        recordJump: Boolean = true
    ) {
        val state = _uiState.value
        val priorPageIndex = state.currentPageIndex
        val priorChapter = state.currentChapterIndex
        val priorPara = state.currentParagraphIndex

        if (state.book?.format == BookFormat.PDF) {
            val targetPage = paragraphIndex.coerceIn(0, (state.pdfPageCount - 1).coerceAtLeast(0))
            if (recordJump && targetPage != priorPageIndex) {
                _uiState.update {
                    it.copy(
                        returnTarget = ReaderReturnTarget(
                            pageIndex = priorPageIndex,
                            chapterIndex = priorChapter,
                            paragraphIndex = priorPara,
                            pageNumber = priorPageIndex + 1
                        )
                    )
                }
            }
            onPdfPageChanged(paragraphIndex, state.pdfPageCount, isJump = true)
            return
        }

        val targetPage = ReaderPaginator.findPageIndexForPosition(
            pages = state.pages,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex
        )
        if (recordJump && (targetPage != priorPageIndex || chapterIndex != priorChapter)) {
            _uiState.update {
                it.copy(
                    returnTarget = ReaderReturnTarget(
                        pageIndex = priorPageIndex,
                        chapterIndex = priorChapter,
                        paragraphIndex = priorPara,
                        pageNumber = priorPageIndex + 1
                    )
                )
            }
        }
        _uiState.update { it.copy(activeHighlightQuery = highlightQuery) }
        onPageChanged(targetPage, isJump = true)
    }

    /**
     * Jumps to a highlight, supporting both paragraph-index and chapter-char-offset highlights.
     */
    fun jumpToHighlight(highlight: HighlightEntity) {
        val state = _uiState.value
        val pages = state.pages
        if (pages.isEmpty()) return
        val priorPageIndex = state.currentPageIndex
        val priorChapter = state.currentChapterIndex
        val priorPara = state.currentParagraphIndex

        val targetPage = ReaderPaginator.findPageIndexForHighlight(
            pages = pages,
            chapterIndex = highlight.chapterIndex,
            startOffset = highlight.startOffset,
            endOffset = highlight.endOffset,
            selectedText = highlight.selectedText
        )

        if (targetPage >= 0 && targetPage != priorPageIndex) {
            _uiState.update {
                it.copy(
                    returnTarget = ReaderReturnTarget(
                        pageIndex = priorPageIndex,
                        chapterIndex = priorChapter,
                        paragraphIndex = priorPara,
                        pageNumber = priorPageIndex + 1
                    ),
                    activeHighlightQuery = ""
                )
            }
        } else {
            _uiState.update { it.copy(activeHighlightQuery = "") }
        }
        onPageChanged(targetPage, isJump = true)
    }

    /**
     * Called when the user drags the scrub slider in the bottom HUD.
     */
    fun scrubToPage(pageIndex: Int) {
        val state = _uiState.value
        val priorPageIndex = state.currentPageIndex
        val priorChapter = state.currentChapterIndex
        val priorPara = state.currentParagraphIndex

        if (pageIndex != priorPageIndex) {
            _uiState.update {
                it.copy(
                    returnTarget = ReaderReturnTarget(
                        pageIndex = priorPageIndex,
                        chapterIndex = priorChapter,
                        paragraphIndex = priorPara,
                        pageNumber = priorPageIndex + 1
                    )
                )
            }
        }

        if (state.book?.format == BookFormat.PDF) {
            onPdfPageChanged(pageIndex, state.pdfPageCount, isJump = true)
        } else {
            onPageChanged(pageIndex, isJump = true)
        }
    }

    /**
     * Snaps the user back to the position they were at before their last jump.
     */
    fun returnToPreviousPosition() {
        val target = _uiState.value.returnTarget ?: return
        _uiState.update { it.copy(returnTarget = null) }
        val state = _uiState.value
        if (state.book?.format == BookFormat.PDF) {
            onPdfPageChanged(target.pageIndex, state.pdfPageCount, isJump = true)
        } else {
            jumpToPosition(
                chapterIndex = target.chapterIndex,
                paragraphIndex = target.paragraphIndex,
                recordJump = false
            )
        }
    }

    fun dismissReturnPrompt() {
        _uiState.update { it.copy(returnTarget = null) }
    }

    fun dismissSeriesCompletionPrompt() {
        _uiState.update { it.copy(showSeriesCompletionPrompt = false) }
    }

    // --- Bookmarks ---

    fun toggleBookmarkAtCurrentPosition(note: String? = null) {
        val state = _uiState.value
        val book = state.book ?: return

        val existing = state.bookmarks.firstOrNull { b ->
            b.chapterIndex == state.currentChapterIndex &&
                kotlin.math.abs(b.textOffset - state.currentParagraphIndex) <= 2
        }

        viewModelScope.launch {
            if (existing != null) {
                readerDataDao.deleteBookmarkById(existing.id)
            } else {
                val chapter = state.chapters.getOrNull(state.currentChapterIndex)
                val snippet = chapter?.paragraphs?.getOrNull(state.currentParagraphIndex)
                    ?.take(120)
                    ?: if (book.format == BookFormat.PDF) "PDF Page ${state.currentPageIndex + 1}"
                    else chapter?.title ?: "Bookmark"

                readerDataDao.insertBookmark(
                    BookmarkEntity(
                        bookId = book.id,
                        bookHash = book.fileHash,
                        bookTitle = book.title,
                        bookAuthor = book.author,
                        chapterIndex = state.currentChapterIndex,
                        chapterTitle = state.currentChapterTitle,
                        textOffset = state.currentParagraphIndex,
                        progressPercent = state.progressPercent,
                        snippet = snippet,
                        note = note?.trim()?.takeIf { it.isNotEmpty() }
                    )
                )
            }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch {
            readerDataDao.deleteBookmarkById(bookmarkId)
        }
    }

    // --- Highlights ---

    fun addHighlight(
        chapterIndex: Int,
        startCharInChapter: Int,
        endCharInChapter: Int,
        selectedText: String,
        colorHex: String,
        note: String?
    ) {
        val book = _uiState.value.book ?: return
        val cleanText = selectedText.trim()
        if (cleanText.isEmpty()) return

        sessionTracker.recordHighlightWords(cleanText)

        viewModelScope.launch {
            readerDataDao.insertHighlight(
                HighlightEntity(
                    bookId = book.id,
                    bookHash = book.fileHash,
                    bookTitle = book.title,
                    bookAuthor = book.author,
                    chapterIndex = chapterIndex,
                    startOffset = startCharInChapter,
                    endOffset = endCharInChapter,
                    selectedText = cleanText,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    colorHex = colorHex
                )
            )
        }
    }

    fun updateHighlight(
        highlight: HighlightEntity,
        colorHex: String,
        note: String?
    ) {
        viewModelScope.launch {
            readerDataDao.insertHighlight(
                highlight.copy(
                    colorHex = colorHex,
                    note = note?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
    }

    fun deleteHighlight(highlightId: Long) {
        viewModelScope.launch {
            readerDataDao.deleteHighlightById(highlightId)
        }
    }

    // --- In-Book Search ---

    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        _uiState.update { it.copy(searchQuery = query) }
        val chapters = _uiState.value.chapters
        if (query.trim().length < 2 || chapters.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList(), activeHighlightQuery = "") }
            return
        }

        searchJob = viewModelScope.launch {
            delay(150L)
            val matches = withContext(Dispatchers.Default) {
                ReaderPaginator.searchInChapters(chapters, query)
            }
            if (_uiState.value.searchQuery == query) {
                _uiState.update { it.copy(searchResults = matches) }
            }
        }
    }

    fun clearActiveHighlightQuery() {
        _uiState.update { it.copy(activeHighlightQuery = "") }
    }

    // --- Typography & Reader Settings Controls ---

    fun setReaderThemeMode(mode: ReaderThemeMode) {
        preferences.updateReaderSettings { it.copy(themeMode = mode) }
    }

    fun setScrollMode(mode: ReaderScrollMode) {
        preferences.updateReaderSettings { it.copy(scrollMode = mode) }
    }

    fun setFontFamily(family: ReaderFontFamily) {
        preferences.updateReaderSettings { it.copy(fontFamily = family) }
    }

    fun setFontWeight(weight: ReaderFontWeight) {
        preferences.updateReaderSettings { it.copy(fontWeight = weight) }
    }

    fun setFontSizeSp(sizeSp: Float) {
        preferences.updateReaderSettings { it.copy(fontSizeSp = sizeSp.coerceIn(12f, 32f)) }
    }

    fun setLineHeightMultiplier(multiplier: Float) {
        preferences.updateReaderSettings { it.copy(lineHeightMultiplier = multiplier.coerceIn(1.1f, 2.2f)) }
    }

    fun setParagraphSpacingDp(spacingDp: Int) {
        preferences.updateReaderSettings { it.copy(paragraphSpacingDp = spacingDp.coerceIn(0, 28)) }
    }

    fun setHorizontalMarginDp(marginDp: Int) {
        preferences.updateReaderSettings { it.copy(horizontalMarginDp = marginDp.coerceIn(8, 48)) }
    }

    fun setTopMarginDp(marginDp: Int) {
        preferences.updateReaderSettings { it.copy(topMarginDp = marginDp.coerceIn(0, 64)) }
    }

    fun setBottomMarginDp(marginDp: Int) {
        preferences.updateReaderSettings { it.copy(bottomMarginDp = marginDp.coerceIn(0, 64)) }
    }

    fun setAllMarginsDp(horizontalDp: Int, topDp: Int, bottomDp: Int) {
        preferences.updateReaderSettings {
            it.copy(
                horizontalMarginDp = horizontalDp.coerceIn(8, 48),
                topMarginDp = topDp.coerceIn(0, 64),
                bottomMarginDp = bottomDp.coerceIn(0, 64)
            )
        }
    }

    fun setTextAlign(align: ReaderTextAlign) {
        preferences.updateReaderSettings { it.copy(textAlign = align) }
    }

    fun setHyphenation(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(hyphenation = enabled) }
    }

    fun setFirstLineIndent(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(firstLineIndent = enabled) }
    }

    fun setBreakParagraphsAcrossPages(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(breakParagraphsAcrossPages = enabled) }
    }

    fun setTextColorPreset(preset: ReaderTextColorPreset) {
        preferences.updateReaderSettings { it.copy(textColorPreset = preset) }
    }

    fun setTextBrightnessPercent(percent: Int) {
        preferences.updateReaderSettings { it.copy(textBrightnessPercent = percent.coerceIn(45, 100)) }
    }

    fun setImmersiveFullscreen(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(immersiveFullscreen = enabled) }
    }

    fun setPdfInvertInDarkMode(invert: Boolean) {
        preferences.updateReaderSettings { it.copy(pdfInvertInDarkMode = invert) }
    }

    private fun persistReadingProgressDebounced(
        chapterIndex: Int,
        offset: Int,
        progressPercent: Float
    ) {
        val book = _uiState.value.book ?: return
        val clampedPct = progressPercent.coerceIn(0f, 100f)
        val isFinished = clampedPct >= ReadingSessionTracker.COMPLETION_THRESHOLD_PERCENT
        val now = System.currentTimeMillis()
        hasPendingProgressWrite = true
        updateCachedBookProgressInSnapshot(book.id, chapterIndex, offset, clampedPct, isFinished, now)

        progressPersistJob?.cancel()
        progressPersistJob = viewModelScope.launch {
            delay(400L)
            bookDao.updateReadingProgress(
                bookId = book.id,
                progressPercent = clampedPct,
                currentChapter = chapterIndex,
                currentOffset = offset,
                isFinished = isFinished,
                lastReadAt = now
            )
            hasPendingProgressWrite = false
        }
    }

    private fun flushPendingProgressNow(onlyIfPending: Boolean = false) {
        if (onlyIfPending && !hasPendingProgressWrite) return
        val state = _uiState.value
        val book = state.book ?: return
        if (state.isLoading) return
        if (book.format != BookFormat.PDF && state.chapters.isEmpty()) return

        val clampedPct = state.progressPercent.coerceIn(0f, 100f)
        val isFinished = clampedPct >= ReadingSessionTracker.COMPLETION_THRESHOLD_PERCENT
        val now = System.currentTimeMillis()
        val pages = state.pages
        val page = pages.getOrNull(state.currentPageIndex)
        val offset = if (book.format == BookFormat.PDF) {
            state.currentPageIndex
        } else {
            page?.startCharInChapter ?: state.currentCharOffset
        }
        hasPendingProgressWrite = false
        updateCachedBookProgressInSnapshot(
            bookId = book.id,
            chapterIndex = state.currentChapterIndex,
            offset = offset,
            progressPercent = clampedPct,
            isFinished = isFinished,
            lastReadAt = now
        )
        progressPersistJob?.cancel()
        progressPersistJob = null
        persistScope.launch {
            bookDao.updateReadingProgress(
                bookId = book.id,
                progressPercent = clampedPct,
                currentChapter = state.currentChapterIndex,
                currentOffset = offset,
                isFinished = isFinished,
                lastReadAt = now
            )
        }
    }

    private fun updateCachedBookProgressInSnapshot(
        bookId: Long,
        chapterIndex: Int,
        offset: Int,
        progressPercent: Float,
        isFinished: Boolean,
        lastReadAt: Long
    ) {
        val updatedBook = _uiState.value.book?.copy(
            currentChapter = chapterIndex,
            currentOffset = offset,
            progressPercent = progressPercent,
            isFinished = isFinished,
            lastReadAt = lastReadAt
        )
        if (updatedBook != null) {
            _uiState.update { it.copy(book = updatedBook) }
        }
        val snapshot = preferences.loadCachedLibrarySnapshot() ?: return
        val updatedBooks = snapshot.books.map { item ->
            if (item.id == bookId) {
                item.copy(
                    currentChapter = chapterIndex,
                    currentOffset = offset,
                    progressPercent = progressPercent,
                    isFinished = isFinished,
                    lastReadAt = lastReadAt
                )
            } else {
                item
            }
        }
        preferences.saveCachedLibrarySnapshot(updatedBooks, snapshot.shelves)
    }
}

/**
 * Picks the freshest reading position across [primary] and any [candidates] for the same book ID
 * based on `lastReadAt`, preserving [primary]'s metadata and shelves.
 */
internal fun selectFresherBookProgress(primary: BookItem, vararg candidates: BookItem?): BookItem {
    var best = primary
    for (candidate in candidates) {
        if (candidate == null || candidate.id != primary.id) continue
        val bestTs = best.lastReadAt ?: 0L
        val candTs = candidate.lastReadAt ?: 0L
        if (candTs > bestTs) {
            best = best.copy(
                currentChapter = candidate.currentChapter,
                currentOffset = candidate.currentOffset,
                progressPercent = candidate.progressPercent,
                isFinished = candidate.isFinished,
                lastReadAt = candidate.lastReadAt
            )
        }
    }
    return best
}
