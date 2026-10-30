package com.librilux.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.domain.PageParagraph
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class ReaderSurfacePalette(
    val background: Color,
    val ink: Color,
    val mutedInk: Color,
    val chromeBg: Color,
    val chromeBorder: Color,
    val accent: Color
)

@Composable
private fun rememberReaderPalette(themeMode: ReaderThemeMode): ReaderSurfacePalette {
    val accent = Color(0xFFFF4F00)
    return remember(themeMode) {
        when (themeMode) {
            ReaderThemeMode.DARK -> ReaderSurfacePalette(
                background = Color(0xFF0A0A0A),
                ink = Color(0xFFF4F2EE),
                mutedInk = Color(0xFF8E8E93),
                chromeBg = Color(0xFF141414),
                chromeBorder = Color(0xFF28282B),
                accent = accent
            )
            ReaderThemeMode.OLED -> ReaderSurfacePalette(
                background = Color(0xFF000000),
                ink = Color(0xFFE5E3DF),
                mutedInk = Color(0xFF78787D),
                chromeBg = Color(0xFF0D0D0D),
                chromeBorder = Color(0xFF222225),
                accent = accent
            )
            ReaderThemeMode.LIGHT -> ReaderSurfacePalette(
                background = Color(0xFFF4F2EE),
                ink = Color(0xFF111111),
                mutedInk = Color(0xFF625F59),
                chromeBg = Color(0xFFE8E4DC),
                chromeBorder = Color(0xFFC8C3B8),
                accent = accent
            )
            ReaderThemeMode.SEPIA -> ReaderSurfacePalette(
                background = Color(0xFFEFE6D5),
                ink = Color(0xFF2B251D),
                mutedInk = Color(0xFF6E6252),
                chromeBg = Color(0xFFE3D8C3),
                chromeBorder = Color(0xFFC5B8A1),
                accent = accent
            )
        }
    }
}

