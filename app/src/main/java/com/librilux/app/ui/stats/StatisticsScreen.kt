package com.librilux.app.ui.stats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.librilux.app.domain.stats.BookPeriodBreakdown
import com.librilux.app.domain.stats.DayAverageMode
import com.librilux.app.domain.stats.HeatmapCell
import com.librilux.app.domain.stats.ReadingStatsAggregator
import com.librilux.app.domain.stats.StatsChartType
import com.librilux.app.domain.stats.StatsMetric
import com.librilux.app.domain.stats.StatsPeriod
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.PhosphorGreen
import com.librilux.app.ui.theme.PitchBlack
import com.librilux.app.ui.theme.TechnicalBadge
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun StatisticsScreen(
    uiState: StatisticsUiState,
    viewModel: StatisticsViewModel,
    onBackToLibrary: () -> Unit,
    backLabel: String = "← Library"
) {
    val colors = LibriluxTheme.colors
    BackHandler(onBack = onBackToLibrary)

    var scrubbedIndex by remember { mutableStateOf<Int?>(null) }
    var selectedHeatmapCell by remember { mutableStateOf<HeatmapCell?>(null) }
    var showDatePickerDialog by remember { mutableStateOf(false) }

    // Clear active scrub/selection whenever period, date, metric, or chart type changes
    LaunchedEffect(uiState.period, uiState.anchorDate, uiState.selectedMetric, uiState.chartType) {
        scrubbedIndex = null
        selectedHeatmapCell = null
    }

    val scrubbedPoint = scrubbedIndex?.let { idx -> uiState.chartPoints.getOrNull(idx) }
    val scrubbedAveragePoint = scrubbedIndex?.let { idx -> uiState.averageChartPoints.getOrNull(idx) }

    val periodTotalFormatted = remember(uiState.selectedMetric, uiState.summary) {
        when (uiState.selectedMetric) {
            StatsMetric.TIME -> ReadingStatsAggregator.formatDuration(uiState.summary.totalTimeMs)
            StatsMetric.PAGES -> ReadingStatsAggregator.formatMetricValue(StatsMetric.PAGES, uiState.summary.totalPages.toLong())
            StatsMetric.WORDS -> ReadingStatsAggregator.formatMetricValue(StatsMetric.WORDS, uiState.summary.totalWords.toLong())
            StatsMetric.BOOKS -> ReadingStatsAggregator.formatMetricValue(StatsMetric.BOOKS, uiState.summary.booksFinished.toLong())
            StatsMetric.HIGHLIGHTS -> ReadingStatsAggregator.formatMetricValue(StatsMetric.HIGHLIGHTS, uiState.summary.wordsHighlighted.toLong())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IndustrialButton(
                text = backLabel,
                onClick = onBackToLibrary,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            )
            Text(
                text = "Statistics",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            IndustrialButton(
                text = "Today",
                onClick = { viewModel.jumpToToday() },
                enabled = !uiState.isCurrentPeriod,
                isPrimary = !uiState.isCurrentPeriod,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )

        // 2. Scrollable Statistics Workbench
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Period Switcher: DAY | WEEK | MONTH | YEAR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .background(colors.surface, RoundedCornerShape(2.dp))
            ) {
                StatsPeriod.entries.forEachIndexed { idx, period ->
                    val selected = uiState.period == period
                    if (idx > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(36.dp)
                                .background(colors.gridLine)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .background(if (selected) colors.accentOrange else colors.surface)
                            .clickable { viewModel.selectPeriod(period) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = period.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) PitchBlack else colors.inkPrimary
                        )
                    }
                }
            }

            // Date Stepper: < [Period Range Label] >
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IndustrialButton(
                    text = "←",
                    onClick = { viewModel.stepPrevious() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(colors.surface, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .clickable { showDatePickerDialog = true }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = uiState.periodTitle,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IndustrialButton(
                    text = "→",
                    onClick = { viewModel.stepNext() },
                    enabled = uiState.canStepNext,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            // Primary Interactive Chart Workbench
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Metric Selector Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (metric in StatsMetric.entries) {
                        val selected = uiState.selectedMetric == metric
                        Box(
                            modifier = Modifier
                                .background(
                                    color = if (selected) colors.accentOrange else colors.surfaceElevated,
                                    shape = RoundedCornerShape(2.dp)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) colors.accentOrange else colors.gridLine,
                                    shape = RoundedCornerShape(2.dp)
                                )
                                .clickable { viewModel.selectMetric(metric) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = metric.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) PitchBlack else colors.inkPrimary
                            )
                        }
                    }
                }

                // Live Readout Header + Chart Type Toggle (LINE / BAR / HEATMAP)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val readoutValue = when {
                            scrubbedPoint != null -> scrubbedPoint.formattedValue
                            selectedHeatmapCell != null -> selectedHeatmapCell!!.formattedValue
                            else -> periodTotalFormatted
                        }
                        val readoutContext = when {
                            scrubbedPoint != null -> {
                                if (scrubbedAveragePoint != null) {
                                    "${scrubbedPoint.fullLabel} • AVG ${scrubbedAveragePoint.formattedValue}"
                                } else {
                                    scrubbedPoint.fullLabel
                                }
                            }
                            selectedHeatmapCell != null -> formatHeatmapDateLabel(selectedHeatmapCell!!.date)
                            else -> if (uiState.chartType == StatsChartType.HEATMAP) {
                                "Tap any day to inspect"
                            } else {
                                "Hold and drag graph to inspect"
                            }
                        }

                        Text(
                            text = readoutValue,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (scrubbedPoint != null || selectedHeatmapCell != null) {
                                colors.accentOrange
                            } else {
                                colors.inkPrimary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = readoutContext,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Chart Type Toggle
                    Row(
                        modifier = Modifier
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                            .background(colors.background, RoundedCornerShape(2.dp))
                    ) {
                        uiState.availableChartTypes.forEachIndexed { idx, type ->
                            val selected = uiState.chartType == type
                            if (idx > 0) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(26.dp)
                                        .background(colors.gridLine)
                                )
                            }
                            val shortLabel = when (type) {
                                StatsChartType.LINE -> "LINE"
                                StatsChartType.BAR -> "BAR"
                                StatsChartType.HEATMAP -> "MAP"
                            }
                            Box(
                                modifier = Modifier
                                    .height(26.dp)
                                    .background(if (selected) colors.inkPrimary else colors.background)
                                    .clickable { viewModel.selectChartType(type) }
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = shortLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) colors.background else colors.inkMuted
                                )
                            }
                        }
                    }
                }

                // Chart Viewport
                if (uiState.chartType == StatsChartType.HEATMAP) {
                    CalendarHeatmapChart(
                        period = uiState.period,
                        cells = uiState.heatmapCells,
                        selectedCell = selectedHeatmapCell,
                        onSelectCell = { selectedHeatmapCell = it }
                    )
                } else {
                    InteractiveStatsChart(
                        points = uiState.chartPoints,
                        averagePoints = uiState.averageChartPoints,
                        metric = uiState.selectedMetric,
                        chartType = uiState.chartType,
                        scrubbedIndex = scrubbedIndex,
                        onScrubChanged = { scrubbedIndex = it }
                    )

                    if (uiState.period == StatsPeriod.DAY) {
                        val weekdayLabel = remember(uiState.anchorDate) {
                            "AVG " + uiState.anchorDate.dayOfWeek
                                .getDisplayName(TextStyle.SHORT, Locale.getDefault())
                                .uppercase(Locale.getDefault())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "AVERAGE OVERLAY",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp
                                ),
                                color = colors.inkMuted
                            )
                            Row(
                                modifier = Modifier
                                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                    .background(colors.background, RoundedCornerShape(2.dp))
                            ) {
                                DayAverageMode.entries.forEachIndexed { idx, mode ->
                                    val selected = uiState.dayAverageMode == mode
                                    if (idx > 0) {
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .height(24.dp)
                                                .background(colors.gridLine)
                                        )
                                    }
                                    val chipLabel = if (mode == DayAverageMode.ALL_DAYS) "ALL DAYS" else weekdayLabel
                                    Box(
                                        modifier = Modifier
                                            .height(24.dp)
                                            .background(if (selected) colors.inkPrimary else colors.background)
                                            .clickable { viewModel.selectDayAverageMode(mode) }
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = chipLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            ),
                                            color = if (selected) colors.background else colors.inkMuted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Period Summary Grid (tapping any tile switches the chart metric)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Period Totals",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SummaryMetricTile(
                        label = "TIME",
                        value = ReadingStatsAggregator.formatDuration(uiState.summary.totalTimeMs),
                        selected = uiState.selectedMetric == StatsMetric.TIME,
                        onClick = { viewModel.selectMetric(StatsMetric.TIME) },
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricTile(
                        label = "PAGES",
                        value = String.format(Locale.US, "%,d", uiState.summary.totalPages),
                        selected = uiState.selectedMetric == StatsMetric.PAGES,
                        onClick = { viewModel.selectMetric(StatsMetric.PAGES) },
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricTile(
                        label = "WORDS",
                        value = ReadingStatsAggregator.formatCompactAxisValue(
                            StatsMetric.WORDS,
                            uiState.summary.totalWords.toLong()
                        ),
                        selected = uiState.selectedMetric == StatsMetric.WORDS,
                        onClick = { viewModel.selectMetric(StatsMetric.WORDS) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SummaryMetricTile(
                        label = "BOOKS READ",
                        value = uiState.summary.booksFinished.toString(),
                        sublabel = "All-time: ${uiState.allTimeBooksFinished}",
                        selected = uiState.selectedMetric == StatsMetric.BOOKS,
                        onClick = { viewModel.selectMetric(StatsMetric.BOOKS) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    SummaryMetricTile(
                        label = "WORDS HIGHLIGHTED",
                        value = String.format(Locale.US, "%,d", uiState.summary.wordsHighlighted),
                        selected = uiState.selectedMetric == StatsMetric.HIGHLIGHTS,
                        onClick = { viewModel.selectMetric(StatsMetric.HIGHLIGHTS) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }

            // 4. Consistency & Pace Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PaceStatCell(
                    label = "STREAK",
                    value = "${uiState.streaks.currentStreakDays}d",
                    accent = uiState.streaks.currentStreakDays > 0,
                    modifier = Modifier.weight(1f)
                )
                VerticalGridDivider()
                PaceStatCell(
                    label = "BEST",
                    value = "${uiState.streaks.longestStreakDays}d",
                    modifier = Modifier.weight(1f)
                )
                VerticalGridDivider()
                PaceStatCell(
                    label = "PACE",
                    value = if (uiState.summary.avgWpm > 0) "${uiState.summary.avgWpm} wpm" else "—",
                    modifier = Modifier.weight(1f)
                )
                VerticalGridDivider()
                PaceStatCell(
                    label = "AVG / DAY",
                    value = ReadingStatsAggregator.formatDuration(uiState.summary.avgDailyTimeMs),
                    modifier = Modifier.weight(1f)
                )
            }

            // 5. Books in Period Breakdown
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Books in Period",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary
                )

                if (uiState.bookBreakdowns.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface, RoundedCornerShape(2.dp))
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "No reading activity recorded for this period yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface, RoundedCornerShape(2.dp))
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    ) {
                        uiState.bookBreakdowns.forEachIndexed { idx, book ->
                            if (idx > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(colors.gridLine)
                                )
                            }
                            BookBreakdownRow(book = book)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showDatePickerDialog) {
        DateJumpPickerDialog(
            initialDate = uiState.anchorDate,
            period = uiState.period,
            onDismiss = { showDatePickerDialog = false },
            onSelectDate = { date ->
                viewModel.jumpToDate(date)
                showDatePickerDialog = false
            }
        )
    }
}

@Composable
private fun SummaryMetricTile(
    label: String,
    value: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sublabel: String? = null
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier
            .background(
                color = if (selected) colors.surfaceElevated else colors.surface,
                shape = RoundedCornerShape(2.dp)
            )
            .border(
                width = 1.dp,
                color = if (selected) colors.accentOrange else colors.gridLine,
                shape = RoundedCornerShape(2.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp
            ),
            color = if (selected) colors.accentOrange else colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!sublabel.isNullOrBlank()) {
            Text(
                text = sublabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.inkMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PaceStatCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier.padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            ),
            color = colors.inkMuted,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = if (accent) colors.accentOrange else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VerticalGridDivider() {
    val colors = LibriluxTheme.colors
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(28.dp)
            .background(colors.gridLine)
    )
}

@Composable
private fun BookBreakdownRow(book: BookPeriodBreakdown) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (book.completedCountInPeriod > 0) {
                    TechnicalBadge(
                        text = if (book.completedCountInPeriod > 1) "DONE ×${book.completedCountInPeriod}" else "FINISHED",
                        accent = true
                    )
                }
                Text(
                    text = ReadingStatsAggregator.formatDuration(book.readingTimeMs),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.inkPrimary
                )
            }
        }

        IndustrialProgressBar(
            progressPercent = book.shareFraction * 100f,
            height = 3.dp,
            barColor = if (book.completedCountInPeriod > 0) PhosphorGreen else colors.accentOrange
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "${String.format(Locale.US, "%,d", book.pagesRead)} pg",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.inkMuted
            )
            Text(
                text = "${String.format(Locale.US, "%,d", book.wordsRead)} words",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = colors.inkMuted
            )
            if (book.wordsHighlighted > 0) {
                Text(
                    text = "${String.format(Locale.US, "%,d", book.wordsHighlighted)} highlighted",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.accentOrange
                )
            }
        }
    }
}

