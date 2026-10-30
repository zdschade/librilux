package com.librilux.app.ui.reader

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.parser.BookContentParser
import com.librilux.app.domain.ReaderPage
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val pdfPageCount: Int = 1,
    val progressPercent: Float = 0f,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val highlights: List<HighlightEntity> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<InBookSearchResult> = emptyList(),
    val activeHighlightQuery: String = "",
    val nextBookInSeries: BookItem? = null,
    val showSeriesCompletionPrompt: Boolean = false
) {
    val currentChapterTitle: String
        get() = chapters.getOrNull(currentChapterIndex)?.title
            ?: if (book?.format == BookFormat.PDF) "Page ${currentPageIndex + 1} of $pdfPageCount"
            else book?.title ?: ""

    val isCurrentPositionBookmarked: Boolean
        get() = bookmarks.any { b ->
            b.chapterIndex == currentChapterIndex &&
                kotlin.math.abs(b.textOffset - currentParagraphIndex) <= 2
        }
}

class ReaderViewModel(application: Application) : AndroidViewModel(application) {

    private val database = LibriluxDatabase.getInstance(application)
    private val bookDao = database.bookDao()
    private val readerDataDao = database.readerDataDao()
    private val preferences = AppPreferences(application)

    private val _uiState = MutableStateFlow(
        ReaderUiState(settings = preferences.readerSettings.value)
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var viewportWidthDp: Int = 380
    private var viewportHeightDp: Int = 680
    private var viewportDensity: Float = 2.75f
    private var viewportFontScale: Float = 1.0f

    private var bookmarkObserverJob: Job? = null
    private var highlightObserverJob: Job? = null
    private var progressPersistJob: Job? = null

    init {
        viewModelScope.launch {
            preferences.readerSettings.collectLatest { newSettings ->
                val currentChapters = _uiState.value.chapters
                val curChap = _uiState.value.currentChapterIndex
                val curPara = _uiState.value.currentParagraphIndex
                if (currentChapters.isNotEmpty()) {
                    val repaginated = withContext(Dispatchers.Default) {
                        ReaderPaginator.paginate(
                            chapters = currentChapters,
                            settings = newSettings,
                            viewportWidthDp = viewportWidthDp,
                            viewportHeightDp = viewportHeightDp,
                            density = viewportDensity,
                            fontScale = viewportFontScale
                        )
                    }
                    val targetPage = ReaderPaginator.findPageIndexForPosition(repaginated, curChap, curPara)
                    _uiState.update {
                        it.copy(
                            settings = newSettings,
                            pages = repaginated,
                            currentPageIndex = targetPage
                        )
                    }
                } else {
                    _uiState.update { it.copy(settings = newSettings) }
                }
            }
        }
    }

    fun openBook(book: BookItem, allLibraryBooks: List<BookItem>) {
        bookmarkObserverJob?.cancel()
        highlightObserverJob?.cancel()
        progressPersistJob?.cancel()

        val nextInSeries = ReaderPaginator.findNextBookInSeries(book, allLibraryBooks)

        _uiState.update {
            ReaderUiState(
                book = book,
                isLoading = true,
                settings = preferences.readerSettings.value,
                currentChapterIndex = book.currentChapter.coerceAtLeast(0),
                currentParagraphIndex = book.currentOffset.coerceAtLeast(0),
                progressPercent = book.progressPercent,
                nextBookInSeries = nextInSeries,
                showSeriesCompletionPrompt = false
            )
        }

        // Observe bookmarks for this book's SHA-256 hash
        bookmarkObserverJob = viewModelScope.launch {
            readerDataDao.observeBookmarksForBook(book.fileHash).collectLatest { list ->
                _uiState.update { it.copy(bookmarks = list) }
            }
        }

        // Observe highlights for this book's SHA-256 hash
        highlightObserverJob = viewModelScope.launch {
            readerDataDao.observeHighlightsForBook(book.fileHash).collectLatest { list ->
                _uiState.update { it.copy(highlights = list) }
            }
        }

        if (book.format == BookFormat.PDF) {
            val savedPage = book.currentOffset.coerceAtLeast(0)
            val total = book.totalLocations.coerceAtLeast(1)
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

        viewModelScope.launch {
            val app = getApplication<Application>()
            val parsed = withContext(Dispatchers.IO) {
                BookContentParser.parseBookContent(
                    contentResolver = app.contentResolver,
                    uri = Uri.parse(book.fileUri),
                    format = book.format,
                    fallbackTitle = book.title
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

            val currentSettings = _uiState.value.settings
            val pages = withContext(Dispatchers.Default) {
                ReaderPaginator.paginate(
                    chapters = parsed.chapters,
                    settings = currentSettings,
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    density = viewportDensity,
                    fontScale = viewportFontScale
                )
            }

            val validChapter = book.currentChapter.coerceIn(0, (parsed.chapters.size - 1).coerceAtLeast(0))
            val validPara = book.currentOffset.coerceAtLeast(0)
            val initialPageIdx = ReaderPaginator.findPageIndexForPosition(pages, validChapter, validPara)

            val computedPct = if (pages.size <= 1) {
                100f
            } else {
                ((initialPageIdx + 1).toFloat() / pages.size.toFloat() * 100f).coerceIn(0f, 100f)
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    chapters = parsed.chapters,
                    pages = pages,
                    currentPageIndex = initialPageIdx,
                    currentChapterIndex = validChapter,
                    currentParagraphIndex = validPara,
                    progressPercent = if (book.progressPercent > 0f && initialPageIdx == 0) book.progressPercent else computedPct
                )
            }
        }
    }

    fun onViewportMeasured(
        widthDp: Int,
        heightDp: Int,
        density: Float = 2.75f,
        fontScale: Float = 1.0f
    ) {
        if (widthDp <= 100 || heightDp <= 150) return
        val sameSize = kotlin.math.abs(widthDp - viewportWidthDp) < 6 &&
            kotlin.math.abs(heightDp - viewportHeightDp) < 6 &&
            kotlin.math.abs(density - viewportDensity) < 0.05f &&
            kotlin.math.abs(fontScale - viewportFontScale) < 0.02f
        if (sameSize) return

        viewportWidthDp = widthDp
        viewportHeightDp = heightDp
        viewportDensity = density
        viewportFontScale = fontScale

        val chapters = _uiState.value.chapters
        if (chapters.isEmpty()) return

        viewModelScope.launch {
            val curChap = _uiState.value.currentChapterIndex
            val curPara = _uiState.value.currentParagraphIndex
            val settings = _uiState.value.settings
            val repaginated = withContext(Dispatchers.Default) {
                ReaderPaginator.paginate(
                    chapters = chapters,
                    settings = settings,
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    density = viewportDensity,
                    fontScale = viewportFontScale
                )
            }
            val targetPage = ReaderPaginator.findPageIndexForPosition(repaginated, curChap, curPara)
            _uiState.update {
                it.copy(
                    pages = repaginated,
                    currentPageIndex = targetPage
                )
            }
        }
    }

    /**
     * Called when the user settles on [pageIndex] in Paged mode.
     */
    fun onPageChanged(pageIndex: Int) {
        val state = _uiState.value
        val pages = state.pages
        if (pages.isEmpty()) return
        val clamped = pageIndex.coerceIn(0, pages.lastIndex)
        val page = pages[clamped]

        val pct = if (pages.size <= 1) {
            100f
        } else {
            ((clamped + 1).toFloat() / pages.size.toFloat() * 100f).coerceIn(0f, 100f)
        }

        val isAtEnd = clamped == pages.lastIndex
        _uiState.update {
            it.copy(
                currentPageIndex = clamped,
                currentChapterIndex = page.chapterIndex,
                currentParagraphIndex = page.startParagraphIndex,
                progressPercent = pct,
                showSeriesCompletionPrompt = isAtEnd && it.nextBookInSeries != null
            )
        }

        persistReadingProgressDebounced(
            chapterIndex = page.chapterIndex,
            offset = page.startParagraphIndex,
            progressPercent = pct
        )
    }

    /**
     * Called when the user scrolls in Infinite Scroll mode.
     */
    fun onInfiniteScrollPositionChanged(
        chapterIndex: Int,
        paragraphIndex: Int,
        overallProgressPercent: Float,
        isAtEnd: Boolean
    ) {
        val state = _uiState.value
        val targetPage = ReaderPaginator.findPageIndexForPosition(state.pages, chapterIndex, paragraphIndex)
        val clampedPct = overallProgressPercent.coerceIn(0f, 100f)

        _uiState.update {
            it.copy(
                currentPageIndex = targetPage,
                currentChapterIndex = chapterIndex,
                currentParagraphIndex = paragraphIndex,
                progressPercent = clampedPct,
                showSeriesCompletionPrompt = (isAtEnd || clampedPct >= 99.5f) && it.nextBookInSeries != null
            )
        }

        persistReadingProgressDebounced(
            chapterIndex = chapterIndex,
            offset = paragraphIndex,
            progressPercent = clampedPct
        )
    }

    /**
     * Called when viewing a PDF and the page count or active page changes.
     */
    fun onPdfPageChanged(pageIndex: Int, totalPages: Int) {
        val validTotal = totalPages.coerceAtLeast(1)
        val clampedPage = pageIndex.coerceIn(0, validTotal - 1)
        val pct = if (validTotal <= 1) {
            100f
        } else {
            ((clampedPage + 1).toFloat() / validTotal.toFloat() * 100f).coerceIn(0f, 100f)
        }
        val isAtEnd = clampedPage == validTotal - 1

        _uiState.update {
            it.copy(
                pdfPageCount = validTotal,
                currentPageIndex = clampedPage,
                currentChapterIndex = 0,
                currentParagraphIndex = clampedPage,
                progressPercent = pct,
                showSeriesCompletionPrompt = isAtEnd && it.nextBookInSeries != null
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
        highlightQuery: String = ""
    ) {
        val state = _uiState.value
        if (state.book?.format == BookFormat.PDF) {
            onPdfPageChanged(paragraphIndex, state.pdfPageCount)
            return
        }

        val targetPage = ReaderPaginator.findPageIndexForPosition(
            pages = state.pages,
            chapterIndex = chapterIndex,
            paragraphIndex = paragraphIndex
        )
        _uiState.update { it.copy(activeHighlightQuery = highlightQuery) }
        onPageChanged(targetPage)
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
        paragraphIndex: Int,
        selectedText: String,
        colorHex: String,
        note: String?
    ) {
        val book = _uiState.value.book ?: return
        val cleanText = selectedText.trim()
        if (cleanText.isEmpty()) return

        viewModelScope.launch {
            readerDataDao.insertHighlight(
                HighlightEntity(
                    bookId = book.id,
                    bookHash = book.fileHash,
                    bookTitle = book.title,
                    bookAuthor = book.author,
                    chapterIndex = chapterIndex,
                    startOffset = paragraphIndex,
                    endOffset = paragraphIndex,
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
        _uiState.update { it.copy(searchQuery = query) }
        val chapters = _uiState.value.chapters
        if (query.trim().length < 2 || chapters.isEmpty()) {
            _uiState.update { it.copy(searchResults = emptyList(), activeHighlightQuery = "") }
            return
        }

        viewModelScope.launch {
            val matches = withContext(Dispatchers.Default) {
                ReaderPaginator.searchInChapters(chapters, query)
            }
            _uiState.update { it.copy(searchResults = matches) }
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

    fun setTextAlign(align: ReaderTextAlign) {
        preferences.updateReaderSettings { it.copy(textAlign = align) }
    }

    fun setHyphenation(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(hyphenation = enabled) }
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
        val isFinished = clampedPct >= 99.5f

        progressPersistJob?.cancel()
        progressPersistJob = viewModelScope.launch {
            delay(450L)
            bookDao.updateReadingProgress(
                bookId = book.id,
                progressPercent = clampedPct,
                currentChapter = chapterIndex,
                currentOffset = offset,
                isFinished = isFinished,
                lastReadAt = System.currentTimeMillis()
            )
        }
    }
}