@Composable
fun ReaderScreen(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    onBackToLibrary: () -> Unit,
    onOpenNextBookInSeries: (BookItem) -> Unit
) {
    BackHandler(onBack = onBackToLibrary)

    val book = uiState.book ?: return
    val settings = uiState.settings
    val palette = rememberReaderPalette(settings.themeMode)

    var showHud by remember { mutableStateOf(false) }
    var showSettingsModal by remember { mutableStateOf(false) }
    var showNavModal by remember { mutableStateOf(false) }
    var navModalInitialTab by remember { mutableIntStateOf(0) }
    var showSearchModal by remember { mutableStateOf(false) }
    var pendingHighlightTarget by remember { mutableStateOf<PageParagraph?>(null) }

    val isDarkReader = settings.themeMode == ReaderThemeMode.DARK || settings.themeMode == ReaderThemeMode.OLED

    LibriluxTheme(darkTheme = isDarkReader) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            val widthDp = maxWidth.value.toInt()
            val heightDp = maxHeight.value.toInt()

            LaunchedEffect(widthDp, heightDp) {
                viewModel.onViewportMeasured(widthDp, heightDp)
            }

            // 1. Main Reading Viewport
            when {
                uiState.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = palette.accent)
                            Text(
                                text = "Opening ${book.title}...",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.mutedInk
                            )
                        }
                    }
                }

                uiState.errorMessage != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.chromeBg, RoundedCornerShape(2.dp))
                                .border(1.dp, palette.chromeBorder, RoundedCornerShape(2.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (uiState.isDrmProtected) "DRM Protected Book" else "Cannot Open Book",
                                style = MaterialTheme.typography.headlineMedium,
                                color = palette.ink
                            )
                            Text(
                                text = uiState.errorMessage,
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.mutedInk
                            )
                            IndustrialButton(
                                text = "← Back to Library",
                                onClick = onBackToLibrary,
                                isPrimary = true
                            )
                        }
                    }
                }

                book.format == BookFormat.PDF -> {
                    PdfReaderView(
                        fileUri = book.fileUri,
                        scrollMode = settings.scrollMode,
                        currentPageIndex = uiState.currentPageIndex,
                        invertColors = isDarkReader && settings.pdfInvertInDarkMode,
                        backgroundColor = palette.background,
                        accentColor = palette.accent,
                        onPageChanged = viewModel::onPdfPageChanged,
                        onToggleHud = { showHud = !showHud },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                settings.scrollMode == ReaderScrollMode.PAGED -> {
                    ReflowablePagedViewport(
                        uiState = uiState,
                        palette = palette,
                        onPageChanged = viewModel::onPageChanged,
                        onToggleHud = { showHud = !showHud },
                        onLongPressParagraph = { para -> pendingHighlightTarget = para },
                        onOpenNextBook = onOpenNextBookInSeries,
                        onDismissSeriesPrompt = viewModel::dismissSeriesCompletionPrompt
                    )
                }

                else -> {
                    ReflowableInfiniteScrollViewport(
                        uiState = uiState,
                        palette = palette,
                        onPositionChanged = viewModel::onInfiniteScrollPositionChanged,
                        onToggleHud = { showHud = !showHud },
                        onLongPressParagraph = { para -> pendingHighlightTarget = para },
                        onOpenNextBook = onOpenNextBookInSeries,
                        onDismissSeriesPrompt = viewModel::dismissSeriesCompletionPrompt
                    )
                }
            }

            // 2. Always-visible subtle footer status strip when HUD is hidden
            if (!showHud && !uiState.isLoading && uiState.errorMessage == null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(palette.background.copy(alpha = 0.92f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = settings.horizontalMarginDp.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.currentChapterTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.mutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val pageLabel = if (book.format == BookFormat.PDF) {
                            "${uiState.currentPageIndex + 1}/${uiState.pdfPageCount} • ${uiState.progressPercent.roundToInt()}%"
                        } else if (settings.scrollMode == ReaderScrollMode.PAGED && uiState.pages.isNotEmpty()) {
                            "${uiState.currentPageIndex + 1}/${uiState.pages.size} • ${uiState.progressPercent.roundToInt()}%"
                        } else {
                            "${uiState.progressPercent.roundToInt()}%"
                        }
                        Text(
                            text = pageLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.mutedInk
                        )
                    }
                    IndustrialProgressBar(
                        progressPercent = uiState.progressPercent,
                        height = 2.dp
                    )
                }
            }

            // 3. Seamless Series Completion Floating Prompt (in Paged / PDF mode when reaching end)
            if (uiState.showSeriesCompletionPrompt &&
                uiState.nextBookInSeries != null &&
                settings.scrollMode == ReaderScrollMode.PAGED
            ) {
                SeriesCompletionBanner(
                    nextBook = uiState.nextBookInSeries,
                    onOpenNextBook = onOpenNextBookInSeries,
                    onDismiss = viewModel::dismissSeriesCompletionPrompt,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = if (showHud) 110.dp else 28.dp)
                )
            }

            // 4. Collapsible Top & Bottom Reader HUD
            AnimatedVisibility(
                visible = showHud,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                ReaderTopHudBar(
                    bookTitle = book.title,
                    chapterTitle = uiState.currentChapterTitle,
                    isBookmarked = uiState.isCurrentPositionBookmarked,
                    isPdf = book.format == BookFormat.PDF,
                    palette = palette,
                    onBack = onBackToLibrary,
                    onToggleBookmark = { viewModel.toggleBookmarkAtCurrentPosition() },
                    onOpenSearch = { showSearchModal = true },
                    onOpenContents = {
                        navModalInitialTab = 0
                        showNavModal = true
                    },
                    onOpenSettings = { showSettingsModal = true }
                )
            }

            AnimatedVisibility(
                visible = showHud,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                ReaderBottomHudBar(
                    uiState = uiState,
                    palette = palette,
                    onScrubToPage = { pageIdx ->
                        if (book.format == BookFormat.PDF) {
                            viewModel.onPdfPageChanged(pageIdx, uiState.pdfPageCount)
                        } else {
                            viewModel.onPageChanged(pageIdx)
                        }
                    },
                    onPreviousChapter = {
                        val prev = (uiState.currentChapterIndex - 1).coerceAtLeast(0)
                        viewModel.jumpToPosition(prev, 0)
                    },
                    onNextChapter = {
                        val next = (uiState.currentChapterIndex + 1)
                            .coerceAtMost((uiState.chapters.size - 1).coerceAtLeast(0))
                        viewModel.jumpToPosition(next, 0)
                    }
                )
            }
        }

        // --- Modals ---

        if (showSettingsModal) {
            ReaderSettingsModal(
                settings = settings,
                isPdf = book.format == BookFormat.PDF,
                onDismiss = { showSettingsModal = false },
                onSelectTheme = viewModel::setReaderThemeMode,
                onSelectScrollMode = viewModel::setScrollMode,
                onSelectFontFamily = viewModel::setFontFamily,
                onSelectFontWeight = viewModel::setFontWeight,
                onChangeFontSize = viewModel::setFontSizeSp,
                onChangeLineHeight = viewModel::setLineHeightMultiplier,
                onChangeParagraphSpacing = viewModel::setParagraphSpacingDp,
                onChangeMargins = viewModel::setHorizontalMarginDp,
                onSelectTextAlign = viewModel::setTextAlign,
                onToggleHyphenation = viewModel::setHyphenation,
                onTogglePdfInvert = viewModel::setPdfInvertInDarkMode
            )
        }

        if (showNavModal) {
            ReaderNavigationModal(
                chapters = uiState.chapters,
                currentChapterIndex = uiState.currentChapterIndex,
                bookmarks = uiState.bookmarks,
                highlights = uiState.highlights,
                initialTab = navModalInitialTab,
                onDismiss = { showNavModal = false },
                onSelectChapter = { chapIdx ->
                    viewModel.jumpToPosition(chapIdx, 0)
                    showHud = false
                },
                onSelectBookmark = { bm ->
                    viewModel.jumpToPosition(bm.chapterIndex, bm.textOffset)
                    showHud = false
                },
                onDeleteBookmark = viewModel::deleteBookmark,
                onSelectHighlight = { hl ->
                    viewModel.jumpToPosition(hl.chapterIndex, hl.startOffset)
                    showHud = false
                },
                onDeleteHighlight = viewModel::deleteHighlight
            )
        }

        if (showSearchModal) {
            ReaderSearchModal(
                query = uiState.searchQuery,
                results = uiState.searchResults,
                onQueryChange = viewModel::updateSearchQuery,
                onSelectResult = { match ->
                    viewModel.jumpToPosition(
                        chapterIndex = match.chapterIndex,
                        paragraphIndex = match.paragraphIndex,
                        highlightQuery = match.matchQuery
                    )
                    showHud = false
                },
                onDismiss = { showSearchModal = false }
            )
        }

        val highlightTarget = pendingHighlightTarget
        if (highlightTarget != null) {
            CreateHighlightDialog(
                chapterIndex = highlightTarget.chapterIndex,
                paragraphIndex = highlightTarget.paragraphIndex,
                initialText = highlightTarget.text,
                onDismiss = { pendingHighlightTarget = null },
                onConfirmHighlight = { selectedText, colorHex, note ->
                    viewModel.addHighlight(
                        chapterIndex = highlightTarget.chapterIndex,
                        paragraphIndex = highlightTarget.paragraphIndex,
                        selectedText = selectedText,
                        colorHex = colorHex,
                        note = note
                    )
                    pendingHighlightTarget = null
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowablePagedViewport(
    uiState: ReaderUiState,
    palette: ReaderSurfacePalette,
    onPageChanged: (Int) -> Unit,
    onToggleHud: () -> Unit,
    onLongPressParagraph: (PageParagraph) -> Unit,
    onOpenNextBook: (BookItem) -> Unit,
    onDismissSeriesPrompt: () -> Unit
) {
    val pages = uiState.pages
    if (pages.isEmpty()) return

    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = uiState.currentPageIndex.coerceIn(0, pages.lastIndex),
        pageCount = { pages.size }
    )

    LaunchedEffect(uiState.currentPageIndex, pages.size) {
        val target = uiState.currentPageIndex.coerceIn(0, pages.lastIndex)
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(pagerState, pages.size) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { pageIdx ->
                onPageChanged(pageIdx)
            }
    }

    val bodyTextStyle = rememberReaderBodyTextStyle(uiState.settings, palette.ink)
    val headingTextStyle = rememberReaderHeadingTextStyle(uiState.settings, palette.ink)

    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(pages.size) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    when {
                        offset.x < w * 0.25f -> {
                            if (pagerState.currentPage > 0) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                            }
                        }
                        offset.x > w * 0.75f -> {
                            if (pagerState.currentPage + 1 < pages.size) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            }
                        }
                        else -> onToggleHud()
                    }
                }
            }
    ) { pageIdx ->
        val page = pages[pageIdx]
        val chapterHighlights = remember(uiState.highlights, page.chapterIndex) {
            uiState.highlights.filter { it.chapterIndex == page.chapterIndex }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = uiState.settings.horizontalMarginDp.dp,
                    end = uiState.settings.horizontalMarginDp.dp,
                    top = 20.dp,
                    bottom = 32.dp
                ),
            verticalArrangement = Arrangement.spacedBy(uiState.settings.paragraphSpacingDp.dp)
        ) {
            page.paragraphs.forEach { para ->
                if (para.isChapterTitle) {
                    Text(
                        text = para.text,
                        style = headingTextStyle,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                } else {
                    val annotated = rememberHighlightedParagraph(
                        text = para.text,
                        paragraphIndex = para.paragraphIndex,
                        chapterHighlights = chapterHighlights,
                        activeSearchQuery = uiState.activeHighlightQuery
                    )
                    Text(
                        text = annotated,
                        style = bodyTextStyle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onToggleHud() },
                                onLongClick = { onLongPressParagraph(para) }
                            )
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowableInfiniteScrollViewport(
    uiState: ReaderUiState,
    palette: ReaderSurfacePalette,
    onPositionChanged: (chapterIndex: Int, paragraphIndex: Int, progressPct: Float, isAtEnd: Boolean) -> Unit,
    onToggleHud: () -> Unit,
    onLongPressParagraph: (PageParagraph) -> Unit,
    onOpenNextBook: (BookItem) -> Unit,
    onDismissSeriesPrompt: () -> Unit
) {
    // Flatten all chapters into a list of PageParagraph items so LazyColumn scrolls seamlessly
    val flatItems = remember(uiState.chapters) {
        buildList {
            for (chapter in uiState.chapters) {
                add(
                    PageParagraph(
                        chapterIndex = chapter.index,
                        paragraphIndex = 0,
                        text = chapter.title,
                        isChapterTitle = true
                    )
                )
                for ((pIdx, text) in chapter.paragraphs.withIndex()) {
                    if (pIdx == 0 && text.equals(chapter.title, ignoreCase = true)) continue
                    add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = text,
                            isChapterTitle = false
                        )
                    )
                }
            }
        }
    }

    if (flatItems.isEmpty()) return

    val initialListIndex = remember(flatItems) {
        flatItems.indexOfFirst {
            it.chapterIndex == uiState.currentChapterIndex &&
                it.paragraphIndex >= uiState.currentParagraphIndex
        }.coerceAtLeast(0)
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialListIndex)

    // Scroll when user jumps via TOC, Bookmark, Highlight, or Search
    var lastJumpedChapter by remember { mutableIntStateOf(uiState.currentChapterIndex) }
    var lastJumpedPara by remember { mutableIntStateOf(uiState.currentParagraphIndex) }

    LaunchedEffect(uiState.currentChapterIndex, uiState.currentParagraphIndex) {
        if (kotlin.math.abs(uiState.currentChapterIndex - lastJumpedChapter) > 0 ||
            kotlin.math.abs(uiState.currentParagraphIndex - lastJumpedPara) > 6
        ) {
            val idx = flatItems.indexOfFirst {
                it.chapterIndex == uiState.currentChapterIndex &&
                    it.paragraphIndex >= uiState.currentParagraphIndex
            }
            if (idx >= 0 && !listState.isScrollInProgress) {
                listState.scrollToItem(idx)
            }
        }
    }

    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }

    LaunchedEffect(listState, flatItems.size) {
        snapshotFlow { listState.firstVisibleItemIndex to !listState.canScrollForward }
            .distinctUntilChanged()
            .collect { (firstIdx, atBottom) ->
                val item = flatItems.getOrNull(firstIdx) ?: return@collect
                lastJumpedChapter = item.chapterIndex
                lastJumpedPara = item.paragraphIndex
                val pct = if (atBottom || flatItems.size <= 1) {
                    100f
                } else {
                    ((firstIdx + 1).toFloat() / flatItems.size.toFloat() * 100f).coerceIn(0f, 100f)
                }
                onPositionChanged(item.chapterIndex, item.paragraphIndex, pct, atBottom)
            }
    }

    val bodyTextStyle = rememberReaderBodyTextStyle(uiState.settings, palette.ink)
    val headingTextStyle = rememberReaderHeadingTextStyle(uiState.settings, palette.ink)

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = uiState.settings.horizontalMarginDp.dp,
            end = uiState.settings.horizontalMarginDp.dp,
            top = 24.dp,
            bottom = 64.dp
        ),
        verticalArrangement = Arrangement.spacedBy(uiState.settings.paragraphSpacingDp.dp),
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onToggleHud
            )
    ) {
        items(
            items = flatItems,
            key = { "${it.chapterIndex}_${it.paragraphIndex}_${it.isChapterTitle}" }
        ) { para ->
            if (para.isChapterTitle) {
                Column(modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)) {
                    Text(
                        text = para.text,
                        style = headingTextStyle
                    )
                }
            } else {
                val chapterHighlights = uiState.highlights.filter { it.chapterIndex == para.chapterIndex }
                val annotated = rememberHighlightedParagraph(
                    text = para.text,
                    paragraphIndex = para.paragraphIndex,
                    chapterHighlights = chapterHighlights,
                    activeSearchQuery = uiState.activeHighlightQuery
                )
                Text(
                    text = annotated,
                    style = bodyTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onToggleHud() },
                            onLongClick = { onLongPressParagraph(para) }
                        )
                )
            }
        }

        // Seamless Series Reading Card at the end of the book in Infinite Scroll mode
        val nextBook = uiState.nextBookInSeries
        if (nextBook != null) {
            item(key = "series_completion_footer") {
                Spacer(modifier = Modifier.height(16.dp))
                SeriesCompletionBanner(
                    nextBook = nextBook,
                    onOpenNextBook = onOpenNextBook,
                    onDismiss = onDismissSeriesPrompt
                )
            }
        }
    }
}

