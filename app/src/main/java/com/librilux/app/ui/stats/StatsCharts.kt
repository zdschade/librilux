package com.librilux.app.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.librilux.app.domain.stats.ChartDataPoint
import com.librilux.app.domain.stats.HeatmapCell
import com.librilux.app.domain.stats.ReadingStatsAggregator
import com.librilux.app.domain.stats.StatsChartType
import com.librilux.app.domain.stats.StatsMetric
import com.librilux.app.domain.stats.StatsPeriod
import com.librilux.app.ui.theme.LibriluxTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive Line / Bar chart rendered natively on Jetpack Compose [Canvas].
 * Supports press-and-hold + horizontal drag scrubbing with a live vertical hairline crosshair
 * reporting exact slice values via [onScrubChanged].
 */
@Composable
fun InteractiveStatsChart(
    points: List<ChartDataPoint>,
    metric: StatsMetric,
    chartType: StatsChartType,
    scrubbedIndex: Int?,
    onScrubChanged: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    averagePoints: List<ChartDataPoint> = emptyList()
) {
    val colors = LibriluxTheme.colors
    val latestPoints by rememberUpdatedState(points)
    val latestOnScrub by rememberUpdatedState(onScrubChanged)

    val hasAverageData = remember(points, averagePoints) {
        averagePoints.size == points.size && averagePoints.any { it.value > 0L }
    }
    val maxValue = remember(points, averagePoints, hasAverageData) {
        val primaryMax = points.maxOfOrNull { it.value } ?: 0L
        val avgMax = if (hasAverageData) averagePoints.maxOfOrNull { it.value } ?: 0L else 0L
        maxOf(primaryMax, avgMax).coerceAtLeast(1L)
    }
    val hasPrimaryData = remember(points) { points.any { it.value > 0L } }
    val hasAnyData = hasPrimaryData || hasAverageData

    val topLabel = remember(metric, maxValue, hasAnyData) {
        if (!hasAnyData) "—" else ReadingStatsAggregator.formatCompactAxisValue(metric, maxValue)
    }
    val midLabel = remember(metric, maxValue, hasAnyData) {
        if (!hasAnyData) "" else ReadingStatsAggregator.formatCompactAxisValue(metric, maxValue / 2L)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Y-axis monospace reference scale
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(210.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = topLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.inkMuted,
                    maxLines = 1
                )
                Text(
                    text = midLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.inkMuted.copy(alpha = 0.75f),
                    maxLines = 1
                )
                Text(
                    text = "0",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.inkMuted.copy(alpha = 0.75f),
                    maxLines = 1
                )
            }

            // Interactive Canvas Plot
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(210.dp)
                    .background(colors.background)
                    .border(1.dp, colors.gridLine)
                    .pointerInput(chartType) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val count = latestPoints.size
                            if (count == 0) return@awaitEachGesture

                            fun indexForX(x: Float): Int {
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                val padX = 10.dp.toPx()
                                val usableW = (width - padX * 2f).coerceAtLeast(1f)
                                val fraction = ((x - padX) / usableW).coerceIn(0f, 1f)
                                return if (chartType == StatsChartType.BAR) {
                                    (fraction * count).toInt().coerceIn(0, count - 1)
                                } else {
                                    (fraction * (count - 1).coerceAtLeast(1)).roundToInt().coerceIn(0, count - 1)
                                }
                            }

                            latestOnScrub(indexForX(down.position.x))
                            val startPos = down.position
                            var lockedHorizontal = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    latestOnScrub(null)
                                    break
                                }
                                val dx = abs(change.position.x - startPos.x)
                                val dy = abs(change.position.y - startPos.y)
                                if (!lockedHorizontal && dy > 28f && dy > dx * 1.4f) {
                                    // Allow vertical page scrolling
                                    latestOnScrub(null)
                                    break
                                }
                                if (dx > 8f) {
                                    lockedHorizontal = true
                                }
                                if (lockedHorizontal) {
                                    change.consume()
                                }
                                latestOnScrub(indexForX(change.position.x))
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val count = points.size
                    if (count == 0) return@Canvas

                    val padX = 10.dp.toPx()
                    val padTop = 14.dp.toPx()
                    val padBottom = 10.dp.toPx()
                    val plotW = (size.width - padX * 2f).coerceAtLeast(1f)
                    val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                    val baselineY = padTop + plotH

                    // Structural 1dp horizontal reference lines (100%, 50%, 0%)
                    val gridStroke = 1.dp.toPx()
                    drawLine(
                        color = colors.gridLine.copy(alpha = 0.65f),
                        start = Offset(0f, padTop),
                        end = Offset(size.width, padTop),
                        strokeWidth = gridStroke
                    )
                    drawLine(
                        color = colors.gridLine.copy(alpha = 0.55f),
                        start = Offset(0f, padTop + plotH * 0.5f),
                        end = Offset(size.width, padTop + plotH * 0.5f),
                        strokeWidth = gridStroke
                    )
                    drawLine(
                        color = colors.gridLine,
                        start = Offset(0f, baselineY),
                        end = Offset(size.width, baselineY),
                        strokeWidth = gridStroke
                    )

                    if (chartType == StatsChartType.BAR) {
                        val slotW = plotW / count.toFloat()
                        val gap = if (count > 20) 1.5.dp.toPx() else 4.dp.toPx()
                        val barW = (slotW - gap).coerceAtLeast(2.dp.toPx())

                        // Crosshair behind active bar when scrubbed
                        if (scrubbedIndex != null && scrubbedIndex in 0 until count) {
                            val centerX = padX + slotW * (scrubbedIndex + 0.5f)
                            drawLine(
                                color = colors.inkMuted.copy(alpha = 0.45f),
                                start = Offset(centerX, 0f),
                                end = Offset(centerX, size.height),
                                strokeWidth = 1.dp.toPx()
                            )
                        }

                        // Background average bars (lower opacity) behind current bars
                        if (hasAverageData) {
                            for (i in 0 until count) {
                                val avgV = averagePoints[i].value
                                if (avgV <= 0L) continue
                                val frac = (avgV.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                                val barH = (plotH * frac).coerceAtLeast(2.dp.toPx())
                                val left = padX + i * slotW + (slotW - barW) * 0.5f
                                val top = baselineY - barH
                                drawRect(
                                    color = colors.inkMuted.copy(alpha = 0.24f),
                                    topLeft = Offset(left, top),
                                    size = Size(barW, barH)
                                )
                                drawLine(
                                    color = colors.inkMuted.copy(alpha = 0.45f),
                                    start = Offset(left, top),
                                    end = Offset(left + barW, top),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                        }

                        for (i in 0 until count) {
                            val v = points[i].value
                            if (v <= 0L) continue
                            val frac = (v.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                            val barH = (plotH * frac).coerceAtLeast(2.dp.toPx())
                            val left = padX + i * slotW + (slotW - barW) * 0.5f
                            val top = baselineY - barH
                            val barColor = when {
                                scrubbedIndex == null -> colors.accentOrange
                                scrubbedIndex == i -> colors.accentOrange
                                else -> colors.accentOrange.copy(alpha = 0.28f)
                            }
                            drawRect(
                                color = barColor,
                                topLeft = Offset(left, top),
                                size = Size(barW, barH)
                            )
                        }
                    } else {
                        // LINE / AREA chart
                        val stepX = if (count <= 1) 0f else plotW / (count - 1).toFloat()
                        val coords = Array(count) { i ->
                            val x = if (count <= 1) padX + plotW * 0.5f else padX + i * stepX
                            val frac = if (!hasPrimaryData) 0f else (points[i].value.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                            val y = baselineY - plotH * frac
                            Offset(x, y)
                        }

                        // Background average line/area (lower opacity) behind current graph
                        val avgCoords = if (hasAverageData) {
                            Array(count) { i ->
                                val x = if (count <= 1) padX + plotW * 0.5f else padX + i * stepX
                                val frac = (averagePoints[i].value.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
                                val y = baselineY - plotH * frac
                                Offset(x, y)
                            }
                        } else {
                            null
                        }

                        if (avgCoords != null) {
                            val avgAreaPath = Path().apply {
                                moveTo(avgCoords.first().x, baselineY)
                                for (pt in avgCoords) {
                                    lineTo(pt.x, pt.y)
                                }
                                lineTo(avgCoords.last().x, baselineY)
                                close()
                            }
                            drawPath(
                                path = avgAreaPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        colors.inkMuted.copy(alpha = 0.14f),
                                        colors.inkMuted.copy(alpha = 0.01f)
                                    ),
                                    startY = padTop,
                                    endY = baselineY
                                )
                            )

                            val avgLinePath = Path().apply {
                                moveTo(avgCoords.first().x, avgCoords.first().y)
                                for (i in 1 until count) {
                                    lineTo(avgCoords[i].x, avgCoords[i].y)
                                }
                            }
                            drawPath(
                                path = avgLinePath,
                                color = colors.inkMuted.copy(alpha = 0.40f),
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    cap = StrokeCap.Square,
                                    join = StrokeJoin.Miter
                                )
                            )
                        }

                        if (hasPrimaryData) {
                            val areaPath = Path().apply {
                                moveTo(coords.first().x, baselineY)
                                for (pt in coords) {
                                    lineTo(pt.x, pt.y)
                                }
                                lineTo(coords.last().x, baselineY)
                                close()
                            }
                            drawPath(
                                path = areaPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        colors.accentOrange.copy(alpha = 0.26f),
                                        colors.accentOrange.copy(alpha = 0.02f)
                                    ),
                                    startY = padTop,
                                    endY = baselineY
                                )
                            )

                            val linePath = Path().apply {
                                moveTo(coords.first().x, coords.first().y)
                                for (i in 1 until count) {
                                    lineTo(coords[i].x, coords[i].y)
                                }
                            }
                            drawPath(
                                path = linePath,
                                color = colors.accentOrange,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Square,
                                    join = StrokeJoin.Miter
                                )
                            )

                            // Crisp nodes on non-zero points
                            val nodeRadius = if (count > 20) 2.dp.toPx() else 2.8.dp.toPx()
                            for (i in 0 until count) {
                                if (points[i].value > 0L) {
                                    drawCircle(
                                        color = colors.accentOrange,
                                        radius = nodeRadius,
                                        center = coords[i]
                                    )
                                }
                            }
                        }

                        // Scrubbing crosshair & active highlight ring
                        if (scrubbedIndex != null && scrubbedIndex in 0 until count) {
                            val activePt = coords[scrubbedIndex]
                            drawLine(
                                color = colors.inkPrimary.copy(alpha = 0.65f),
                                start = Offset(activePt.x, 0f),
                                end = Offset(activePt.x, size.height),
                                strokeWidth = 1.dp.toPx()
                            )
                            if (avgCoords != null) {
                                drawCircle(
                                    color = colors.inkMuted.copy(alpha = 0.75f),
                                    radius = 3.5.dp.toPx(),
                                    center = avgCoords[scrubbedIndex]
                                )
                            }
                            drawCircle(
                                color = colors.accentOrange,
                                radius = 5.5.dp.toPx(),
                                center = activePt
                            )
                            drawCircle(
                                color = colors.background,
                                radius = 2.5.dp.toPx(),
                                center = activePt
                            )
                        }
                    }
                }
            }
        }

        // Bottom X-axis labels row
        if (points.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val labeledIndices = points.indices.filter { points[it].axisLabel.isNotEmpty() }
                for (idx in labeledIndices) {
                    val isActive = scrubbedIndex == idx
                    Text(
                        text = points[idx].axisLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (isActive) colors.accentOrange else colors.inkMuted
                    )
                }
            }
        }
    }
}

