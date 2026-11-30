package com.librilux.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.librilux.app.domain.model.ReaderScrollMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Native PDF reader view powered by Android's [PdfRenderer].
 * Supports both Paged mode (with pinch-to-zoom and tap zones) and Infinite Scroll mode,
 * plus optional Dark Mode color inversion.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PdfReaderView(
    fileUri: String,
    scrollMode: ReaderScrollMode,
    currentPageIndex: Int,
    invertColors: Boolean,
    backgroundColor: androidx.compose.ui.graphics.Color,
    accentColor: androidx.compose.ui.graphics.Color,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onToggleHud: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pdfHolder by remember(fileUri) { mutableStateOf<PdfRendererHolder?>(null) }
    var loadError by remember(fileUri) { mutableStateOf<String?>(null) }
    var pageCount by remember(fileUri) { mutableIntStateOf(1) }

    DisposableEffect(fileUri) {
        var openedHolder: PdfRendererHolder? = null
        runCatching {
            val pfd = context.contentResolver.openFileDescriptor(Uri.parse(fileUri), "r")
                ?: error("Unable to open PDF file descriptor.")
            val renderer = PdfRenderer(pfd)
            openedHolder = PdfRendererHolder(pfd, renderer)
            pdfHolder = openedHolder
            pageCount = renderer.pageCount.coerceAtLeast(1)
        }.onFailure { err ->
            loadError = err.message ?: "Failed to open PDF."
        }

        onDispose {
            openedHolder?.close()
        }
    }

    LaunchedEffect(pdfHolder, pageCount) {
        if (pdfHolder != null && pageCount > 0) {
            onPageChanged(currentPageIndex.coerceIn(0, pageCount - 1), pageCount)
        }
    }

    val colorFilter = remember(invertColors) {
        if (invertColors) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else null
    }

    val holder = pdfHolder
    if (loadError != null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = loadError ?: "Unable to render PDF.",
                style = MaterialTheme.typography.bodyLarge,
                color = accentColor
            )
        }
        return
    }

    if (holder == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = accentColor)
        }
        return
    }

    if (scrollMode == ReaderScrollMode.PAGED) {
        val pagerState = rememberPagerState(
            initialPage = currentPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
            pageCount = { pageCount }
        )

        LaunchedEffect(currentPageIndex) {
            val target = currentPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
                pagerState.scrollToPage(target)
            }
        }

        LaunchedEffect(pagerState, pageCount) {
            snapshotFlow { pagerState.currentPage }
                .distinctUntilChanged()
                .collect { page ->
                    onPageChanged(page, pageCount)
                }
        }

        HorizontalPager(
            state = pagerState,
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor)
        ) { pageIdx ->
            var scale by remember(pageIdx) { mutableFloatStateOf(1f) }
            var offset by remember(pageIdx) { mutableStateOf(Offset.Zero) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(pageIdx, pageCount) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.2f
                                }
                            },
                            onTap = { tapOffset ->
                                val width = size.width.toFloat()
                                when {
                                    tapOffset.x < width * 0.26f && scale <= 1.05f -> {
                                        if (pageIdx > 0) {
                                            scope.launch { pagerState.animateScrollToPage(pageIdx - 1) }
                                        }
                                    }
                                    tapOffset.x > width * 0.74f && scale <= 1.05f -> {
                                        if (pageIdx + 1 < pageCount) {
                                            scope.launch { pagerState.animateScrollToPage(pageIdx + 1) }
                                        }
                                    }
                                    else -> onToggleHud()
                                }
                            }
                        )
                    }
                    .pointerInput(pageIdx) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            offset = if (newScale > 1f) {
                                Offset(
                                    x = (offset.x + pan.x).coerceIn(-600f, 600f),
                                    y = (offset.y + pan.y).coerceIn(-900f, 900f)
                                )
                            } else {
                                Offset.Zero
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                PdfPageImage(
                    holder = holder,
                    pageIndex = pageIdx,
                    colorFilter = colorFilter,
                    accentColor = accentColor,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                )
            }
        }
    } else {
        // Infinite Scroll PDF Mode
        val listState = rememberLazyListState(
            initialFirstVisibleItemIndex = currentPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        )

        LaunchedEffect(listState, pageCount) {
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { idx ->
                    onPageChanged(idx, pageCount)
                }
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onToggleHud() })
                }
        ) {
            items(pageCount, key = { "pdf_page_$it" }) { pageIdx ->
                PdfPageImage(
                    holder = holder,
                    pageIndex = pageIdx,
                    colorFilter = colorFilter,
                    accentColor = accentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.72f)
                )
            }
        }
    }
}

@Composable
private fun PdfPageImage(
    holder: PdfRendererHolder,
    pageIndex: Int,
    colorFilter: ColorFilter?,
    accentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(holder, pageIndex) {
        mutableStateOf(holder.getCachedPage(pageIndex))
    }

    LaunchedEffect(holder, pageIndex) {
        if (bitmap == null) {
            bitmap = holder.renderPage(pageIndex)
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.Fit,
                colorFilter = colorFilter,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(color = accentColor)
        }
    }
}

private class PdfRendererHolder(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    private val mutex = Mutex()
    private val pageCache = object : LruCache<Int, Bitmap>(12 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount / 1024
    }

    fun getCachedPage(pageIndex: Int): Bitmap? = pageCache.get(pageIndex)

    suspend fun renderPage(pageIndex: Int): Bitmap? = withContext(Dispatchers.IO) {
        pageCache.get(pageIndex)?.let { return@withContext it }
        mutex.withLock {
            pageCache.get(pageIndex)?.let { return@withLock it }
            runCatching {
                if (pageIndex !in 0 until renderer.pageCount) return@runCatching null
                renderer.openPage(pageIndex).use { page ->
                    val targetWidth = 1080
                    val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
                    val targetHeight = (targetWidth * aspect).toInt().coerceIn(400, 2400)
                    val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    pageCache.put(pageIndex, bmp)
                    bmp
                }
            }.getOrNull()
        }
    }

    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