@Composable
private fun ReaderTopHudBar(
    bookTitle: String,
    chapterTitle: String,
    isBookmarked: Boolean,
    isPdf: Boolean,
    palette: ReaderSurfacePalette,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenContents: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.chromeBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                IndustrialButton(
                    text = "←",
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bookTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = chapterTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isPdf) {
                    IndustrialButton(
                        text = "FIND",
                        onClick = onOpenSearch,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                IndustrialButton(
                    text = if (isBookmarked) "★" else "☆",
                    onClick = onToggleBookmark,
                    isPrimary = isBookmarked,
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = "TOC",
                    onClick = onOpenContents,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = "Aa",
                    onClick = onOpenSettings,
                    isPrimary = true,
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.chromeBorder)
        )
    }
}

@Composable
private fun ReaderBottomHudBar(
    uiState: ReaderUiState,
    palette: ReaderSurfacePalette,
    onScrubToPage: (Int) -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit
) {
    val book = uiState.book ?: return
    val totalPages = if (book.format == BookFormat.PDF) {
        uiState.pdfPageCount.coerceAtLeast(1)
    } else {
        uiState.pages.size.coerceAtLeast(1)
    }

    var sliderPage by remember(uiState.currentPageIndex) {
        mutableStateOf(uiState.currentPageIndex.toFloat())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.chromeBg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.chromeBorder)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (book.format != BookFormat.PDF && uiState.chapters.size > 1) {
                    IndustrialButton(
                        text = "← Ch",
                        onClick = onPreviousChapter,
                        enabled = uiState.currentChapterIndex > 0,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.height(1.dp))
                }

                Text(
                    text = "Page ${uiState.currentPageIndex + 1} of $totalPages • ${uiState.progressPercent.roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.ink
                )

                if (book.format != BookFormat.PDF && uiState.chapters.size > 1) {
                    IndustrialButton(
                        text = "Ch →",
                        onClick = onNextChapter,
                        enabled = uiState.currentChapterIndex < uiState.chapters.lastIndex,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.height(1.dp))
                }
            }

            if (totalPages > 1) {
                Slider(
                    value = sliderPage.coerceIn(0f, (totalPages - 1).toFloat()),
                    onValueChange = { sliderPage = it },
                    onValueChangeFinished = { onScrubToPage(sliderPage.roundToInt()) },
                    valueRange = 0f..(totalPages - 1).toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = palette.chromeBorder
                    )
                )
            }
        }
    }
}