/**
 * Compact industrial date jumper allowing instant navigation to any past day, month, or year.
 */
@Composable
private fun DateJumpPickerDialog(
    initialDate: LocalDate,
    period: StatsPeriod,
    onDismiss: () -> Unit,
    onSelectDate: (LocalDate) -> Unit
) {
    val colors = LibriluxTheme.colors
    val today = remember { LocalDate.now() }
    var pickedYear by remember { mutableIntStateOf(initialDate.year) }
    var pickedMonth by remember { mutableIntStateOf(initialDate.monthValue) }
    var pickedDay by remember { mutableIntStateOf(initialDate.dayOfMonth) }

    val maxDaysInMonth = YearMonth.of(pickedYear, pickedMonth).lengthOfMonth()
    val clampedDay = pickedDay.coerceAtMost(maxDaysInMonth)
    val candidateDate = remember(pickedYear, pickedMonth, clampedDay) {
        val raw = LocalDate.of(pickedYear, pickedMonth, clampedDay)
        if (raw.isAfter(today)) today else raw
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Jump to Date",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.inkPrimary
                    )
                    IndustrialButton(
                        text = "Today",
                        onClick = { onSelectDate(today) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                // Year selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IndustrialButton(
                        text = "−",
                        onClick = { pickedYear = (pickedYear - 1).coerceAtLeast(2000) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                    Text(
                        text = pickedYear.toString(),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.inkPrimary
                    )
                    IndustrialButton(
                        text = "+",
                        onClick = { pickedYear = (pickedYear + 1).coerceAtMost(today.year) },
                        enabled = pickedYear < today.year,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Month grid (3 rows x 4 cols)
                if (period != StatsPeriod.YEAR) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..12).chunked(4).forEach { rowMonths ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (m in rowMonths) {
                                    val isFutureMonth = pickedYear == today.year && m > today.monthValue
                                    val isSelected = pickedMonth == m
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .background(
                                                color = if (isSelected) colors.accentOrange else colors.surfaceElevated,
                                                shape = RoundedCornerShape(2.dp)
                                            )
                                            .border(
                                                1.dp,
                                                if (isSelected) colors.accentOrange else colors.gridLine,
                                                RoundedCornerShape(2.dp)
                                            )
                                            .clickable(enabled = !isFutureMonth) {
                                                pickedMonth = m
                                            }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = Month.of(m).getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                            ),
                                            color = when {
                                                isFutureMonth -> colors.inkMuted.copy(alpha = 0.35f)
                                                isSelected -> PitchBlack
                                                else -> colors.inkPrimary
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Day grid for DAY / WEEK periods
                if (period == StatsPeriod.DAY || period == StatsPeriod.WEEK) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..maxDaysInMonth).chunked(7).forEach { weekDays ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (d in weekDays) {
                                    val dayDate = LocalDate.of(pickedYear, pickedMonth, d)
                                    val isFuture = dayDate.isAfter(today)
                                    val isSelected = clampedDay == d
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .background(
                                                color = if (isSelected) colors.accentOrange else colors.background,
                                                shape = RoundedCornerShape(2.dp)
                                            )
                                            .border(
                                                1.dp,
                                                if (isSelected) colors.accentOrange else colors.gridLine,
                                                RoundedCornerShape(2.dp)
                                            )
                                            .clickable(enabled = !isFuture) {
                                                pickedDay = d
                                            }
                                            .padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = d.toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = when {
                                                isFuture -> colors.inkMuted.copy(alpha = 0.35f)
                                                isSelected -> PitchBlack
                                                else -> colors.inkPrimary
                                            },
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                                repeat(7 - weekDays.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialButton(
                        text = "Cancel",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "Go",
                        onClick = { onSelectDate(candidateDate) },
                        isPrimary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
