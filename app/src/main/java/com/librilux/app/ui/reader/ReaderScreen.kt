package com.librilux.app.ui.reader

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.storage.EpubImageCache
import com.librilux.app.domain.PageParagraph
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.InlineStyleSpan
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.RichTextStyles
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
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
    var pendingHighlightSelection by remember { mutableStateOf<PendingHighlightSelection?>(null) }
    var activeManagedHighlight by remember { mutableStateOf<HighlightEntity?>(null) }

    val isDarkReader = settings.themeMode == ReaderThemeMode.DARK || settings.themeMode == ReaderThemeMode.OLED

    LibriluxTheme(darkTheme = isDarkReader) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            val densityObj = LocalDensity.current
            val widthDp = maxWidth.value.toInt()
            val heightDp = maxHeight.value.toInt()
            val density = densityObj.density
            val fontScale = densityObj.fontScale

            LaunchedEffect(widthDp, heightDp, density, fontScale) {
                viewModel.onViewportMeasured(widthDp, heightDp, density, fontScale)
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
                        epubUriString = book.fileUri,
                        viewportHeightDp = heightDp.dp,
                        palette = palette,
                        onPageChanged = viewModel::onPageChanged,
                        onToggleHud = { showHud = !showHud },
                        onSelectTextForHighlight = { selection -> pendingHighlightSelection = selection },
                        onTapExistingHighlight = { hl -> activeManagedHighlight = hl }
                    )
                }

                else -> {
                    ReflowableInfiniteScrollViewport(
                        uiState = uiState,
                        epubUriString = book.fileUri,
                        viewportHeightDp = heightDp.dp,
                        palette = palette,
                        onPositionChanged = viewModel::onInfiniteScrollPositionChanged,
                        onToggleHud = { showHud = !showHud },
                        onSelectTextForHighlight = { selection -> pendingHighlightSelection = selection },
                        onTapExistingHighlight = { hl -> activeManagedHighlight = hl },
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
                        .background(palette.background.copy(alpha = 0.94f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = settings.horizontalMarginDp.dp, vertical = 3.dp),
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

        val highlightSelection = pendingHighlightSelection
        if (highlightSelection != null) {
            CreateHighlightDialog(
                selection = highlightSelection,
                onDismiss = { pendingHighlightSelection = null },
                onConfirmHighlight = { selectedText, colorHex, note ->
                    viewModel.addHighlight(
                        chapterIndex = highlightSelection.chapterIndex,
                        paragraphIndex = highlightSelection.paragraphIndex,
                        selectedText = selectedText,
                        colorHex = colorHex,
                        note = note
                    )
                    pendingHighlightSelection = null
                }
            )
        }

        val managedHighlight = activeManagedHighlight
        if (managedHighlight != null) {
            ManageHighlightDialog(
                highlight = managedHighlight,
                onDismiss = { activeManagedHighlight = null },
                onUpdateHighlight = { colorHex, note ->
                    viewModel.updateHighlight(managedHighlight, colorHex, note)
                    activeManagedHighlight = null
                },
                onDeleteHighlight = {
                    viewModel.deleteHighlight(managedHighlight.id)
                    activeManagedHighlight = null
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowablePagedViewport(
    uiState: ReaderUiState,
    epubUriString: String,
    viewportHeightDp: Dp,
    palette: ReaderSurfacePalette,
    onPageChanged: (Int) -> Unit,
    onToggleHud: () -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit
) {
    val pages = uiState.pages
    if (pages.isEmpty()) return

    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = uiState.currentPageIndex.coerceIn(0, pages.lastIndex),
        pageCount = { pages.size }
    )

    // Sync pager when user jumps via TOC, Search, Bookmark, or Scrub slider
    LaunchedEffect(uiState.currentPageIndex, pages.size) {
        val target = uiState.currentPageIndex.coerceIn(0, pages.lastIndex)
        if (pagerState.settledPage != target && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(target)
        }
    }

    // Observe settledPage (not currentPage mid-swipe!) so page turns never stutter mid-animation
    LaunchedEffect(pagerState, pages.size) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settledIdx ->
                if (settledIdx != uiState.currentPageIndex) {
                    onPageChanged(settledIdx)
                }
            }
    }

    val bodyTextStyle = rememberReaderBodyTextStyle(uiState.settings, palette.ink)
    val headingTextStyle = rememberReaderHeadingTextStyle(uiState.settings, palette.ink)
    val subheadingTextStyle = rememberReaderSubheadingTextStyle(uiState.settings, palette.ink)

    val turnToPrevPage: () -> Unit = {
        val cur = pagerState.currentPage
        if (cur > 0) {
            scope.launch {
                pagerState.animateScrollToPage(cur - 1, animationSpec = tween(durationMillis = 160))
            }
        }
    }
    val turnToNextPage: () -> Unit = {
        val cur = pagerState.currentPage
        if (cur + 1 < pages.size) {
            scope.launch {
                pagerState.animateScrollToPage(cur + 1, animationSpec = tween(durationMillis = 160))
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        key = { pageIdx -> "page_$pageIdx" },
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(pages.size) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    when {
                        offset.x < w * 0.28f -> turnToPrevPage()
                        offset.x > w * 0.72f -> turnToNextPage()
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
                    top = 12.dp,
                    bottom = 26.dp
                ),
            verticalArrangement = Arrangement.spacedBy(uiState.settings.paragraphSpacingDp.dp)
        ) {
            page.paragraphs.forEach { para ->
                when {
                    para.isImage -> {
                        EpubEmbeddedImage(
                            epubUriString = epubUriString,
                            entryPath = para.imageEntryPath ?: "",
                            aspectRatio = para.imageAspectRatio,
                            maxHeightDp = viewportHeightDp * 0.76f,
                            accentColor = palette.accent,
                            onTapZone = { normX ->
                                when {
                                    normX < 0.28f -> turnToPrevPage()
                                    normX > 0.72f -> turnToNextPage()
                                    else -> onToggleHud()
                                }
                            }
                        )
                    }

                    para.isChapterTitle -> {
                        Text(
                            text = para.text,
                            style = headingTextStyle,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }

                    else -> {
                        InteractiveReaderParagraph(
                            para = para,
                            textStyle = if (para.isSubheading) subheadingTextStyle else bodyTextStyle,
                            chapterHighlights = chapterHighlights,
                            activeSearchQuery = uiState.activeHighlightQuery,
                            accentColor = palette.accent,
                            onTapZone = { normX ->
                                when {
                                    normX < 0.28f -> turnToPrevPage()
                                    normX > 0.72f -> turnToNextPage()
                                    else -> onToggleHud()
                                }
                            },
                            onTapExistingHighlight = onTapExistingHighlight,
                            onSelectTextForHighlight = onSelectTextForHighlight
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowableInfiniteScrollViewport(
    uiState: ReaderUiState,
    epubUriString: String,
    viewportHeightDp: Dp,
    palette: ReaderSurfacePalette,
    onPositionChanged: (chapterIndex: Int, paragraphIndex: Int, progressPct: Float, isAtEnd: Boolean) -> Unit,
    onToggleHud: () -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit,
    onOpenNextBook: (BookItem) -> Unit,
    onDismissSeriesPrompt: () -> Unit
) {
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
                val blocks = if (chapter.blocks.isNotEmpty()) {
                    chapter.blocks
                } else {
                    chapter.paragraphs.map { ChapterBlock(text = it) }
                }
                for ((pIdx, block) in blocks.withIndex()) {
                    if (!block.isImage && pIdx == 0 && block.text.equals(chapter.title, ignoreCase = true)) {
                        continue
                    }
                    add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = block.text,
                            spans = block.spans,
                            imageEntryPath = block.imageEntryPath,
                            imageAspectRatio = block.imageAspectRatio,
                            isChapterTitle = false,
                            isSubheading = block.isSubheading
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
    val subheadingTextStyle = rememberReaderSubheadingTextStyle(uiState.settings, palette.ink)

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = uiState.settings.horizontalMarginDp.dp,
            end = uiState.settings.horizontalMarginDp.dp,
            top = 20.dp,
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
            key = { "${it.chapterIndex}_${it.paragraphIndex}_${it.isChapterTitle}_${it.imageEntryPath ?: ""}" }
        ) { para ->
            when {
                para.isImage -> {
                    EpubEmbeddedImage(
                        epubUriString = epubUriString,
                        entryPath = para.imageEntryPath ?: "",
                        aspectRatio = para.imageAspectRatio,
                        maxHeightDp = viewportHeightDp * 0.76f,
                        accentColor = palette.accent,
                        onTapZone = { onToggleHud() }
                    )
                }

                para.isChapterTitle -> {
                    Column(modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)) {
                        Text(
                            text = para.text,
                            style = headingTextStyle
                        )
                    }
                }

                else -> {
                    val chapterHighlights = remember(uiState.highlights, para.chapterIndex) {
                        uiState.highlights.filter { it.chapterIndex == para.chapterIndex }
                    }
                    InteractiveReaderParagraph(
                        para = para,
                        textStyle = if (para.isSubheading) subheadingTextStyle else bodyTextStyle,
                        chapterHighlights = chapterHighlights,
                        activeSearchQuery = uiState.activeHighlightQuery,
                        accentColor = palette.accent,
                        onTapZone = { onToggleHud() },
                        onTapExistingHighlight = onTapExistingHighlight,
                        onSelectTextForHighlight = onSelectTextForHighlight
                    )
                }
            }
        }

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

/**
 * Renders a single paragraph with:
 * - Rich inline formatting (`bold`, `italic`, `underline`, `strikethrough`, `monospace`, `sup`, `sub`)
 * - Saved highlights (tapping a highlight opens [ManageHighlightDialog] to edit or delete it)
 * - Active search query highlighting
 * - Live long-press & drag word selection to highlight a specific string directly on the page
 */
@Composable
private fun InteractiveReaderParagraph(
    para: PageParagraph,
    textStyle: TextStyle,
    chapterHighlights: List<HighlightEntity>,
    activeSearchQuery: String,
    accentColor: Color,
    onTapZone: (normalizedX: Float) -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit
) {
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var liveSelStart by remember { mutableIntStateOf(-1) }
    var liveSelEnd by remember { mutableIntStateOf(-1) }
    var dragAnchorChar by remember { mutableIntStateOf(0) }

    val matchingHighlights = remember(para.text, para.paragraphIndex, chapterHighlights) {
        chapterHighlights.filter { hl ->
            hl.startOffset == para.paragraphIndex ||
                (hl.selectedText.length >= 2 && para.text.contains(hl.selectedText, ignoreCase = true))
        }
    }

    val annotated = rememberFormattedAndHighlightedParagraph(
        text = para.text,
        inlineSpans = para.spans,
        matchingHighlights = matchingHighlights,
        activeSearchQuery = activeSearchQuery,
        liveSelectionStart = liveSelStart,
        liveSelectionEnd = liveSelEnd,
        accentColor = accentColor
    )

    Text(
        text = annotated,
        style = textStyle,
        onTextLayout = { layoutResult = it },
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(para.text, matchingHighlights) {
                detectTapGestures { tapPos ->
                    val layout = layoutResult
                    if (layout != null && matchingHighlights.isNotEmpty()) {
                        val charIdx = layout.getOffsetForPosition(tapPos)
                        val tappedHighlight = matchingHighlights.firstOrNull { hl ->
                            val idx = para.text.indexOf(hl.selectedText, ignoreCase = true)
                            if (idx >= 0) {
                                charIdx in idx..(idx + hl.selectedText.length)
                            } else {
                                false
                            }
                        }
                        if (tappedHighlight != null) {
                            onTapExistingHighlight(tappedHighlight)
                            return@detectTapGestures
                        }
                    }
                    val normX = if (size.width > 0) tapPos.x / size.width.toFloat() else 0.5f
                    onTapZone(normX)
                }
            }
            .pointerInput(para.text, para.chapterIndex, para.paragraphIndex) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { startPos ->
                        val layout = layoutResult ?: return@detectDragGesturesAfterLongPress
                        val rawIdx = layout.getOffsetForPosition(startPos).coerceIn(0, para.text.length)
                        val (wStart, wEnd) = findWordBoundsAt(para.text, rawIdx)
                        dragAnchorChar = wStart
                        liveSelStart = wStart
                        liveSelEnd = wEnd
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val layout = layoutResult ?: return@detectDragGesturesAfterLongPress
                        val rawIdx = layout.getOffsetForPosition(change.position).coerceIn(0, para.text.length)
                        val (wStart, wEnd) = findWordBoundsAt(para.text, rawIdx)
                        liveSelStart = min(dragAnchorChar, wStart)
                        liveSelEnd = max(dragAnchorChar + 1, wEnd).coerceAtMost(para.text.length)
                    },
                    onDragEnd = {
                        val s = liveSelStart.coerceIn(0, para.text.length)
                        val e = liveSelEnd.coerceIn(s, para.text.length)
                        liveSelStart = -1
                        liveSelEnd = -1
                        if (e > s) {
                            onSelectTextForHighlight(
                                PendingHighlightSelection(
                                    chapterIndex = para.chapterIndex,
                                    paragraphIndex = para.paragraphIndex,
                                    fullParagraphText = para.text,
                                    selectionStart = s,
                                    selectionEnd = e
                                )
                            )
                        }
                    },
                    onDragCancel = {
                        liveSelStart = -1
                        liveSelEnd = -1
                    }
                )
            }
    )
}

/**
 * Renders an embedded EPUB image from [EpubImageCache].
 */
@Composable
private fun EpubEmbeddedImage(
    epubUriString: String,
    entryPath: String,
    aspectRatio: Float,
    maxHeightDp: Dp,
    accentColor: Color,
    onTapZone: (normalizedX: Float) -> Unit
) {
    val context = LocalContext.current
    var bitmap by remember(epubUriString, entryPath) {
        mutableStateOf<Bitmap?>(EpubImageCache.getCachedBitmap(entryPath))
    }
    var finishedLoading by remember(epubUriString, entryPath) {
        mutableStateOf(bitmap != null)
    }

    LaunchedEffect(epubUriString, entryPath) {
        if (bitmap == null && entryPath.isNotBlank()) {
            bitmap = EpubImageCache.loadBitmap(context, epubUriString, entryPath)
            finishedLoading = true
        }
    }

    val safeAspect = aspectRatio.coerceIn(0.3f, 3.5f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeightDp)
            .aspectRatio(safeAspect, matchHeightConstraintsFirst = false)
            .pointerInput(entryPath) {
                detectTapGestures { tapPos ->
                    val normX = if (size.width > 0) tapPos.x / size.width.toFloat() else 0.5f
                    onTapZone(normX)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = entryPath.substringAfterLast('/'),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else if (!finishedLoading) {
            CircularProgressIndicator(color = accentColor)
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
            fontSize = (settings.fontSizeSp * 1.25f).sp,
            lineHeight = (settings.fontSizeSp * 1.45f).sp,
            color = inkColor
        )
    }
}

@Composable
private fun rememberReaderSubheadingTextStyle(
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
            fontSize = (settings.fontSizeSp * 1.12f).sp,
            lineHeight = (settings.fontSizeSp * 1.4f).sp,
            color = inkColor
        )
    }
}

@Composable
private fun rememberFormattedAndHighlightedParagraph(
    text: String,
    inlineSpans: List<InlineStyleSpan>,
    matchingHighlights: List<HighlightEntity>,
    activeSearchQuery: String,
    liveSelectionStart: Int,
    liveSelectionEnd: Int,
    accentColor: Color
): AnnotatedString {
    return remember(
        text,
        inlineSpans,
        matchingHighlights,
        activeSearchQuery,
        liveSelectionStart,
        liveSelectionEnd,
        accentColor
    ) {
        val hasInlineSpans = inlineSpans.isNotEmpty()
        val hasHighlights = matchingHighlights.isNotEmpty()
        val hasSearch = activeSearchQuery.length >= 2
        val hasLiveSel = liveSelectionStart >= 0 && liveSelectionEnd > liveSelectionStart

        if (!hasInlineSpans && !hasHighlights && !hasSearch && !hasLiveSel) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)

                // 1. Rich inline typography spans (bold, italic, underline, strikethrough, monospace, sup, sub)
                for (span in inlineSpans) {
                    val s = span.start.coerceIn(0, text.length)
                    val e = span.end.coerceIn(0, text.length)
                    if (e <= s) continue
                    val flags = span.styleFlags

                    val weight = if ((flags and RichTextStyles.BOLD) != 0) FontWeight.Bold else null
                    val style = if ((flags and RichTextStyles.ITALIC) != 0) FontStyle.Italic else null
                    val family = if ((flags and RichTextStyles.MONOSPACE) != 0) FontFamily.Monospace else null

                    val decoration = when {
                        (flags and RichTextStyles.UNDERLINE) != 0 && (flags and RichTextStyles.STRIKETHROUGH) != 0 ->
                            TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                        (flags and RichTextStyles.UNDERLINE) != 0 -> TextDecoration.Underline
                        (flags and RichTextStyles.STRIKETHROUGH) != 0 -> TextDecoration.LineThrough
                        else -> null
                    }

                    val baseline = when {
                        (flags and RichTextStyles.SUPERSCRIPT) != 0 -> BaselineShift.Superscript
                        (flags and RichTextStyles.SUBSCRIPT) != 0 -> BaselineShift.Subscript
                        else -> null
                    }

                    addStyle(
                        style = SpanStyle(
                            fontWeight = weight,
                            fontStyle = style,
                            fontFamily = family,
                            textDecoration = decoration,
                            baselineShift = baseline
                        ),
                        start = s,
                        end = e
                    )
                }

                // 2. Saved user highlights
                for (hl in matchingHighlights) {
                    var searchStart = 0
                    while (searchStart < text.length) {
                        val idx = text.indexOf(hl.selectedText, startIndex = searchStart, ignoreCase = true)
                        if (idx < 0) break
                        val end = (idx + hl.selectedText.length).coerceAtMost(text.length)
                        val hlColor = parseHexColor(hl.colorHex).copy(alpha = 0.38f)
                        addStyle(
                            style = SpanStyle(background = hlColor),
                            start = idx,
                            end = end
                        )
                        searchStart = end.coerceAtLeast(idx + 1)
                    }
                }

                // 3. Active search query highlight
                if (hasSearch) {
                    var start = 0
                    while (start < text.length) {
                        val m = text.indexOf(activeSearchQuery, startIndex = start, ignoreCase = true)
                        if (m < 0) break
                        val end = (m + activeSearchQuery.length).coerceAtMost(text.length)
                        addStyle(
                            style = SpanStyle(
                                background = accentColor.copy(alpha = 0.45f),
                                fontWeight = FontWeight.Bold
                            ),
                            start = m,
                            end = end
                        )
                        start = end.coerceAtLeast(m + 1)
                    }
                }

                // 4. Live drag selection highlight
                if (hasLiveSel) {
                    val s = liveSelectionStart.coerceIn(0, text.length)
                    val e = liveSelectionEnd.coerceIn(0, text.length)
                    if (e > s) {
                        addStyle(
                            style = SpanStyle(
                                background = accentColor.copy(alpha = 0.52f),
                                fontWeight = FontWeight.Bold
                            ),
                            start = s,
                            end = e
                        )
                    }
                }
            }
        }
    }
}