@Composable
private fun rememberReaderBodyTextStyle(
    settings: ReaderSettings,
    inkColor: Color
): TextStyle {
    return remember(settings, inkColor) {
        val fontFamily = when (settings.fontFamily) {
            ReaderFontFamily.SERIF -> FontFamily.Serif
            ReaderFontFamily.SANS_SERIF -> FontFamily.SansSerif
            ReaderFontFamily.MONOSPACE -> FontFamily.Monospace
        }
        val fontWeight = when (settings.fontWeight) {
            ReaderFontWeight.REGULAR -> FontWeight.Normal
            ReaderFontWeight.MEDIUM -> FontWeight.Medium
            ReaderFontWeight.BOLD -> FontWeight.Bold
        }
        val textAlign = when (settings.textAlign) {
            ReaderTextAlign.LEFT -> TextAlign.Start
            ReaderTextAlign.JUSTIFY -> TextAlign.Justify
        }
        TextStyle(
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = settings.fontSizeSp.sp,
            lineHeight = (settings.fontSizeSp * settings.lineHeightMultiplier).sp,
            color = inkColor,
            textAlign = textAlign,
            hyphens = if (settings.hyphenation) Hyphens.Auto else Hyphens.None,
            lineBreak = LineBreak.Paragraph
        )
    }
}