/**
 * Industrial Calendar Heatmap for MONTH and YEAR views.
 * Tapping or dragging over cells highlights the cell and reports the selected [HeatmapCell].
 */
@Composable
fun CalendarHeatmapChart(
    period: StatsPeriod,
    cells: List<HeatmapCell>,
    selectedCell: HeatmapCell?,
    onSelectCell: (HeatmapCell?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val locale = Locale.getDefault()
    val firstDayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }

    if (period == StatsPeriod.MONTH) {
        MonthHeatmapGrid(
            cells = cells,
            firstDayOfWeek = firstDayOfWeek,
            selectedCell = selectedCell,
            onSelectCell = onSelectCell,
            modifier = modifier
        )
    } else {
        YearHeatmapGrid(
            cells = cells,
            firstDayOfWeek = firstDayOfWeek,
            selectedCell = selectedCell,
            onSelectCell = onSelectCell,
            modifier = modifier
        )
    }
}

@Composable
private fun MonthHeatmapGrid(
    cells: List<HeatmapCell>,
    firstDayOfWeek: DayOfWeek,
    selectedCell: HeatmapCell?,
    onSelectCell: (HeatmapCell?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val locale = Locale.getDefault()
    val dayHeaders = remember(firstDayOfWeek, locale) {
        (0 until 7).map { offset ->
            firstDayOfWeek.plus(offset.toLong()).getDisplayName(TextStyle.NARROW, locale).uppercase(locale)
        }
    }

    val leadingBlanks = remember(cells, firstDayOfWeek) {
        val firstDate = cells.firstOrNull()?.date ?: return@remember 0
        ((firstDate.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
    }

    val gridSlots: List<HeatmapCell?> = remember(cells, leadingBlanks) {
        val list = ArrayList<HeatmapCell?>(leadingBlanks + cells.size)
        repeat(leadingBlanks) { list.add(null) }
        list.addAll(cells)
        while (list.size % 7 != 0) list.add(null)
        list
    }
    val rows = gridSlots.chunked(7)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (header in dayHeaders) {
                Text(
                    text = header,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    ),
                    color = colors.inkMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        for (week in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (cell in week) {
                    if (cell == null) {
                        Spacer(modifier = Modifier.weight(1f).aspectRatio(1.25f))
                    } else {
                        val isSelected = selectedCell?.date == cell.date
                        val fillColor = heatmapColor(cell.intensity, colors.surfaceElevated, colors.accentOrange)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1.25f)
                                .background(fillColor, RoundedCornerShape(1.dp))
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) colors.inkPrimary else colors.gridLine,
                                    shape = RoundedCornerShape(1.dp)
                                )
                                .pointerInput(cell.date) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        onSelectCell(if (isSelected) null else cell)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cell.date.dayOfMonth.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = if (cell.intensity > 0.5f) FontWeight.Bold else FontWeight.Normal,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (cell.intensity >= 0.6f) Color(0xFF0A0A0A) else colors.inkPrimary
                            )
                        }
                    }
                }
            }
        }

        HeatmapLegendRow()
    }
}

