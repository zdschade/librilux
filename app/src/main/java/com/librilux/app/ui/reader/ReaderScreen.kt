package com.librilux.app.ui.reader

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.storage.EpubImageCache
import com.librilux.app.data.storage.PaginationLayoutKey
import com.librilux.app.domain.PageParagraph
import com.librilux.app.domain.ReaderPage
import com.librilux.app.domain.ReaderPaginator
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookFormat
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.ChapterBlock
import com.librilux.app.domain.model.InlineStyleSpan
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderTextColorPreset
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.RichTextStyles
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How long the "return to previous page" prompt stays on screen before hiding itself. */
private const val RETURN_PROMPT_TIMEOUT_MS = 60_000L

/** Safety valve: never hold the reading view behind the loading state for longer than this. */
private const val LAYOUT_GATE_TIMEOUT_MS = 6_000L

private data class ReaderSurfacePalette(
    val background: Color,
    val ink: Color,
    val mutedInk: Color,
    val chromeBg: Color,
    val chromeBorder: Color,
    val accent: Color
)

@Composable
private fun rememberReaderPalette(settings: ReaderSettings): ReaderSurfacePalette {
    val accent = Color(0xFFFF4F00)
    return remember(settings.themeMode, settings.textColorPreset, settings.textBrightnessPercent) {
        val basePalette = when (settings.themeMode) {
            ReaderThemeMode.DARK -> ReaderSurfacePalette(
                background = Color(0xFF0A0A0A),
                ink = Color(0xFFE6E4E0),
                mutedInk = Color(0xFF8E8E93),
                chromeBg = Color(0xFF141414),
                chromeBorder = Color(0xFF28282B),
                accent = accent
            )
            ReaderThemeMode.OLED -> ReaderSurfacePalette(
                background = Color(0xFF000000),
                ink = Color(0xFFDDDDD8),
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

        val presetInk = settings.textColorPreset.hexColor?.let { hex ->
            runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
        } ?: basePalette.ink

        val brightnessFraction = (settings.textBrightnessPercent.coerceIn(45, 100) / 100f)
        val adjustedInk = if (brightnessFraction < 0.999f) {
            lerp(basePalette.background, presetInk, brightnessFraction)
        } else {
            presetInk
        }

        basePalette.copy(ink = adjustedInk)
    }
}

@Composable
fun ReaderScreen(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    onBackToLibrary: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenNextBookInSeries: (BookItem) -> Unit
) {
    val handleBack = {
        viewModel.onExitReaderToLibrary()
        onBackToLibrary()
    }
    BackHandler(onBack = handleBack)

    val book = uiState.book
    val settings = uiState.settings
    val palette = rememberReaderPalette(settings)

    var showHud by remember { mutableStateOf(false) }
    var showSettingsModal by remember { mutableStateOf(false) }
    var showNavModal by remember { mutableStateOf(false) }
    var navModalInitialTab by remember { mutableIntStateOf(0) }
    var showSearchModal by remember { mutableStateOf(false) }
    var pendingHighlightSelection by remember { mutableStateOf<PendingHighlightSelection?>(null) }
    var activeManagedHighlight by remember { mutableStateOf<HighlightEntity?>(null) }
    var bookmarkPendingDelete by remember { mutableStateOf<BookmarkEntity?>(null) }
    var fullscreenImageEntryPath by remember { mutableStateOf<String?>(null) }

    // The "return to page" prompt is a convenience, not a modal: it retires itself after a
    // minute so it never lingers over the text.
    LaunchedEffect(uiState.returnTarget) {
        if (uiState.returnTarget != null) {
            delay(RETURN_PROMPT_TIMEOUT_MS)
            viewModel.dismissReturnPrompt()
        }
    }

    val isDarkReader = settings.themeMode == ReaderThemeMode.DARK || settings.themeMode == ReaderThemeMode.OLED

    val view = LocalView.current
    DisposableEffect(
        view,
        settings.immersiveFullscreen,
        showSettingsModal,
        showNavModal,
        showSearchModal,
        pendingHighlightSelection != null,
        activeManagedHighlight != null,
        bookmarkPendingDelete != null,
        fullscreenImageEntryPath != null
    ) {
        val window = (view.context as? Activity)?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        if (controller != null) {
            if (settings.immersiveFullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {}
    }

    // Restore system bars when leaving the Reader screen
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Track active foreground reading time strictly while ReaderScreen is mounted and Activity is resumed
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onReaderForegrounded()
                Lifecycle.Event.ON_PAUSE -> viewModel.onReaderBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.onReaderForegrounded()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onReaderBackgrounded()
        }
    }

    LibriluxTheme(darkTheme = isDarkReader) {
        val insetsModifier = if (settings.immersiveFullscreen) {
            Modifier.displayCutoutPadding()
        } else {
            Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
        }
        val footerHeightDp = 30.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .then(insetsModifier)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            viewModel.onReaderUserInteraction()
                        }
                    }
                }
        ) {
            val densityObj = LocalDensity.current
            val textMeasurer = rememberTextMeasurer(cacheSize = 64)

            val topPadDp = settings.topMarginDp.coerceIn(0, 64).dp
            val bottomPadDp = settings.bottomMarginDp.coerceIn(0, 64).dp

            val bodyLineHeightSp = remember(settings.fontSizeSp, settings.lineHeightMultiplier) {
                (settings.fontSizeSp * settings.lineHeightMultiplier).sp
            }

            val bodyFirstLineStyle = rememberReaderBodyTextStyle(
                settings = settings,
                inkColor = palette.ink,
                indentFirstLine = settings.firstLineIndent,
                bodyLineHeightSp = bodyLineHeightSp
            )
            val bodyContinuationStyle = rememberReaderBodyTextStyle(
                settings = settings,
                inkColor = palette.ink,
                indentFirstLine = false,
                bodyLineHeightSp = bodyLineHeightSp
            )
            val headingTextStyle = rememberReaderHeadingTextStyle(settings, palette.ink)
            val subheadingTextStyle = rememberReaderSubheadingTextStyle(settings, palette.ink)

            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // 1. Main Reading Viewport Area (sits cleanly above the 30dp footer bar)
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                ) {
                    val horizontalMarginPx = with(densityObj) {
                        settings.horizontalMarginDp.dp.roundToPx().coerceAtLeast(0)
                    }
                    val topPadPx = with(densityObj) {
                        topPadDp.roundToPx().coerceAtLeast(0)
                    }
                    val bottomPadPx = with(densityObj) {
                        bottomPadDp.roundToPx().coerceAtLeast(0)
                    }
                    val usableWidthPx = (constraints.maxWidth - horizontalMarginPx * 2).coerceAtLeast(100)
                    val usableHeightPx = (constraints.maxHeight - topPadPx - bottomPadPx).coerceAtLeast(100)
                    val paraGapPx = with(densityObj) {
                        settings.paragraphSpacingDp.dp.roundToPx().coerceAtLeast(0)
                    }
                    val headingBottomPadPx = with(densityObj) {
                        6.dp.roundToPx()
                    }

                    LaunchedEffect(
                        uiState.chapters,
                        settings,
                        bodyFirstLineStyle,
                        bodyContinuationStyle,
                        headingTextStyle,
                        subheadingTextStyle,
                        usableWidthPx,
                        usableHeightPx,
                        paraGapPx,
                        headingBottomPadPx
                    ) {
                        if (uiState.chapters.isNotEmpty()) {
                            viewModel.onViewportAndStyleReady(
                                settings = settings,
                                textMeasurer = textMeasurer,
                                bodyFirstLineStyle = bodyFirstLineStyle,
                                bodyContinuationStyle = bodyContinuationStyle,
                                headingStyle = headingTextStyle,
                                subheadingStyle = subheadingTextStyle,
                                usableWidthPx = usableWidthPx,
                                usableHeightPx = usableHeightPx,
                                paraGapPx = paraGapPx,
                                headingBottomPadPx = headingBottomPadPx
                            )
                        }
                    }

                    // The exact layout the paginator must have produced for text to be shown.
                    // While this is stale/absent the Reading Viewport keeps its loading state so
                    // text is never drawn at one size/spacing and then visibly re-flowed.
                    val currentLayoutKey = if (book != null && book.format != BookFormat.PDF) {
                        PaginationLayoutKey.from(
                            fileHash = book.fileHash,
                            settings = settings,
                            usableWidthPx = usableWidthPx,
                            usableHeightPx = usableHeightPx
                        )
                    } else {
                        null
                    }
                    val pagedLayoutReady = currentLayoutKey == null ||
                        (uiState.pages.isNotEmpty() && uiState.paginationKey == currentLayoutKey)
                    var hasPaintedPagedText by remember(book?.id) { mutableStateOf(false) }
                    var layoutGateExpired by remember(book?.id) { mutableStateOf(false) }

                    LaunchedEffect(pagedLayoutReady) {
                        if (pagedLayoutReady) hasPaintedPagedText = true
                    }
                    LaunchedEffect(book?.id, uiState.chapters.size) {
                        if (book != null && book.format != BookFormat.PDF && uiState.chapters.isNotEmpty()) {
                            delay(LAYOUT_GATE_TIMEOUT_MS)
                            layoutGateExpired = true
                        }
                    }

                    // 1. Main Reading Viewport
                    when {
                        book == null || uiState.isLoading ||
                            (book.format != BookFormat.PDF && uiState.pages.isEmpty() && uiState.errorMessage == null) ||
                            (
                                book.format != BookFormat.PDF &&
                                    uiState.errorMessage == null &&
                                    settings.scrollMode == ReaderScrollMode.PAGED &&
                                    !hasPaintedPagedText &&
                                    !pagedLayoutReady &&
                                    !layoutGateExpired
                                ) -> {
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
                                        text = if (book != null) "Opening ${book.title}..." else "Loading book...",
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
                                        onClick = handleBack,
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
                                viewportHeightDp = maxHeight,
                                topPadDp = topPadDp,
                                bottomPadDp = bottomPadDp,
                                bodyFirstLineStyle = bodyFirstLineStyle,
                                bodyContinuationStyle = bodyContinuationStyle,
                                headingTextStyle = headingTextStyle,
                                subheadingTextStyle = subheadingTextStyle,
                                palette = palette,
                                onPageChanged = viewModel::onPageChanged,
                                onToggleHud = { showHud = !showHud },
                                onSelectTextForHighlight = { selection -> pendingHighlightSelection = selection },
                                onTapExistingHighlight = { hl -> activeManagedHighlight = hl },
                                onOpenImageFullscreen = { entryPath -> fullscreenImageEntryPath = entryPath }
                            )
                        }

                        else -> {
                            ReflowableInfiniteScrollViewport(
                                uiState = uiState,
                                epubUriString = book.fileUri,
                                viewportHeightDp = maxHeight,
                                bodyFirstLineStyle = bodyFirstLineStyle,
                                bodyContinuationStyle = bodyContinuationStyle,
                                headingTextStyle = headingTextStyle,
                                subheadingTextStyle = subheadingTextStyle,
                                palette = palette,
                                onPositionChanged = viewModel::onInfiniteScrollPositionChanged,
                                onToggleHud = { showHud = !showHud },
                                onSelectTextForHighlight = { selection -> pendingHighlightSelection = selection },
                                onTapExistingHighlight = { hl -> activeManagedHighlight = hl },
                                onOpenImageFullscreen = { entryPath -> fullscreenImageEntryPath = entryPath },
                                onOpenNextBook = onOpenNextBookInSeries,
                                onDismissSeriesPrompt = viewModel::dismissSeriesCompletionPrompt
                            )
                        }
                    }
                }

                // 2. Subtle footer status strip (always below reading viewport, never overlaps with text!)
                if (book != null && !showHud && !uiState.isLoading && uiState.errorMessage == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(footerHeightDp)
                            .background(palette.background)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = settings.horizontalMarginDp.dp),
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
                            val pagesLeftInChapter = uiState.pagesLeftInChapter
                            val timeLeftLabel = uiState.estimatedChapterTimeLeftLabel
                            val pageLabel = if (book.format == BookFormat.PDF) {
                                "${uiState.currentPageIndex + 1}/${uiState.pdfPageCount} • ${uiState.progressPercent.roundToInt()}%"
                            } else if (settings.scrollMode == ReaderScrollMode.PAGED && uiState.pages.isNotEmpty()) {
                                "${uiState.currentPageIndex + 1}/${uiState.pages.size} • ${uiState.progressPercent.roundToInt()}%"
                            } else {
                                "${uiState.progressPercent.roundToInt()}%"
                            }
                            val footerRightText = buildString {
                                if (timeLeftLabel != null) {
                                    append(timeLeftLabel)
                                    append(" • ")
                                }
                                if (pagesLeftInChapter != null) {
                                    append(
                                        when (pagesLeftInChapter) {
                                            0 -> "last page"
                                            1 -> "1 page left"
                                            else -> "$pagesLeftInChapter pages left"
                                        }
                                    )
                                    append(" • ")
                                }
                                append(pageLabel)
                            }
                            Text(
                                text = footerRightText,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.mutedInk,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        IndustrialProgressBar(
                            progressPercent = uiState.progressPercent,
                            height = 2.dp,
                            barColor = palette.mutedInk,
                            trackColor = palette.chromeBorder.copy(alpha = 0.5f)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.height(footerHeightDp))
                }
            }

            // 3. Seamless Series Completion Floating Prompt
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

            // 4. Return to previous position prompt when jumping
            val returnTarget = uiState.returnTarget
            AnimatedVisibility(
                visible = returnTarget != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (showHud) 100.dp else 28.dp)
            ) {
                if (returnTarget != null) {
                    ReturnToPagePrompt(
                        pageNumber = returnTarget.pageNumber,
                        onReturn = viewModel::returnToPreviousPosition,
                        onDismiss = viewModel::dismissReturnPrompt
                    )
                }
            }

            // 4. Collapsible Top & Bottom Reader HUD
            if (book != null) {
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
                        onBack = handleBack,
                        onOpenStats = onOpenStats,
                        onToggleBookmark = {
                            val existingBookmark = uiState.currentPositionBookmark
                            if (existingBookmark != null) {
                                bookmarkPendingDelete = existingBookmark
                            } else {
                                viewModel.toggleBookmarkAtCurrentPosition()
                            }
                        },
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
                            viewModel.scrubToPage(pageIdx)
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
        }

        // --- Modals ---

        if (showSettingsModal && book != null) {
            ReaderSettingsModal(
                settings = settings,
                isPdf = book.format == BookFormat.PDF,
                onDismiss = { showSettingsModal = false },
                onSelectTheme = viewModel::setReaderThemeMode,
                onSelectTextColorPreset = viewModel::setTextColorPreset,
                onChangeTextBrightness = viewModel::setTextBrightnessPercent,
                onSelectScrollMode = viewModel::setScrollMode,
                onSelectFontFamily = viewModel::setFontFamily,
                onSelectFontWeight = viewModel::setFontWeight,
                onChangeFontSize = viewModel::setFontSizeSp,
                onChangeLineHeight = viewModel::setLineHeightMultiplier,
                onChangeParagraphSpacing = viewModel::setParagraphSpacingDp,
                onChangeMargins = viewModel::setHorizontalMarginDp,
                onChangeTopMargin = viewModel::setTopMarginDp,
                onChangeBottomMargin = viewModel::setBottomMarginDp,
                onApplyMarginPreset = viewModel::setAllMarginsDp,
                onSelectTextAlign = viewModel::setTextAlign,
                onToggleHyphenation = viewModel::setHyphenation,
                onToggleFirstLineIndent = viewModel::setFirstLineIndent,
                onToggleBreakParagraphs = viewModel::setBreakParagraphsAcrossPages,
                onToggleImmersiveFullscreen = viewModel::setImmersiveFullscreen,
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
                    viewModel.jumpToHighlight(hl)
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
                onConfirmHighlight = { selectedText, startCharInChapter, endCharInChapter, colorHex, note ->
                    viewModel.addHighlight(
                        chapterIndex = highlightSelection.chapterIndex,
                        startCharInChapter = startCharInChapter,
                        endCharInChapter = endCharInChapter,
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

        val pendingBookmark = bookmarkPendingDelete
        if (pendingBookmark != null) {
            ConfirmDeleteBookmarkDialog(
                bookmark = pendingBookmark,
                onDismiss = { bookmarkPendingDelete = null },
                onConfirmDelete = {
                    viewModel.deleteBookmark(pendingBookmark.id)
                    bookmarkPendingDelete = null
                }
            )
        }

        val imagePath = fullscreenImageEntryPath
        if (imagePath != null && book != null) {
            FullscreenImageViewerDialog(
                epubUriString = book.fileUri,
                entryPath = imagePath,
                onDismiss = { fullscreenImageEntryPath = null }
            )
        }
    }
}

private data class MeasuredParagraphNode(
    val para: PageParagraph,
    val coordinates: LayoutCoordinates,
    val layoutResult: TextLayoutResult
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowablePagedViewport(
    uiState: ReaderUiState,
    epubUriString: String,
    viewportHeightDp: Dp,
    topPadDp: Dp,
    bottomPadDp: Dp,
    bodyFirstLineStyle: TextStyle,
    bodyContinuationStyle: TextStyle,
    headingTextStyle: TextStyle,
    subheadingTextStyle: TextStyle,
    palette: ReaderSurfacePalette,
    onPageChanged: (Int) -> Unit,
    onToggleHud: () -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit,
    onOpenImageFullscreen: (String) -> Unit
) {
    val pages = uiState.pages
    if (pages.isEmpty()) return

    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(
        initialPage = uiState.currentPageIndex.coerceIn(0, pages.lastIndex),
        pageCount = { pages.size }
    )

    // Track which `pages` list instance `pagerState` is currently aligned to.
    // The fast first pass only measures the active chapter; the background full-book pass then
    // replaces `pages` and shifts global page indices even though the reading position is the same.
    // While `syncedPages !== pages`, `pagerState.settledPage` still holds an index from the OLD
    // list and MUST NOT be reported as a user page turn.
    var syncedPages by remember { mutableStateOf<List<ReaderPage>?>(null) }
    var lastPaintedPages by remember { mutableStateOf<List<ReaderPage>?>(null) }
    SideEffect {
        if (lastPaintedPages !== pages) {
            lastPaintedPages = pages
            val target = uiState.currentPageIndex.coerceIn(0, pages.lastIndex)
            if (!pagerState.isScrollInProgress && pagerState.currentPage != target) {
                pagerState.requestScrollToPage(target)
            }
        }
    }

    LaunchedEffect(pages, uiState.currentPageIndex) {
        val target = uiState.currentPageIndex.coerceIn(0, pages.lastIndex)
        if (syncedPages !== pages) {
            // Always realign when the backing page list changed (even if a swipe/animation on the
            // old list's indices was in progress), otherwise the old index would settle against
            // the new list and jump the user to an unrelated earlier page.
            if (pagerState.currentPage != target || pagerState.settledPage != target || pagerState.isScrollInProgress) {
                pagerState.scrollToPage(target)
            }
            syncedPages = pages
        } else if (pagerState.settledPage != target && !pagerState.isScrollInProgress) {
            pagerState.scrollToPage(target)
        }
    }

    // Keyed strictly on `pagerState` (not `pages.size`) so replacing `pages` never restarts the
    // collector and re-emits a stale `settledPage` from the previous pagination list.
    val latestPages by rememberUpdatedState(pages)
    val latestPageIndex by rememberUpdatedState(uiState.currentPageIndex)
    val latestOnPageChanged by rememberUpdatedState(onPageChanged)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settledIdx ->
                if (syncedPages !== latestPages) return@collect
                if (settledIdx != latestPageIndex) {
                    latestOnPageChanged(settledIdx)
                }
            }
    }

    // Page-level & cross-page live selection state
    var rootCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val pageParagraphNodes = remember { mutableStateMapOf<String, MeasuredParagraphNode>() }

    var activeDragChapterIndex by remember { mutableIntStateOf(-1) }
    var dragAnchorCharInChapter by remember { mutableIntStateOf(0) }
    var liveStartCharInChapter by remember { mutableIntStateOf(-1) }
    var liveEndCharInChapter by remember { mutableIntStateOf(-1) }
    var lastAutoPageTurnMs by remember { mutableLongStateOf(0L) }

    val turnToPrevPage: () -> Unit = {
        if (syncedPages === pages) {
            val cur = pagerState.currentPage
            if (cur > 0) {
                scope.launch {
                    pagerState.animateScrollToPage(cur - 1, animationSpec = tween(durationMillis = 150))
                }
            }
        }
    }
    val turnToNextPage: () -> Unit = {
        if (syncedPages === pages) {
            val cur = pagerState.currentPage
            if (cur + 1 < pages.size) {
                scope.launch {
                    pagerState.animateScrollToPage(cur + 1, animationSpec = tween(durationMillis = 150))
                }
            }
        }
    }

    fun resolveCharRangeAtRootPosition(pageIdx: Int, rootPos: Offset): Triple<PageParagraph, Int, Int>? {
        val root = rootCoordinates ?: return null
        if (!root.isAttached) return null
        val prefix = "${pageIdx}_"
        val candidates = pageParagraphNodes.entries
            .filter { it.key.startsWith(prefix) && it.value.coordinates.isAttached && !it.value.para.isChapterTitle }
            .map { it.value }
        if (candidates.isEmpty()) return null

        val matchedNode = candidates.minByOrNull { node ->
            val topLeftInRoot = root.localPositionOf(node.coordinates, Offset.Zero)
            val bottomRightY = topLeftInRoot.y + node.coordinates.size.height
            when {
                rootPos.y < topLeftInRoot.y -> topLeftInRoot.y - rootPos.y
                rootPos.y > bottomRightY -> rootPos.y - bottomRightY
                else -> 0f
            }
        } ?: return null

        val localPos = matchedNode.coordinates.localPositionOf(root, rootPos)
        val clampedLocal = Offset(
            x = localPos.x.coerceIn(0f, matchedNode.coordinates.size.width.toFloat()),
            y = localPos.y.coerceIn(0f, matchedNode.coordinates.size.height.toFloat())
        )
        val charIdxInPara = matchedNode.layoutResult.getOffsetForPosition(clampedLocal)
            .coerceIn(0, matchedNode.para.text.length)
        val (wStart, wEnd) = findWordBoundsAt(matchedNode.para.text, charIdxInPara)
        val absStart = matchedNode.para.charStartInChapter + wStart
        val absEnd = matchedNode.para.charStartInChapter + wEnd
        return Triple(matchedNode.para, absStart, absEnd)
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        // Key by what the page *is* (chapter + position in chapter) instead of by its position in
        // the list: a later pagination pass renumbers global indices while the page content stays
        // put, so a content key lets the pager keep the same page across the swap.
        key = { pageIdx ->
            val page = pages[pageIdx]
            "page_${page.chapterIndex}_${page.pageInChapter}"
        },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoordinates = it }
            .pointerInput(pages, uiState.highlights) {
                detectTapGestures { tapPos ->
                    val currentPageIdx = pagerState.currentPage
                    val page = pages.getOrNull(currentPageIdx)
                    if (page != null) {
                        val hit = resolveCharRangeAtRootPosition(currentPageIdx, tapPos)
                        if (hit != null) {
                            val (hitPara, absCharStart, absCharEnd) = hit
                            val chapterHighlights = uiState.highlights.filter { it.chapterIndex == hitPara.chapterIndex }
                            val localStart = absCharStart - hitPara.charStartInChapter
                            val localEnd = absCharEnd - hitPara.charStartInChapter
                            val tappedHighlight = chapterHighlights.firstOrNull { hl ->
                                val range = resolveHighlightLocalRange(hitPara, hl) ?: return@firstOrNull false
                                max(range.first, localStart) < min(range.second, localEnd)
                            }
                            if (tappedHighlight != null) {
                                onTapExistingHighlight(tappedHighlight)
                                return@detectTapGestures
                            }
                        }
                    }

                    val w = size.width.toFloat()
                    when {
                        tapPos.x < w * 0.28f -> turnToPrevPage()
                        tapPos.x > w * 0.72f -> turnToNextPage()
                        else -> onToggleHud()
                    }
                }
            }
            .pointerInput(pages, uiState.chapters) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { startPos ->
                        val currentPageIdx = pagerState.currentPage
                        val hit = resolveCharRangeAtRootPosition(currentPageIdx, startPos) ?: return@detectDragGesturesAfterLongPress
                        val (para, absStart, absEnd) = hit
                        activeDragChapterIndex = para.chapterIndex
                        dragAnchorCharInChapter = absStart
                        liveStartCharInChapter = absStart
                        liveEndCharInChapter = absEnd
                        lastAutoPageTurnMs = System.currentTimeMillis()
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (activeDragChapterIndex < 0) return@detectDragGesturesAfterLongPress
                        val pos = change.position
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val now = System.currentTimeMillis()

                        // Auto-advance to next page if user drags selection to right edge or bottom-right corner
                        val nearNextPageEdge = pos.x > w * 0.89f || (pos.y > h * 0.90f && pos.x > w * 0.55f)
                        val nearPrevPageEdge = pos.x < w * 0.08f

                        if (nearNextPageEdge && now - lastAutoPageTurnMs > 650L) {
                            val nextIdx = pagerState.currentPage + 1
                            if (nextIdx < pages.size && pages[nextIdx].chapterIndex == activeDragChapterIndex) {
                                lastAutoPageTurnMs = now
                                scope.launch {
                                    pagerState.animateScrollToPage(nextIdx, animationSpec = tween(180))
                                }
                            }
                        } else if (nearPrevPageEdge && now - lastAutoPageTurnMs > 650L) {
                            val prevIdx = pagerState.currentPage - 1
                            if (prevIdx >= 0 && pages[prevIdx].chapterIndex == activeDragChapterIndex) {
                                lastAutoPageTurnMs = now
                                scope.launch {
                                    pagerState.animateScrollToPage(prevIdx, animationSpec = tween(180))
                                }
                            }
                        }

                        val currentPageIdx = pagerState.currentPage
                        val hit = resolveCharRangeAtRootPosition(currentPageIdx, pos)
                        if (hit != null && hit.first.chapterIndex == activeDragChapterIndex) {
                            val (_, absStart, absEnd) = hit
                            liveStartCharInChapter = min(dragAnchorCharInChapter, absStart)
                            liveEndCharInChapter = max(dragAnchorCharInChapter + 1, absEnd)
                        }
                    },
                    onDragEnd = {
                        val chapIdx = activeDragChapterIndex
                        val selStart = liveStartCharInChapter
                        val selEnd = liveEndCharInChapter
                        activeDragChapterIndex = -1
                        liveStartCharInChapter = -1
                        liveEndCharInChapter = -1

                        if (chapIdx >= 0 && selEnd > selStart) {
                            val chapter = uiState.chapters.getOrNull(chapIdx)
                            if (chapter != null) {
                                val selection = buildCrossPageHighlightSelection(
                                    chapter = chapter,
                                    selStartInChapter = selStart,
                                    selEndInChapter = selEnd
                                )
                                if (selection != null) {
                                    onSelectTextForHighlight(selection)
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        activeDragChapterIndex = -1
                        liveStartCharInChapter = -1
                        liveEndCharInChapter = -1
                    }
                )
            }
    ) { pageIdx ->
        val page = pages[pageIdx]
        val chapterHighlights = remember(uiState.highlights, page.chapterIndex) {
            uiState.highlights.filter { it.chapterIndex == page.chapterIndex }
        }

        UnclippedPageColumn(
            paragraphSpacingDp = uiState.settings.paragraphSpacingDp.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = uiState.settings.horizontalMarginDp.dp,
                    end = uiState.settings.horizontalMarginDp.dp,
                    top = topPadDp,
                    bottom = bottomPadDp
                )
        ) {
            page.paragraphs.forEachIndexed { itemIdx, para ->
                val nodeKey = "${pageIdx}_${itemIdx}"
                when {
                    para.isImage -> {
                        EpubEmbeddedImage(
                            epubUriString = epubUriString,
                            entryPath = para.imageEntryPath ?: "",
                            aspectRatio = para.imageAspectRatio,
                            intrinsicWidth = para.imageIntrinsicWidth,
                            intrinsicHeight = para.imageIntrinsicHeight,
                            maxHeightDp = viewportHeightDp * 0.55f,
                            palette = palette,
                            onTapZone = { normX ->
                                when {
                                    normX < 0.28f -> turnToPrevPage()
                                    normX > 0.72f -> turnToNextPage()
                                    else -> onToggleHud()
                                }
                            },
                            onOpenFullscreen = onOpenImageFullscreen
                        )
                    }

                    para.isChapterTitle -> {
                        val headingAlign = when (para.textAlignOverride) {
                            "LEFT" -> TextAlign.Start
                            "RIGHT" -> TextAlign.End
                            else -> TextAlign.Center
                        }
                        Text(
                            text = para.text,
                            style = headingTextStyle.copy(textAlign = headingAlign),
                            softWrap = true,
                            overflow = TextOverflow.Visible,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                        )
                    }

                    else -> {
                        val paraStyle = ReaderPaginator.resolveParagraphStyle(
                            isSubheading = para.isSubheading,
                            isContinuation = para.isContinuationFromPreviousPage,
                            isAsterism = para.isAsterism,
                            textAlignOverride = para.textAlignOverride,
                            bodyFirstLineStyle = bodyFirstLineStyle,
                            bodyContinuationStyle = bodyContinuationStyle,
                            subheadingStyle = subheadingTextStyle
                        )

                        // Compute local live selection range within this PageParagraph
                        val localLiveStart: Int
                        val localLiveEnd: Int
                        if (activeDragChapterIndex == para.chapterIndex &&
                            liveEndCharInChapter > liveStartCharInChapter &&
                            liveEndCharInChapter > para.charStartInChapter &&
                            liveStartCharInChapter < para.charEndInChapter
                        ) {
                            localLiveStart = (liveStartCharInChapter - para.charStartInChapter).coerceIn(0, para.text.length)
                            localLiveEnd = (liveEndCharInChapter - para.charStartInChapter).coerceIn(0, para.text.length)
                        } else {
                            localLiveStart = -1
                            localLiveEnd = -1
                        }

                        val annotated = rememberFormattedAndHighlightedParagraph(
                            para = para,
                            chapterHighlights = chapterHighlights,
                            activeSearchQuery = uiState.activeHighlightQuery,
                            liveSelectionStart = localLiveStart,
                            liveSelectionEnd = localLiveEnd,
                            accentColor = palette.accent
                        )

                        var textLayoutResult by remember(nodeKey, para) { mutableStateOf<TextLayoutResult?>(null) }
                        var textCoords by remember(nodeKey) { mutableStateOf<LayoutCoordinates?>(null) }

                        fun registerNode() {
                            val l = textLayoutResult
                            val c = textCoords
                            if (l != null && c != null && c.isAttached) {
                                pageParagraphNodes[nodeKey] = MeasuredParagraphNode(para, c, l)
                            }
                        }

                        DisposableEffect(nodeKey) {
                            onDispose {
                                pageParagraphNodes.remove(nodeKey)
                            }
                        }

                        Text(
                            text = annotated,
                            style = paraStyle,
                            softWrap = true,
                            overflow = TextOverflow.Visible,
                            onTextLayout = { layoutResult ->
                                textLayoutResult = layoutResult
                                registerNode()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    textCoords = coords
                                    registerNode()
                                }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Custom vertical layout for a single page in [ReflowablePagedViewport] that measures every
 * paragraph with unconstrained height (`Constraints(minWidth = maxWidth, maxWidth = maxWidth)`),
 * matching [ReaderPaginator.paginateWithMeasurer] 1:1 so Compose never clips the last line of a
 * paragraph due to cumulative subpixel height differences.
 */
@Composable
private fun UnclippedPageColumn(
    paragraphSpacingDp: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val gapPx = with(density) { paragraphSpacingDp.roundToPx().coerceAtLeast(0) }
    Layout(
        content = content,
        modifier = modifier
    ) { measurables, constraints ->
        val childConstraints = Constraints(
            minWidth = constraints.maxWidth,
            maxWidth = constraints.maxWidth,
            minHeight = 0,
            maxHeight = Constraints.Infinity
        )
        val placeables = measurables.map { it.measure(childConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            var y = 0
            for (placeable in placeables) {
                placeable.placeRelative(0, y)
                if (placeable.height > 0) {
                    y += placeable.height + gapPx
                }
            }
        }
    }
}

/**
 * Builds a [PendingHighlightSelection] that includes both the selected range and the next
 * ~600 characters of the chapter so the user can also extend a highlight across page boundaries
 * inside [CreateHighlightDialog].
 */
private fun buildCrossPageHighlightSelection(
    chapter: BookChapter,
    selStartInChapter: Int,
    selEndInChapter: Int
): PendingHighlightSelection? {
    val fullChapterText = ReaderPaginator.buildChapterFullText(chapter)
    if (fullChapterText.isEmpty()) return null

    val clampedStart = selStartInChapter.coerceIn(0, fullChapterText.length)
    val clampedEnd = selEndInChapter.coerceIn(clampedStart, fullChapterText.length)
    if (clampedEnd <= clampedStart) return null

    // Start window at the beginning of the paragraph containing clampedStart
    val paraStart = fullChapterText.lastIndexOf('\n', (clampedStart - 1).coerceAtLeast(0))
        .let { if (it < 0) 0 else it + 1 }

    // Extend window at least 650 characters past clampedEnd (snapped to paragraph or word boundary)
    // so the continuation onto the next page is always included!
    val rawWindowEnd = min(fullChapterText.length, max(clampedEnd + 650, paraStart + 900))
    val nextNewline = fullChapterText.indexOf('\n', rawWindowEnd)
    val windowEnd = if (nextNewline in rawWindowEnd..(rawWindowEnd + 350)) {
        nextNewline
    } else {
        rawWindowEnd
    }

    val passageSlice = fullChapterText.substring(paraStart, windowEnd).trimEnd()
    if (passageSlice.isEmpty()) return null

    return PendingHighlightSelection(
        chapterIndex = chapter.index,
        passageBaseCharInChapter = paraStart,
        fullPassageText = passageSlice,
        selectionStart = (clampedStart - paraStart).coerceIn(0, passageSlice.length),
        selectionEnd = (clampedEnd - paraStart).coerceIn(0, passageSlice.length)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReflowableInfiniteScrollViewport(
    uiState: ReaderUiState,
    epubUriString: String,
    viewportHeightDp: Dp,
    bodyFirstLineStyle: TextStyle,
    bodyContinuationStyle: TextStyle,
    headingTextStyle: TextStyle,
    subheadingTextStyle: TextStyle,
    palette: ReaderSurfacePalette,
    onPositionChanged: (chapterIndex: Int, paragraphIndex: Int, charOffset: Int, progressPct: Float, isAtEnd: Boolean) -> Unit,
    onToggleHud: () -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit,
    onOpenImageFullscreen: (String) -> Unit,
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
                        isChapterTitle = true,
                        textAlignOverride = chapter.headingAlignOverride
                    )
                )
                val blocks = if (chapter.blocks.isNotEmpty()) {
                    chapter.blocks
                } else {
                    chapter.paragraphs.map { ChapterBlock(text = it) }
                }
                var runningCharOffset = 0
                for ((pIdx, block) in blocks.withIndex()) {
                    val baseChar = runningCharOffset
                    if (!block.isImage) {
                        runningCharOffset += block.text.length + 1
                    }
                    if (!block.isImage && pIdx == 0 && block.text.equals(chapter.title, ignoreCase = true)) {
                        continue
                    }
                    add(
                        PageParagraph(
                            chapterIndex = chapter.index,
                            paragraphIndex = pIdx,
                            text = block.text,
                            spans = block.spans,
                            charStartInChapter = baseChar,
                            charEndInChapter = baseChar + block.text.length,
                            imageEntryPath = block.imageEntryPath,
                            imageAspectRatio = block.imageAspectRatio,
                            imageIntrinsicWidth = block.imageIntrinsicWidth,
                            imageIntrinsicHeight = block.imageIntrinsicHeight,
                            isChapterTitle = false,
                            isSubheading = block.isSubheading,
                            textAlignOverride = block.textAlignOverride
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
                (if (uiState.currentCharOffset > 0) it.charEndInChapter > uiState.currentCharOffset else it.paragraphIndex >= uiState.currentParagraphIndex)
        }.coerceAtLeast(0)
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialListIndex)

    var lastJumpedChapter by remember { mutableIntStateOf(uiState.currentChapterIndex) }
    var lastJumpedPara by remember { mutableIntStateOf(uiState.currentParagraphIndex) }

    LaunchedEffect(uiState.currentChapterIndex, uiState.currentParagraphIndex, uiState.currentCharOffset) {
        if (abs(uiState.currentChapterIndex - lastJumpedChapter) > 0 ||
            abs(uiState.currentParagraphIndex - lastJumpedPara) > 6
        ) {
            val idx = flatItems.indexOfFirst {
                it.chapterIndex == uiState.currentChapterIndex &&
                    (if (uiState.currentCharOffset > 0) it.charEndInChapter > uiState.currentCharOffset else it.paragraphIndex >= uiState.currentParagraphIndex)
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
                onPositionChanged(item.chapterIndex, item.paragraphIndex, item.charStartInChapter, pct, atBottom)
            }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = uiState.settings.horizontalMarginDp.dp,
            end = uiState.settings.horizontalMarginDp.dp,
            top = uiState.settings.topMarginDp.coerceIn(0, 64).dp,
            bottom = uiState.settings.bottomMarginDp.coerceIn(0, 64).dp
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
                        intrinsicWidth = para.imageIntrinsicWidth,
                        intrinsicHeight = para.imageIntrinsicHeight,
                        maxHeightDp = viewportHeightDp * 0.55f,
                        palette = palette,
                        onTapZone = { onToggleHud() },
                        onOpenFullscreen = onOpenImageFullscreen
                    )
                }

                para.isChapterTitle -> {
                    val headingAlign = when (para.textAlignOverride) {
                        "LEFT" -> TextAlign.Start
                        "RIGHT" -> TextAlign.End
                        else -> TextAlign.Center
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp, bottom = 6.dp)
                    ) {
                        Text(
                            text = para.text,
                            style = headingTextStyle.copy(textAlign = headingAlign),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                else -> {
                    val chapterHighlights = remember(uiState.highlights, para.chapterIndex) {
                        uiState.highlights.filter { it.chapterIndex == para.chapterIndex }
                    }
                    val effectiveStyle = ReaderPaginator.resolveParagraphStyle(
                        isSubheading = para.isSubheading,
                        isContinuation = false,
                        isAsterism = para.isAsterism,
                        textAlignOverride = para.textAlignOverride,
                        bodyFirstLineStyle = bodyFirstLineStyle,
                        bodyContinuationStyle = bodyContinuationStyle,
                        subheadingStyle = subheadingTextStyle
                    )
                    InfiniteScrollInteractiveParagraph(
                        para = para,
                        chapters = uiState.chapters,
                        textStyle = effectiveStyle,
                        chapterHighlights = chapterHighlights,
                        activeSearchQuery = uiState.activeHighlightQuery,
                        accentColor = palette.accent,
                        onToggleHud = onToggleHud,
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

@Composable
private fun InfiniteScrollInteractiveParagraph(
    para: PageParagraph,
    chapters: List<BookChapter>,
    textStyle: TextStyle,
    chapterHighlights: List<HighlightEntity>,
    activeSearchQuery: String,
    accentColor: Color,
    onToggleHud: () -> Unit,
    onTapExistingHighlight: (HighlightEntity) -> Unit,
    onSelectTextForHighlight: (PendingHighlightSelection) -> Unit
) {
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var liveSelStart by remember { mutableIntStateOf(-1) }
    var liveSelEnd by remember { mutableIntStateOf(-1) }
    var dragAnchorChar by remember { mutableIntStateOf(0) }

    val annotated = rememberFormattedAndHighlightedParagraph(
        para = para,
        chapterHighlights = chapterHighlights,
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
            .pointerInput(para, chapterHighlights) {
                detectTapGestures { tapPos ->
                    val layout = layoutResult
                    if (layout != null && chapterHighlights.isNotEmpty()) {
                        val localChar = layout.getOffsetForPosition(tapPos).coerceIn(0, para.text.length)
                        val (localStart, localEnd) = findWordBoundsAt(para.text, localChar)
                        val tappedHighlight = chapterHighlights.firstOrNull { hl ->
                            val range = resolveHighlightLocalRange(para, hl) ?: return@firstOrNull false
                            max(range.first, localStart) < min(range.second, localEnd)
                        }
                        if (tappedHighlight != null) {
                            onTapExistingHighlight(tappedHighlight)
                            return@detectTapGestures
                        }
                    }
                    onToggleHud()
                }
            }
            .pointerInput(para.text, para.chapterIndex, para.charStartInChapter) {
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
                            val chapter = chapters.getOrNull(para.chapterIndex)
                            if (chapter != null) {
                                val selection = buildCrossPageHighlightSelection(
                                    chapter = chapter,
                                    selStartInChapter = para.charStartInChapter + s,
                                    selEndInChapter = para.charStartInChapter + e
                                )
                                if (selection != null) {
                                    onSelectTextForHighlight(selection)
                                }
                            }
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

@Composable
private fun EpubEmbeddedImage(
    epubUriString: String,
    entryPath: String,
    aspectRatio: Float,
    intrinsicWidth: Int = 0,
    intrinsicHeight: Int = 0,
    maxHeightDp: Dp,
    palette: ReaderSurfacePalette,
    onTapZone: (normalizedX: Float) -> Unit,
    onOpenFullscreen: (entryPath: String) -> Unit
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

    // If loading completed and no bitmap was retrieved (unsupported, missing, or corrupt),
    // collapse to 0 height so it never leaves a huge blank void!
    if (finishedLoading && bitmap == null) {
        Spacer(modifier = Modifier.height(0.dp))
        return
    }

    val safeAspect = aspectRatio.coerceIn(0.2f, 15.0f)
    val isWideDivider = safeAspect >= 2.0f || (intrinsicHeight in 1..220 && safeAspect >= 1.5f)
    val isSmallOrnament = !isWideDivider && (intrinsicHeight in 1..160 && intrinsicWidth in 1..160)
    val isDarkTheme = (palette.background.red * 0.299f + palette.background.green * 0.587f + palette.background.blue * 0.114f) < 0.5f
    val loaded = bitmap
    val hasAlpha = loaded?.hasAlpha() ?: true
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(entryPath, isWideDivider, isSmallOrnament) {
                detectTapGestures { tapPos ->
                    if (!isWideDivider && !isSmallOrnament && entryPath.isNotBlank()) {
                        onOpenFullscreen(entryPath)
                    } else {
                        val normX = if (size.width > 0) tapPos.x / size.width.toFloat() else 0.5f
                        onTapZone(normX)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (loaded != null) {
            if (isWideDivider || isSmallOrnament) {
                val intrinsicWidthDp = if (intrinsicWidth > 0) with(density) { intrinsicWidth.toDp() } else 120.dp
                val cardWidthDp = if (isSmallOrnament) {
                    intrinsicWidthDp.coerceIn(24.dp, 96.dp)
                } else {
                    intrinsicWidthDp.coerceIn(80.dp, 200.dp)
                }
                val cardHeightDp = (cardWidthDp / safeAspect).coerceIn(24.dp, if (isSmallOrnament) 80.dp else 48.dp)

                if (isDarkTheme && hasAlpha) {
                    Box(
                        modifier = Modifier
                            .width(cardWidthDp + 24.dp)
                            .height(cardHeightDp + 16.dp)
                            .background(Color(0xFFC7BFBF), RoundedCornerShape(4.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = entryPath.substringAfterLast('/'),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(cardHeightDp)
                        )
                    }
                } else {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = entryPath.substringAfterLast('/'),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .width(cardWidthDp)
                            .height(cardHeightDp)
                    )
                }
            } else {
                val containerModifier = if (isDarkTheme && hasAlpha) {
                    Modifier
                        .fillMaxWidth(0.92f)
                        .heightIn(max = maxHeightDp)
                        .background(Color(0xFFC7BFBF), RoundedCornerShape(4.dp))
                        .padding(8.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeightDp)
                }

                Box(
                    modifier = containerModifier,
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = entryPath.substringAfterLast('/'),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(safeAspect, matchHeightConstraintsFirst = false)
                    )
                }
            }
        } else if (!finishedLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isWideDivider) 40.dp else 120.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = palette.accent,
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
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
    onOpenStats: () -> Unit,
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
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenStats)
                ) {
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
                ReaderBookmarkButton(
                    isBookmarked = isBookmarked,
                    palette = palette,
                    onClick = onToggleBookmark
                )
                IndustrialButton(
                    text = "TOC",
                    onClick = onOpenContents,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = "Aa",
                    preserveCase = true,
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
private fun ReaderBookmarkButton(
    isBookmarked: Boolean,
    palette: ReaderSurfacePalette,
    onClick: () -> Unit
) {
    val bgColor = if (isBookmarked) palette.accent else palette.chromeBg
    val borderColor = if (isBookmarked) palette.accent else palette.chromeBorder
    val iconColor = if (isBookmarked) Color(0xFF0A0A0A) else palette.ink

    Box(
        modifier = Modifier
            .background(bgColor, RoundedCornerShape(2.dp))
            .border(1.dp, borderColor, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = 12.dp, height = 15.dp)) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.12f, h * 0.06f)
                lineTo(w * 0.88f, h * 0.06f)
                lineTo(w * 0.88f, h * 0.94f)
                lineTo(w * 0.50f, h * 0.68f)
                lineTo(w * 0.12f, h * 0.94f)
                close()
            }
            if (isBookmarked) {
                drawPath(path = path, color = iconColor, style = Fill)
            } else {
                drawPath(path = path, color = iconColor, style = Stroke(width = 1.6.dp.toPx()))
            }
        }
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
                        thumbColor = palette.mutedInk,
                        activeTrackColor = palette.mutedInk,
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
    inkColor: Color,
    indentFirstLine: Boolean,
    bodyLineHeightSp: TextUnit
): TextStyle {
    return remember(settings, inkColor, indentFirstLine, bodyLineHeightSp) {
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
        val textIndent = if (indentFirstLine) {
            TextIndent(firstLine = (settings.fontSizeSp * 1.45f).sp)
        } else {
            TextIndent.None
        }
        TextStyle(
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = settings.fontSizeSp.sp,
            lineHeight = bodyLineHeightSp,
            color = inkColor,
            textAlign = textAlign,
            textIndent = textIndent,
            hyphens = if (settings.hyphenation) Hyphens.Auto else Hyphens.None,
            lineBreak = LineBreak.Simple,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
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
            color = inkColor,
            textAlign = TextAlign.Center,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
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
            color = inkColor,
            textAlign = TextAlign.Center,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }
}

@Composable
private fun rememberFormattedAndHighlightedParagraph(
    para: PageParagraph,
    chapterHighlights: List<HighlightEntity>,
    activeSearchQuery: String,
    liveSelectionStart: Int,
    liveSelectionEnd: Int,
    accentColor: Color
): AnnotatedString {
    val text = para.text
    val inlineSpans = para.spans

    return remember(
        para,
        chapterHighlights,
        activeSearchQuery,
        liveSelectionStart,
        liveSelectionEnd,
        accentColor
    ) {
        val hasInlineSpans = inlineSpans.isNotEmpty()
        val hasHighlights = chapterHighlights.isNotEmpty()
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

                    val isSuperOrSub = (flags and (RichTextStyles.SUPERSCRIPT or RichTextStyles.SUBSCRIPT)) != 0
                    val spanFontSize = if (isSuperOrSub) 0.65.em else TextUnit.Unspecified

                    val baseline = when {
                        (flags and RichTextStyles.SUPERSCRIPT) != 0 -> BaselineShift(0.32f)
                        (flags and RichTextStyles.SUBSCRIPT) != 0 -> BaselineShift(-0.20f)
                        else -> null
                    }

                    addStyle(
                        style = SpanStyle(
                            fontSize = spanFontSize,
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

                // 2. Saved user highlights (exact chapter char-range overlap; legacy paragraph-index fallback)
                for (hl in chapterHighlights) {
                    val range = resolveHighlightLocalRange(para, hl) ?: continue
                    val hlColor = parseHexColor(hl.colorHex).copy(alpha = 0.38f)
                    addStyle(
                        style = SpanStyle(background = hlColor),
                        start = range.first,
                        end = range.second
                    )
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
                                background = accentColor.copy(alpha = 0.45f)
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
                                background = accentColor.copy(alpha = 0.52f)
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

/**
 * Resolves the local `[start, end)` character range within [para] covered by [hl],
 * or `null` if [hl] does not overlap [para].
 *
 * Range-based highlights (`hl.endOffset > hl.startOffset`) strictly use their chapter-wide
 * character span so duplicate occurrences of the same phrase elsewhere on the page or in the
 * chapter are never highlighted. Legacy highlights without character offsets
 * (`hl.endOffset <= hl.startOffset`, where `startOffset` stored `paragraphIndex`) fall back
 * to matching at most the first occurrence within that paragraph only.
 */
internal fun resolveHighlightLocalRange(
    para: PageParagraph,
    hl: HighlightEntity
): Pair<Int, Int>? {
    if (para.chapterIndex != hl.chapterIndex || para.text.isEmpty()) return null

    if (hl.endOffset > hl.startOffset) {
        val overlapStart = max(hl.startOffset, para.charStartInChapter)
        val overlapEnd = min(hl.endOffset, para.charEndInChapter)
        if (overlapEnd <= overlapStart) return null
        val localS = (overlapStart - para.charStartInChapter).coerceIn(0, para.text.length)
        val localE = (overlapEnd - para.charStartInChapter).coerceIn(0, para.text.length)
        return if (localE > localS) localS to localE else null
    }

    if (hl.selectedText.length < 2) return null
    if (hl.startOffset >= 0 && para.paragraphIndex != hl.startOffset) return null
    val idx = para.text.indexOf(hl.selectedText, ignoreCase = true)
    if (idx < 0) return null
    val end = (idx + hl.selectedText.length).coerceAtMost(para.text.length)
    return if (end > idx) idx to end else null
}