@Composable
private fun rememberReaderHeadingTextStyle(
    settings: ReaderSettings,
    inkColor: Color
): TextStyle {
    return remember(settings.fontFamily, settings.fontSizeSp, inkColor) {
        val fontFamily = when (settings.fontFamily) {
            ReaderFontFamily.SERIF -> FontFamily.Serif
            ReaderFontFamily.SANS_SERIF -> FontFamily.SansSerif
            ReaderFontFamily.MONOSPACE -> FontFamily.Monospace
        }
        TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = (settings.fontSizeSp * 1.28f).sp,
            lineHeight = (settings.fontSizeSp * 1.5f).sp,
            color = inkColor
        )
    }
}

@Composable
private fun rememberHighlightedParagraph(
    text: String,
    paragraphIndex: Int,
    chapterHighlights: List<HighlightEntity>,
    activeSearchQuery: String
): AnnotatedString {
    return remember(text, paragraphIndex, chapterHighlights, activeSearchQuery) {
        val matchingHighlights = chapterHighlights.filter {
            it.startOffset == paragraphIndex || text.contains(it.selectedText, ignoreCase = true)
        }
        if (matchingHighlights.isEmpty() && activeSearchQuery.length < 2) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)
                for (hl in matchingHighlights) {
                    val idx = text.indexOf(hl.selectedText, ignoreCase = true)
                    if (idx >= 0) {
                        val hlColor = parseHexColor(hl.colorHex).copy(alpha = 0.35f)
                        addStyle(
                            style = SpanStyle(background = hlColor),
                            start = idx,
                            end = (idx + hl.selectedText.length).coerceAtMost(text.length)
                        )
                    } else if (hl.startOffset == paragraphIndex) {
                        val hlColor = parseHexColor(hl.colorHex).copy(alpha = 0.3f)
                        addStyle(
                            style = SpanStyle(background = hlColor),
                            start = 0,
                            end = text.length
                        )
                    }
                }
                if (activeSearchQuery.length >= 2) {
                    var start = 0
                    while (start < text.length) {
                        val m = text.indexOf(activeSearchQuery, startIndex = start, ignoreCase = true)
                        if (m < 0) break
                        addStyle(
                            style = SpanStyle(
                                background = Color(0xFFFF4F00).copy(alpha = 0.45f),
                                fontWeight = FontWeight.Bold
                            ),
                            start = m,
                            end = (m + activeSearchQuery.length).coerceAtMost(text.length)
                        )
                        start = m + activeSearchQuery.length
                    }
                }
            }
        }
    }
}