@Composable
private fun YearHeatmapGrid(
    cells: List<HeatmapCell>,
    firstDayOfWeek: DayOfWeek,
    selectedCell: HeatmapCell?,
    onSelectCell: (HeatmapCell?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val leadingBlanks = remember(cells, firstDayOfWeek) {
        val firstDate = cells.firstOrNull()?.date ?: return@remember 0
        ((firstDate.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
    }
    val weeks: List<List<HeatmapCell?>> = remember(cells, leadingBlanks) {
        val padded = ArrayList<HeatmapCell?>(leadingBlanks + cells.size)
        repeat(leadingBlanks) { padded.add(null) }
        padded.addAll(cells)
        while (padded.size % 7 != 0) padded.add(null)
        padded.chunked(7)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(colors.background)
                .border(1.dp, colors.gridLine)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            for (week in weeks) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (cell in week) {
                        if (cell == null) {
                            Spacer(modifier = Modifier.size(11.dp))
                        } else {
                            val isSelected = selectedCell?.date == cell.date
                            val fillColor = heatmapColor(cell.intensity, colors.surfaceElevated, colors.accentOrange)
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .background(fillColor)
                                    .border(
                                        width = if (isSelected) 1.5.dp else 0.5.dp,
                                        color = if (isSelected) colors.inkPrimary else colors.gridLine.copy(alpha = 0.6f)
                                    )
                                    .pointerInput(cell.date) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            onSelectCell(if (isSelected) null else cell)
                                        }
                                    }
                            )
                        }
                    }
                }
            }
        }
        HeatmapLegendRow()
    }
}

@Composable
private fun HeatmapLegendRow() {
    val colors = LibriluxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "LESS",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            ),
            color = colors.inkMuted
        )
        Spacer(modifier = Modifier.width(6.dp))
        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { level ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 1.5.dp)
                    .size(10.dp)
                    .background(heatmapColor(level, colors.surfaceElevated, colors.accentOrange))
                    .border(0.5.dp, colors.gridLine)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "MORE",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            ),
            color = colors.inkMuted
        )
    }
}

private fun heatmapColor(intensity: Float, emptyColor: Color, accentColor: Color): Color {
    return when {
        intensity <= 0f -> emptyColor
        intensity < 0.30f -> accentColor.copy(alpha = 0.25f)
        intensity < 0.55f -> accentColor.copy(alpha = 0.50f)
        intensity < 0.80f -> accentColor.copy(alpha = 0.75f)
        else -> accentColor
    }
}

fun formatHeatmapDateLabel(date: LocalDate): String {
    return date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())).uppercase(Locale.getDefault())
}
