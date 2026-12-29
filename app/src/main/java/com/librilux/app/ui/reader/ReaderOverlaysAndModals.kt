package com.librilux.app.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.librilux.app.data.local.entity.BookmarkEntity
import com.librilux.app.data.local.entity.HighlightEntity
import com.librilux.app.data.storage.EpubImageCache
import com.librilux.app.domain.model.BookChapter
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.InBookSearchResult
import com.librilux.app.domain.model.ReaderFontFamily
import com.librilux.app.domain.model.ReaderFontWeight
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderTextAlign
import com.librilux.app.domain.model.ReaderTextColorPreset
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.ui.library.IndustrialTextField
import com.librilux.app.ui.library.IndustrialToggleRow
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialConfirmDialog
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.PitchBlack
import com.librilux.app.ui.theme.TechnicalBadge
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class ReaderSettingsSubmenu {
    NONE,
    MARGINS,
    PARAGRAPH
}

/**
 * In-Reader Typography, Theme, and Layout Settings Modal.
 */
@Composable
fun ReaderSettingsModal(
    settings: ReaderSettings,
    isPdf: Boolean,
    onDismiss: () -> Unit,
    onSelectTheme: (ReaderThemeMode) -> Unit,
    onSelectTextColorPreset: (ReaderTextColorPreset) -> Unit,
    onChangeTextBrightness: (Int) -> Unit,
    onSelectScrollMode: (ReaderScrollMode) -> Unit,
    onSelectFontFamily: (ReaderFontFamily) -> Unit,
    onSelectFontWeight: (ReaderFontWeight) -> Unit,
    onChangeFontSize: (Float) -> Unit,
    onChangeLineHeight: (Float) -> Unit,
    onChangeParagraphSpacing: (Int) -> Unit,
    onChangeMargins: (Int) -> Unit,
    onChangeTopMargin: (Int) -> Unit,
    onChangeBottomMargin: (Int) -> Unit,
    onApplyMarginPreset: (horizontalDp: Int, topDp: Int, bottomDp: Int) -> Unit,
    onSelectTextAlign: (ReaderTextAlign) -> Unit,
    onToggleHyphenation: (Boolean) -> Unit,
    onToggleFirstLineIndent: (Boolean) -> Unit,
    onToggleBreakParagraphs: (Boolean) -> Unit,
    onToggleImmersiveFullscreen: (Boolean) -> Unit,
    onTogglePdfInvert: (Boolean) -> Unit
) {
    val colors = LibriluxTheme.colors
    val config = LocalConfiguration.current
    val maxModalHeightDp = (config.screenHeightDp * 0.85f).coerceAtLeast(380f).dp
    var activeSubmenu by remember { mutableStateOf(ReaderSettingsSubmenu.NONE) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = maxModalHeightDp)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Pinned Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (activeSubmenu != ReaderSettingsSubmenu.NONE) {
                        IndustrialButton(
                            text = "← Back",
                            onClick = { activeSubmenu = ReaderSettingsSubmenu.NONE }
                        )
                    }
                    Text(
                        text = when (activeSubmenu) {
                            ReaderSettingsSubmenu.NONE -> "Reader Settings"
                            ReaderSettingsSubmenu.MARGINS -> "Page Margins"
                            ReaderSettingsSubmenu.PARAGRAPH -> "Paragraph Settings"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(text = "Done", onClick = onDismiss)
                }

                DotMatrixDivider()

                // Scrollable Settings Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (activeSubmenu) {
                        ReaderSettingsSubmenu.MARGINS -> {
                            SettingSectionLabel("Presets")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OptionChip(
                                    label = "Compact",
                                    selected = settings.horizontalMarginDp == 12 && settings.topMarginDp == 4 && settings.bottomMarginDp == 4,
                                    onClick = { onApplyMarginPreset(12, 4, 4) },
                                    modifier = Modifier.weight(1f)
                                )
                                OptionChip(
                                    label = "Default",
                                    selected = settings.horizontalMarginDp == 20 && settings.topMarginDp == 12 && settings.bottomMarginDp == 12,
                                    onClick = { onApplyMarginPreset(20, 12, 12) },
                                    modifier = Modifier.weight(1f)
                                )
                                OptionChip(
                                    label = "Spacious",
                                    selected = settings.horizontalMarginDp == 32 && settings.topMarginDp == 24 && settings.bottomMarginDp == 24,
                                    onClick = { onApplyMarginPreset(32, 24, 24) },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            SettingSliderRow(
                                label = "Side Margins",
                                valueText = "${settings.horizontalMarginDp} dp",
                                value = settings.horizontalMarginDp.toFloat(),
                                valueRange = 8f..48f,
                                onValueChange = { onChangeMargins(it.roundToInt()) },
                                onDecrement = { onChangeMargins(settings.horizontalMarginDp - 4) },
                                onIncrement = { onChangeMargins(settings.horizontalMarginDp + 4) }
                            )

                            SettingSliderRow(
                                label = "Top Margin",
                                valueText = "${settings.topMarginDp} dp",
                                value = settings.topMarginDp.toFloat(),
                                valueRange = 0f..64f,
                                onValueChange = { onChangeTopMargin(it.roundToInt()) },
                                onDecrement = { onChangeTopMargin(settings.topMarginDp - 4) },
                                onIncrement = { onChangeTopMargin(settings.topMarginDp + 4) }
                            )

                            SettingSliderRow(
                                label = "Bottom Margin",
                                valueText = "${settings.bottomMarginDp} dp",
                                value = settings.bottomMarginDp.toFloat(),
                                valueRange = 0f..64f,
                                onValueChange = { onChangeBottomMargin(it.roundToInt()) },
                                onDecrement = { onChangeBottomMargin(settings.bottomMarginDp - 4) },
                                onIncrement = { onChangeBottomMargin(settings.bottomMarginDp + 4) }
                            )
                        }

                        ReaderSettingsSubmenu.PARAGRAPH -> {
                            SettingSliderRow(
                                label = "Paragraph Spacing",
                                valueText = "${settings.paragraphSpacingDp} dp",
                                value = settings.paragraphSpacingDp.toFloat(),
                                valueRange = 0f..24f,
                                onValueChange = { onChangeParagraphSpacing(it.roundToInt()) },
                                onDecrement = { onChangeParagraphSpacing(settings.paragraphSpacingDp - 2) },
                                onIncrement = { onChangeParagraphSpacing(settings.paragraphSpacingDp + 2) }
                            )

                            SettingSectionLabel("Paragraph Layout")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ReaderTextAlign.entries.forEach { align ->
                                    OptionChip(
                                        label = align.label,
                                        selected = settings.textAlign == align,
                                        onClick = { onSelectTextAlign(align) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                OptionChip(
                                    label = if (settings.hyphenation) "Hyphens: On" else "Hyphens: Off",
                                    selected = settings.hyphenation,
                                    onClick = { onToggleHyphenation(!settings.hyphenation) },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            IndustrialToggleRow(
                                checked = settings.firstLineIndent,
                                onCheckedChange = onToggleFirstLineIndent,
                                title = "Indent first line of paragraphs",
                                subtitle = "Adds a classic book indentation at the beginning of each paragraph."
                            )

                            IndustrialToggleRow(
                                checked = settings.breakParagraphsAcrossPages,
                                onCheckedChange = onToggleBreakParagraphs,
                                title = "Break paragraphs across pages",
                                subtitle = "Splits paragraphs across page boundaries so every page fills to the exact same height."
                            )
                        }

                        ReaderSettingsSubmenu.NONE -> {
                            // 1. Reader Theme
                            SettingSectionLabel("Theme")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ReaderThemeMode.entries.forEach { mode ->
                                    OptionChip(
                                        label = mode.label,
                                        selected = settings.themeMode == mode,
                                        onClick = { onSelectTheme(mode) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            // 2. Scroll Style (Paged vs Infinite Scroll)
                            SettingSectionLabel("Scroll Style")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ReaderScrollMode.entries.forEach { mode ->
                                    OptionChip(
                                        label = mode.label,
                                        selected = settings.scrollMode == mode,
                                        onClick = { onSelectScrollMode(mode) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            if (isPdf) {
                                IndustrialToggleRow(
                                    checked = settings.pdfInvertInDarkMode,
                                    onCheckedChange = onTogglePdfInvert,
                                    title = "Invert PDF colors in dark mode",
                                    subtitle = "Renders white PDF pages as dark pages."
                                )
                                IndustrialToggleRow(
                                    checked = settings.immersiveFullscreen,
                                    onCheckedChange = onToggleImmersiveFullscreen,
                                    title = "Hide status and navigation bars",
                                    subtitle = "Fullscreen reading mode (swipe from screen edge to peek system bars)."
                                )
                            } else {
                                // 3. Text Color & Softness
                                SettingSectionLabel("Text Color")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ReaderTextColorPreset.entries.forEach { preset ->
                                        OptionChip(
                                            label = preset.label,
                                            selected = settings.textColorPreset == preset,
                                            onClick = { onSelectTextColorPreset(preset) }
                                        )
                                    }
                                }

                                SettingSliderRow(
                                    label = "Text Brightness / Softness",
                                    valueText = "${settings.textBrightnessPercent}%",
                                    value = settings.textBrightnessPercent.toFloat(),
                                    valueRange = 45f..100f,
                                    onValueChange = { onChangeTextBrightness(it.roundToInt()) },
                                    onDecrement = { onChangeTextBrightness(settings.textBrightnessPercent - 5) },
                                    onIncrement = { onChangeTextBrightness(settings.textBrightnessPercent + 5) }
                                )

                                // 4. Font Family
                                SettingSectionLabel("Font")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ReaderFontFamily.entries.forEach { fam ->
                                        OptionChip(
                                            label = fam.label,
                                            selected = settings.fontFamily == fam,
                                            onClick = { onSelectFontFamily(fam) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                // 5. Font Style / Weight
                                SettingSectionLabel("Font Weight")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ReaderFontWeight.entries.forEach { weight ->
                                        OptionChip(
                                            label = weight.label,
                                            selected = settings.fontWeight == weight,
                                            onClick = { onSelectFontWeight(weight) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                // 6. Text Size
                                SettingSliderRow(
                                    label = "Text Size",
                                    valueText = "${settings.fontSizeSp.roundToInt()} sp",
                                    value = settings.fontSizeSp,
                                    valueRange = 12f..32f,
                                    onValueChange = onChangeFontSize,
                                    onDecrement = { onChangeFontSize(settings.fontSizeSp - 1f) },
                                    onIncrement = { onChangeFontSize(settings.fontSizeSp + 1f) }
                                )

                                // 7. Line Spacing
                                SettingSliderRow(
                                    label = "Line Spacing",
                                    valueText = "%.2fx".format(settings.lineHeightMultiplier),
                                    value = settings.lineHeightMultiplier,
                                    valueRange = 1.1f..2.2f,
                                    onValueChange = onChangeLineHeight,
                                    onDecrement = { onChangeLineHeight(settings.lineHeightMultiplier - 0.1f) },
                                    onIncrement = { onChangeLineHeight(settings.lineHeightMultiplier + 0.1f) }
                                )

                                // 8. Paragraph Submenu Entry Row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                        .clickable { activeSubmenu = ReaderSettingsSubmenu.PARAGRAPH }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Paragraph Settings",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.inkPrimary
                                        )
                                        Text(
                                            text = "Spacing: ${settings.paragraphSpacingDp} dp • ${settings.textAlign.label} • Indent: ${if (settings.firstLineIndent) "On" else "Off"} • Split: ${if (settings.breakParagraphsAcrossPages) "On" else "Off"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkMuted
                                        )
                                    }
                                    IndustrialButton(
                                        text = "Paragraph →",
                                        onClick = { activeSubmenu = ReaderSettingsSubmenu.PARAGRAPH }
                                    )
                                }

                                // 9. Margins Submenu Entry Row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                        .clickable { activeSubmenu = ReaderSettingsSubmenu.MARGINS }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Page Margins",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.inkPrimary
                                        )
                                        Text(
                                            text = "Side: ${settings.horizontalMarginDp} dp • Top: ${settings.topMarginDp} dp • Bottom: ${settings.bottomMarginDp} dp",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkMuted
                                        )
                                    }
                                    IndustrialButton(
                                        text = "Margins →",
                                        onClick = { activeSubmenu = ReaderSettingsSubmenu.MARGINS }
                                    )
                                }

                                IndustrialToggleRow(
                                    checked = settings.immersiveFullscreen,
                                    onCheckedChange = onToggleImmersiveFullscreen,
                                    title = "Hide status and navigation bars",
                                    subtitle = "Fullscreen reading mode (swipe from screen edge to peek system bars)."
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Modal with 3 tabs: Chapters (TOC), Bookmarks, and Highlights.
 */
@Composable
fun ReaderNavigationModal(
    chapters: List<BookChapter>,
    currentChapterIndex: Int,
    bookmarks: List<BookmarkEntity>,
    highlights: List<HighlightEntity>,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onSelectChapter: (Int) -> Unit,
    onSelectBookmark: (BookmarkEntity) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onSelectHighlight: (HighlightEntity) -> Unit,
    onDeleteHighlight: (Long) -> Unit
) {
    val colors = LibriluxTheme.colors
    var activeTab by remember { mutableIntStateOf(initialTab) }
    var bookmarkPendingDelete by remember { mutableStateOf<BookmarkEntity?>(null) }
    var highlightPendingDelete by remember { mutableStateOf<HighlightEntity?>(null) }

    // Keep at least one chapter of context above the current chapter when the TOC opens.
    val tocAnchorIndex = if (chapters.isEmpty()) {
        0
    } else {
        (currentChapterIndex - 1).coerceIn(0, chapters.lastIndex)
    }
    val chaptersListState = rememberLazyListState(initialFirstVisibleItemIndex = tocAnchorIndex)

    // Auto-scroll the table of contents to the chapter the user is currently reading.
    LaunchedEffect(activeTab, currentChapterIndex, chapters.size) {
        if (activeTab == 0 && chapters.isNotEmpty()) {
            chaptersListState.scrollToItem(tocAnchorIndex)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.84f)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Contents & Notes",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(text = "Close", onClick = onDismiss)
                }

                // Tab Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OptionChip(
                        label = "Chapters (${chapters.size})",
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    OptionChip(
                        label = "Bookmarks (${bookmarks.size})",
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                    OptionChip(
                        label = "Highlights (${highlights.size})",
                        selected = activeTab == 2,
                        onClick = { activeTab = 2 },
                        modifier = Modifier.weight(1f)
                    )
                }

                DotMatrixDivider()

                Box(modifier = Modifier.weight(1f)) {
                    when (activeTab) {
                        0 -> {
                            if (chapters.isEmpty()) {
                                EmptyTabMessage("No chapters available.")
                            } else {
                                LazyColumn(
                                    state = chaptersListState,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(chapters, key = { "toc_${it.index}" }) { chapter ->
                                        val isCurrent = chapter.index == currentChapterIndex
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    if (isCurrent) colors.surfaceElevated else colors.background,
                                                    RoundedCornerShape(2.dp)
                                                )
                                                .border(
                                                    1.dp,
                                                    if (isCurrent) colors.accentOrange else colors.gridLine,
                                                    RoundedCornerShape(2.dp)
                                                )
                                                .clickable {
                                                    onSelectChapter(chapter.index)
                                                    onDismiss()
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = chapter.title,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                                ),
                                                color = if (isCurrent) colors.accentOrange else colors.inkPrimary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "#${chapter.index + 1}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.inkMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            if (bookmarks.isEmpty()) {
                                EmptyTabMessage("No bookmarks yet. Tap the bookmark button in the top bar while reading.")
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(bookmarks, key = { "bm_${it.id}" }) { bm ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                                .clickable {
                                                    onSelectBookmark(bm)
                                                    onDismiss()
                                                }
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "${bm.chapterTitle ?: "Chapter ${bm.chapterIndex + 1}"} • ${bm.progressPercent.roundToInt()}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.accentOrange
                                                )
                                                IndustrialButton(
                                                    text = "Delete",
                                                    onClick = { bookmarkPendingDelete = bm },
                                                    isDestructive = true,
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                            Text(
                                                text = bm.snippet,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.inkPrimary,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!bm.note.isNullOrBlank()) {
                                                Text(
                                                    text = "Note: ${bm.note}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.inkMuted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        2 -> {
                            if (highlights.isEmpty()) {
                                EmptyTabMessage("No highlights yet. Long-press and drag across words while reading to highlight text.")
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(highlights, key = { "hl_${it.id}" }) { hl ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                                .clickable {
                                                    onSelectHighlight(hl)
                                                    onDismiss()
                                                }
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(10.dp)
                                                            .background(parseHexColor(hl.colorHex))
                                                    )
                                                    Text(
                                                        text = "Chapter ${hl.chapterIndex + 1}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.inkMuted
                                                    )
                                                }
                                                IndustrialButton(
                                                    text = "Delete",
                                                    onClick = { highlightPendingDelete = hl },
                                                    isDestructive = true,
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                            Text(
                                                text = "“${hl.selectedText}”",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.inkPrimary,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!hl.note.isNullOrBlank()) {
                                                Text(
                                                    text = "Note: ${hl.note}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.accentOrange
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingBookmark = bookmarkPendingDelete
    if (pendingBookmark != null) {
        ConfirmDeleteBookmarkDialog(
            bookmark = pendingBookmark,
            onDismiss = { bookmarkPendingDelete = null },
            onConfirmDelete = {
                onDeleteBookmark(pendingBookmark.id)
                bookmarkPendingDelete = null
            }
        )
    }

    val pendingDelete = highlightPendingDelete
    if (pendingDelete != null) {
        ConfirmDeleteHighlightDialog(
            highlight = pendingDelete,
            onDismiss = { highlightPendingDelete = null },
            onConfirmDelete = {
                onDeleteHighlight(pendingDelete.id)
                highlightPendingDelete = null
            }
        )
    }
}

/**
 * In-Book Full-Text Search Modal with inline query highlighting in search result snippets.
 */
@Composable
fun ReaderSearchModal(
    query: String,
    results: List<InBookSearchResult>,
    onQueryChange: (String) -> Unit,
    onSelectResult: (InBookSearchResult) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        if (query.isBlank()) {
            delay(120)
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.84f)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Search in Book",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(text = "Close", onClick = onDismiss)
                }

                // Search input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(colors.background, RoundedCornerShape(2.dp))
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Enter text to search...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkMuted.copy(alpha = 0.6f)
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.accentOrange),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )
                    }
                    if (query.isNotEmpty()) {
                        IndustrialButton(
                            text = "Clear",
                            onClick = {
                                onQueryChange("")
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        )
                    }
                }

                Text(
                    text = if (query.trim().length < 2) {
                        "Type at least 2 characters"
                    } else {
                        "${results.size} matches found"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange
                )

                DotMatrixDivider()

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(
                        results,
                        key = { "${it.chapterIndex}_${it.paragraphIndex}_${it.matchOffsetInParagraph}" }
                    ) { match ->
                        val highlightedSnippet = rememberHighlightedSearchSnippet(
                            snippet = match.snippet,
                            query = match.matchQuery,
                            highlightBg = colors.accentOrange.copy(alpha = 0.42f),
                            highlightFg = colors.inkPrimary
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                .clickable {
                                    onSelectResult(match)
                                    onDismiss()
                                }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = match.chapterTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accentOrange
                            )
                            Text(
                                text = highlightedSnippet,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberHighlightedSearchSnippet(
    snippet: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color
): AnnotatedString {
    return remember(snippet, query, highlightBg, highlightFg) {
        if (query.length < 2) {
            AnnotatedString(snippet)
        } else {
            buildAnnotatedString {
                append(snippet)
                var start = 0
                while (start < snippet.length) {
                    val idx = snippet.indexOf(query, startIndex = start, ignoreCase = true)
                    if (idx < 0) break
                    val end = (idx + query.length).coerceAtMost(snippet.length)
                    addStyle(
                        style = SpanStyle(
                            background = highlightBg,
                            color = highlightFg,
                            fontWeight = FontWeight.Bold
                        ),
                        start = idx,
                        end = end
                    )
                    start = end
                }
            }
        }
    }
}

/**
 * Data holder for launching [CreateHighlightDialog] with an initial character selection range.
 * [passageBaseCharInChapter] is the chapter-level character offset where [fullPassageText] starts,
 * and [fullPassageText] includes continuation text from the next page so selections can span across pages.
 */
data class PendingHighlightSelection(
    val chapterIndex: Int,
    val passageBaseCharInChapter: Int,
    val fullPassageText: String,
    val selectionStart: Int,
    val selectionEnd: Int
)

/**
 * Dialog for creating a highlight on a specific selected string (including cross-page selections).
 */
@Composable
fun CreateHighlightDialog(
    selection: PendingHighlightSelection,
    onDismiss: () -> Unit,
    onConfirmHighlight: (
        selectedText: String,
        startCharInChapter: Int,
        endCharInChapter: Int,
        colorHex: String,
        note: String?
    ) -> Unit
) {
    val colors = LibriluxTheme.colors
    val context = LocalContext.current
    val fullText = selection.fullPassageText

    var selStart by remember(selection) {
        mutableIntStateOf(selection.selectionStart.coerceIn(0, fullText.length))
    }
    var selEnd by remember(selection) {
        mutableIntStateOf(selection.selectionEnd.coerceIn(selStart, fullText.length))
    }
    var anchorChar by remember(selection) { mutableIntStateOf(selStart) }
    var note by remember { mutableStateOf("") }
    var selectedColorHex by remember { mutableStateOf("#FF4F00") }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500L)
            copiedFeedback = false
        }
    }

    val selectedSubstring = remember(fullText, selStart, selEnd) {
        if (selEnd > selStart && selStart >= 0 && selEnd <= fullText.length) {
            fullText.substring(selStart, selEnd).trim()
        } else {
            ""
        }
    }

    val colorChoices = listOf(
        "#FF4F00" to "Orange",
        "#FFB300" to "Amber",
        "#00C853" to "Green",
        "#D71921" to "Red"
    )

    val activeHighlightColor = remember(selectedColorHex) {
        parseHexColor(selectedColorHex).copy(alpha = 0.42f)
    }

    val annotatedPassage = remember(fullText, selStart, selEnd, activeHighlightColor) {
        buildAnnotatedString {
            append(fullText)
            if (selEnd > selStart) {
                addStyle(
                    style = SpanStyle(
                        background = activeHighlightColor,
                        fontWeight = FontWeight.Bold
                    ),
                    start = selStart.coerceIn(0, fullText.length),
                    end = selEnd.coerceIn(0, fullText.length)
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Highlight Text",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(
                        text = "Select All",
                        onClick = {
                            selStart = 0
                            selEnd = fullText.length
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Text(
                    text = "Tap or drag across words below (includes next-page continuation):",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )

                // Interactive tap & drag word selector box (scrollable into next-page text)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .background(colors.background, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = annotatedPassage,
                        style = MaterialTheme.typography.bodyLarge.copy(color = colors.inkPrimary),
                        onTextLayout = { textLayoutResult = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(fullText) {
                                detectTapGestures { pos ->
                                    val layout = textLayoutResult ?: return@detectTapGestures
                                    val rawIdx = layout.getOffsetForPosition(pos).coerceIn(0, fullText.length)
                                    val (wStart, wEnd) = findWordBoundsAt(fullText, rawIdx)
                                    if (selEnd > selStart && rawIdx < selStart) {
                                        selStart = wStart
                                    } else if (selEnd > selStart && rawIdx > selEnd) {
                                        selEnd = wEnd
                                    } else {
                                        selStart = wStart
                                        selEnd = wEnd
                                        anchorChar = wStart
                                    }
                                }
                            }
                            .pointerInput(fullText) {
                                detectDragGestures(
                                    onDragStart = { pos ->
                                        val layout = textLayoutResult ?: return@detectDragGestures
                                        val rawIdx = layout.getOffsetForPosition(pos).coerceIn(0, fullText.length)
                                        val (wStart, wEnd) = findWordBoundsAt(fullText, rawIdx)
                                        anchorChar = wStart
                                        selStart = wStart
                                        selEnd = wEnd
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val layout = textLayoutResult ?: return@detectDragGestures
                                        val rawIdx = layout.getOffsetForPosition(change.position).coerceIn(0, fullText.length)
                                        val (wStart, wEnd) = findWordBoundsAt(fullText, rawIdx)
                                        selStart = min(anchorChar, wStart)
                                        selEnd = max(anchorChar + 1, wEnd).coerceAtMost(fullText.length)
                                    }
                                )
                            }
                    )
                }

                // Selected String Preview
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Selected String",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accentOrange
                    )
                    Text(
                        text = if (selectedSubstring.isNotEmpty()) "“$selectedSubstring”" else "Tap a word above to select",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = "Color",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    colorChoices.forEach { (hex, label) ->
                        val isSelected = selectedColorHex == hex
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) parseHexColor(hex) else colors.gridLine,
                                    shape = RoundedCornerShape(2.dp)
                                )
                                .clickable { selectedColorHex = hex }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(parseHexColor(hex))
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                IndustrialTextField(
                    label = "Note (Optional)",
                    value = note,
                    onValueChange = { note = it },
                    placeholder = "Add a note..."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HighlightCopyIconButton(
                        enabled = selectedSubstring.isNotEmpty(),
                        copied = copiedFeedback,
                        onClick = {
                            if (selectedSubstring.isNotEmpty()) {
                                copyTextToClipboard(context, selectedSubstring)
                                copiedFeedback = true
                            }
                        }
                    )
                    IndustrialButton(text = "Cancel", onClick = onDismiss)
                    HighlightSaveIconButton(
                        enabled = selectedSubstring.isNotEmpty(),
                        onClick = {
                            if (selectedSubstring.isNotEmpty()) {
                                var trimmedStart = selStart.coerceIn(0, fullText.length)
                                var trimmedEnd = selEnd.coerceIn(trimmedStart, fullText.length)
                                while (trimmedStart < trimmedEnd && fullText[trimmedStart].isWhitespace()) {
                                    trimmedStart++
                                }
                                while (trimmedEnd > trimmedStart && fullText[trimmedEnd - 1].isWhitespace()) {
                                    trimmedEnd--
                                }
                                val absStart = selection.passageBaseCharInChapter + trimmedStart
                                val absEnd = selection.passageBaseCharInChapter + trimmedEnd
                                onConfirmHighlight(
                                    selectedSubstring,
                                    absStart,
                                    absEnd,
                                    selectedColorHex,
                                    note
                                )
                                onDismiss()
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Dialog opened when the user taps an existing highlight directly in the reader.
 * Allows changing color, editing the note, or deleting the highlight with a single tap.
 */
@Composable
fun ManageHighlightDialog(
    highlight: HighlightEntity,
    onDismiss: () -> Unit,
    onUpdateHighlight: (colorHex: String, note: String?) -> Unit,
    onDeleteHighlight: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val context = LocalContext.current
    var selectedColorHex by remember(highlight.id) { mutableStateOf(highlight.colorHex) }
    var note by remember(highlight.id) { mutableStateOf(highlight.note ?: "") }
    var copiedFeedback by remember(highlight.id) { mutableStateOf(false) }
    var showDeleteConfirmation by remember(highlight.id) { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500L)
            copiedFeedback = false
        }
    }

    val colorChoices = listOf(
        "#FF4F00" to "Orange",
        "#FFB300" to "Amber",
        "#00C853" to "Green",
        "#D71921" to "Red"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Highlight",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, parseHexColor(selectedColorHex), RoundedCornerShape(2.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = "“${highlight.selectedText}”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = "Color",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    colorChoices.forEach { (hex, label) ->
                        val isSelected = selectedColorHex == hex
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) parseHexColor(hex) else colors.gridLine,
                                    shape = RoundedCornerShape(2.dp)
                                )
                                .clickable { selectedColorHex = hex }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(parseHexColor(hex))
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                IndustrialTextField(
                    label = "Note",
                    value = note,
                    onValueChange = { note = it },
                    placeholder = "Add a note..."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IndustrialButton(
                        text = "Delete Highlight",
                        onClick = { showDeleteConfirmation = true },
                        isDestructive = true
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HighlightCopyIconButton(
                            enabled = highlight.selectedText.isNotBlank(),
                            copied = copiedFeedback,
                            onClick = {
                                if (highlight.selectedText.isNotBlank()) {
                                    copyTextToClipboard(context, highlight.selectedText)
                                    copiedFeedback = true
                                }
                            }
                        )
                        IndustrialButton(text = "Cancel", onClick = onDismiss)
                        HighlightSaveIconButton(
                            enabled = true,
                            onClick = {
                                onUpdateHighlight(selectedColorHex, note)
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        ConfirmDeleteHighlightDialog(
            highlight = highlight,
            onDismiss = { showDeleteConfirmation = false },
            onConfirmDelete = {
                showDeleteConfirmation = false
                onDeleteHighlight()
                onDismiss()
            }
        )
    }
}

/**
 * Confirmation dialog shown before permanently deleting a highlight.
 */
@Composable
fun ConfirmDeleteHighlightDialog(
    highlight: HighlightEntity,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val hasNote = !highlight.note.isNullOrBlank()

    IndustrialConfirmDialog(
        title = "Delete Highlight",
        message = if (hasNote) {
            "Are you sure you want to delete this highlight and its note? This cannot be undone."
        } else {
            "Are you sure you want to delete this highlight? This cannot be undone."
        },
        confirmLabel = "Delete",
        onDismiss = onDismiss,
        onConfirm = onConfirmDelete,
        previewContent = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, parseHexColor(highlight.colorHex), RoundedCornerShape(2.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "“${highlight.selectedText}”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (hasNote) {
                        Text(
                            text = "Note: ${highlight.note}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentOrange,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    )
}

/**
 * Confirmation dialog shown before permanently deleting a bookmark.
 */
@Composable
fun ConfirmDeleteBookmarkDialog(
    bookmark: BookmarkEntity,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val hasNote = !bookmark.note.isNullOrBlank()

    IndustrialConfirmDialog(
        title = "Delete Bookmark",
        message = if (hasNote) {
            "Are you sure you want to delete this bookmark and its note? This cannot be undone."
        } else {
            "Are you sure you want to delete this bookmark? This cannot be undone."
        },
        confirmLabel = "Delete",
        onDismiss = onDismiss,
        onConfirm = onConfirmDelete,
        previewContent = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${bookmark.chapterTitle ?: "Chapter ${bookmark.chapterIndex + 1}"} • ${bookmark.progressPercent.roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accentOrange
                    )
                    Text(
                        text = bookmark.snippet,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (hasNote) {
                        Text(
                            text = "Note: ${bookmark.note}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    )
}

/**
 * Finds the start and end indices of the token (word plus any attached punctuation)
 * surrounding [charOffset] in [text].
 */
internal fun findWordBoundsAt(text: String, charOffset: Int): Pair<Int, Int> {
    if (text.isEmpty()) return 0 to 0
    val clamped = charOffset.coerceIn(0, text.length - 1)
    var start = clamped
    while (start > 0 && !text[start - 1].isWhitespace()) {
        start--
    }
    var end = clamped
    while (end < text.length && !text[end].isWhitespace()) {
        end++
    }
    return start to max(start + 1, end)
}

/**
 * Seamless Series Reading banner displayed when the user finishes a book in a series
 * and the next volume in the series is available in their library.
 */
@Composable
fun SeriesCompletionBanner(
    nextBook: BookItem,
    onOpenNextBook: (BookItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TechnicalBadge(
                text = nextBook.formattedSeriesLabel ?: "Next in Series",
                accent = true
            )
            Text(
                text = "×",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkMuted,
                modifier = Modifier.clickable(onClick = onDismiss)
            )
        }

        Text(
            text = "Up Next: ${nextBook.title}",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = colors.inkPrimary
        )

        IndustrialButton(
            text = "Open Next Book →",
            onClick = { onOpenNextBook(nextBook) },
            isPrimary = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SettingSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = LibriluxTheme.colors.accentOrange
    )
}

@Composable
private fun OptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Box(
        modifier = modifier
            .background(
                if (selected) colors.accentOrange else colors.surfaceElevated,
                RoundedCornerShape(2.dp)
            )
            .border(
                1.dp,
                if (selected) colors.accentOrange else colors.gridLine,
                RoundedCornerShape(2.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            ),
            color = if (selected) colors.background else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IndustrialButton(
                    text = "−",
                    onClick = onDecrement,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentOrange
                )
                IndustrialButton(
                    text = "+",
                    onClick = onIncrement,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = colors.accentOrange,
                activeTrackColor = colors.accentOrange,
                inactiveTrackColor = colors.gridLine
            )
        )
    }
}

@Composable
private fun EmptyTabMessage(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = LibriluxTheme.colors.inkMuted
        )
    }
}

internal fun parseHexColor(hex: String): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(Color(0xFFFF4F00))
}

/**
 * Industrial floating return pill that appears when jumping around the book
 * (search, table of contents, bookmarks, scroll/scrub bar) allowing the user to snap back.
 */
@Composable
fun ReturnToPagePrompt(
    pageNumber: Int,
    onReturn: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = modifier
            .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
            .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onReturn),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "←",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.accentOrange
            )
            Text(
                text = "Return $pageNumber",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.inkPrimary
            )
        }

        Box(
            modifier = Modifier
                .size(width = 1.dp, height = 12.dp)
                .background(colors.gridLine)
        )

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(2.dp))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = colors.inkMuted
            )
        }
    }
}

private fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Highlight", text))
}

@Composable
private fun HighlightCopyIconButton(
    enabled: Boolean,
    copied: Boolean,
    onClick: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val bgColor = if (!enabled) colors.surface else colors.surfaceElevated
    val borderColor = when {
        !enabled -> colors.gridLine
        copied -> colors.accentOrange
        else -> colors.gridLine
    }
    val iconColor = when {
        !enabled -> colors.inkMuted.copy(alpha = 0.5f)
        copied -> colors.accentOrange
        else -> colors.inkPrimary
    }

    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(2.dp))
            .semantics { contentDescription = if (copied) "Copied" else "Copy highlighted text" }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = bgColor,
        shape = RoundedCornerShape(2.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val strokeW = 1.6.dp.toPx()
                val w = size.width
                val h = size.height
                if (copied) {
                    val checkPath = Path().apply {
                        moveTo(w * 0.16f, h * 0.54f)
                        lineTo(w * 0.42f, h * 0.78f)
                        lineTo(w * 0.86f, h * 0.24f)
                    }
                    drawPath(
                        path = checkPath,
                        color = iconColor,
                        style = Stroke(width = strokeW, cap = StrokeCap.Square, join = StrokeJoin.Miter)
                    )
                } else {
                    // Back sheet (offset top-left)
                    val backPath = Path().apply {
                        moveTo(w * 0.68f, h * 0.28f)
                        lineTo(w * 0.68f, h * 0.10f)
                        lineTo(w * 0.14f, h * 0.10f)
                        lineTo(w * 0.14f, h * 0.72f)
                        lineTo(w * 0.34f, h * 0.72f)
                    }
                    drawPath(
                        path = backPath,
                        color = iconColor,
                        style = Stroke(width = strokeW, cap = StrokeCap.Square, join = StrokeJoin.Miter)
                    )
                    // Front sheet (bottom-right)
                    drawRect(
                        color = iconColor,
                        topLeft = Offset(w * 0.34f, h * 0.28f),
                        size = Size(w * 0.54f, h * 0.62f),
                        style = Stroke(width = strokeW, join = StrokeJoin.Miter)
                    )
                }
            }
        }
    }
}

@Composable
private fun HighlightSaveIconButton(
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val bgColor = if (!enabled) colors.surface else colors.accentOrange
    val borderColor = if (!enabled) colors.gridLine else colors.accentOrange
    val iconColor = if (!enabled) colors.inkMuted.copy(alpha = 0.5f) else PitchBlack

    Surface(
        modifier = Modifier
            .widthIn(min = 80.dp)
            .clip(RoundedCornerShape(2.dp))
            .semantics { contentDescription = "Save highlight" }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = bgColor,
        shape = RoundedCornerShape(2.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(16.dp)) {
                val strokeW = 1.6.dp.toPx()
                val w = size.width
                val h = size.height
                // Floppy disk outer body with clipped top-right corner
                val bodyPath = Path().apply {
                    moveTo(w * 0.12f, h * 0.10f)
                    lineTo(w * 0.70f, h * 0.10f)
                    lineTo(w * 0.88f, h * 0.28f)
                    lineTo(w * 0.88f, h * 0.90f)
                    lineTo(w * 0.12f, h * 0.90f)
                    close()
                }
                drawPath(
                    path = bodyPath,
                    color = iconColor,
                    style = Stroke(width = strokeW, join = StrokeJoin.Miter)
                )
                // Top shutter slot
                drawRect(
                    color = iconColor,
                    topLeft = Offset(w * 0.30f, h * 0.10f),
                    size = Size(w * 0.34f, h * 0.28f),
                    style = Stroke(width = strokeW * 0.85f, join = StrokeJoin.Miter)
                )
                // Bottom label box
                drawRect(
                    color = iconColor,
                    topLeft = Offset(w * 0.26f, h * 0.56f),
                    size = Size(w * 0.48f, h * 0.34f),
                    style = Stroke(width = strokeW * 0.85f, join = StrokeJoin.Miter)
                )
            }
        }
    }
}

/**
 * Fullscreen pinch-to-zoom & pan viewer for embedded EPUB images.
 */
@Composable
fun FullscreenImageViewerDialog(
    epubUriString: String,
    entryPath: String,
    onDismiss: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val context = LocalContext.current
    var bitmap by remember(epubUriString, entryPath) {
        mutableStateOf<Bitmap?>(EpubImageCache.getCachedBitmap(entryPath))
    }
    var isLoading by remember(epubUriString, entryPath) { mutableStateOf(bitmap == null) }

    LaunchedEffect(epubUriString, entryPath) {
        val fullRes = EpubImageCache.loadFullResBitmap(context, epubUriString, entryPath)
        if (fullRes != null) {
            bitmap = fullRes
        }
        isLoading = false
    }

    var scale by remember(entryPath) { mutableFloatStateOf(1f) }
    var offset by remember(entryPath) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampOffset(raw: Offset, currentScale: Float): Offset {
        if (currentScale <= 1f || viewportSize.width <= 0 || viewportSize.height <= 0) {
            return Offset.Zero
        }
        val maxX = (viewportSize.width * (currentScale - 1f)) / 2f
        val maxY = (viewportSize.height * (currentScale - 1f)) / 2f
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY)
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF5000000))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Zoomable image canvas
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(entryPath) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            offset = if (newScale <= 1.01f) {
                                Offset.Zero
                            } else {
                                clampOffset(offset + pan, newScale)
                            }
                        }
                    }
                    .pointerInput(entryPath) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                    offset = Offset.Zero
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val loaded = bitmap
                if (loaded != null) {
                    val imgModifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                    if (loaded.hasAlpha()) {
                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offset.x
                                    translationY = offset.y
                                }
                                .padding(12.dp)
                                .background(Color(0xFFC7BFBF), RoundedCornerShape(4.dp))
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = loaded.asImageBitmap(),
                                contentDescription = entryPath.substringAfterLast('/'),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = entryPath.substringAfterLast('/'),
                            contentScale = ContentScale.Fit,
                            modifier = imgModifier
                        )
                    }
                } else if (isLoading) {
                    CircularProgressIndicator(color = colors.accentOrange)
                } else {
                    Text(
                        text = "Unable to load image",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkMuted
                    )
                }
            }

            // Floating industrial top control bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TechnicalBadge(
                    text = "${(scale * 100).roundToInt()}%",
                    accent = scale > 1.05f
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (scale > 1.05f) {
                        IndustrialButton(
                            text = "Reset",
                            onClick = {
                                scale = 1f
                                offset = Offset.Zero
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    IndustrialButton(
                        text = "Close",
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
