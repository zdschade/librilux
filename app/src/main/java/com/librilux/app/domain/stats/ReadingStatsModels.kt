package com.librilux.app.domain.stats

import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

enum class StatsPeriod(val label: String) {
    DAY("DAY"),
    WEEK("WEEK"),
    MONTH("MONTH"),
    YEAR("YEAR")
}

enum class StatsMetric(val label: String, val shortUnit: String) {
    TIME("TIME", "min"),
    PAGES("PAGES", "pg"),
    WORDS("WORDS", "w"),
    BOOKS("BOOKS", "bk"),
    HIGHLIGHTS("HIGHLIGHTS", "w")
}

enum class StatsChartType(val label: String) {
    LINE("LINE"),
    BAR("BAR"),
    HEATMAP("HEATMAP")
}

enum class DayAverageMode(val label: String) {
    ALL_DAYS("ALL DAYS"),
    SAME_WEEKDAY("WEEKDAY")
}

data class ChartDataPoint(
    val index: Int,
    val axisLabel: String,
    val fullLabel: String,
    val value: Long,
    val formattedValue: String
)

data class HeatmapCell(
    val date: LocalDate,
    val value: Long,
    val intensity: Float,
    val formattedValue: String
)

data class PeriodSummary(
    val totalTimeMs: Long = 0L,
    val totalPages: Int = 0,
    val totalWords: Int = 0,
    val booksFinished: Int = 0,
    val wordsHighlighted: Int = 0,
    val avgWpm: Int = 0,
    val avgDailyTimeMs: Long = 0L
)

data class StreakInfo(
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0
)

data class BookPeriodBreakdown(
    val bookHash: String,
    val title: String,
    val author: String,
    val readingTimeMs: Long,
    val pagesRead: Int,
    val wordsRead: Int,
    val wordsHighlighted: Int,
    val shareFraction: Float,
    val completedCountInPeriod: Int
)

object ReadingStatsAggregator {

    fun dateRangeFor(
        period: StatsPeriod,
        anchorDate: LocalDate,
        locale: Locale = Locale.getDefault()
    ): Pair<LocalDate, LocalDate> {
        return when (period) {
            StatsPeriod.DAY -> anchorDate to anchorDate
            StatsPeriod.WEEK -> {
                val firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek
                val start = startOfWeek(anchorDate, firstDayOfWeek)
                start to start.plusDays(6)
            }
            StatsPeriod.MONTH -> {
                val ym = YearMonth.from(anchorDate)
                ym.atDay(1) to ym.atEndOfMonth()
            }
            StatsPeriod.YEAR -> {
                LocalDate.of(anchorDate.year, 1, 1) to LocalDate.of(anchorDate.year, 12, 31)
            }
        }
    }

    fun startOfWeek(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate {
        var cursor = date
        while (cursor.dayOfWeek != firstDayOfWeek) {
            cursor = cursor.minusDays(1)
        }
        return cursor
    }

    fun formatPeriodTitle(
        period: StatsPeriod,
        anchorDate: LocalDate,
        locale: Locale = Locale.getDefault()
    ): String {
        return when (period) {
            StatsPeriod.DAY -> anchorDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", locale)).uppercase(locale)
            StatsPeriod.WEEK -> {
                val (start, end) = dateRangeFor(StatsPeriod.WEEK, anchorDate, locale)
                val startFmt = DateTimeFormatter.ofPattern("MMM d", locale)
                val endFmt = if (start.year == end.year) {
                    DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
                } else {
                    DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
                }
                "${start.format(startFmt)} – ${end.format(endFmt)}".uppercase(locale)
            }
            StatsPeriod.MONTH -> anchorDate.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)).uppercase(locale)
            StatsPeriod.YEAR -> anchorDate.year.toString()
        }
    }

    fun buildSeries(
        period: StatsPeriod,
        metric: StatsMetric,
        anchorDate: LocalDate,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        locale: Locale = Locale.getDefault()
    ): List<ChartDataPoint> {
        return when (period) {
            StatsPeriod.DAY -> buildDaySeries(anchorDate, metric, buckets, completions)
            StatsPeriod.WEEK -> buildWeekSeries(anchorDate, metric, buckets, completions, locale)
            StatsPeriod.MONTH -> buildMonthSeries(anchorDate, metric, buckets, completions, locale)
            StatsPeriod.YEAR -> buildYearSeries(anchorDate.year, metric, buckets, completions, locale)
        }
    }

    private fun buildDaySeries(
        date: LocalDate,
        metric: StatsMetric,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>
    ): List<ChartDataPoint> {
        val targetEpoch = date.toEpochDay()
        val values = LongArray(24)
        if (metric == StatsMetric.BOOKS) {
            for (c in completions) {
                if (c.completedEpochDay == targetEpoch && c.completedHour in 0..23) {
                    values[c.completedHour] += 1L
                }
            }
        } else {
            for (b in buckets) {
                if (b.dateEpochDay == targetEpoch && b.hourOfDay in 0..23) {
                    values[b.hourOfDay] += extractBucketMetric(b, metric)
                }
            }
        }
        return (0 until 24).map { hour ->
            val v = values[hour]
            val nextHour = (hour + 1) % 24
            ChartDataPoint(
                index = hour,
                axisLabel = if (hour % 6 == 0) String.format(Locale.US, "%02d", hour) else "",
                fullLabel = String.format(Locale.US, "%02d:00 – %02d:00", hour, nextHour),
                value = v,
                formattedValue = formatMetricValue(metric, v)
            )
        }
    }

    private fun buildWeekSeries(
        anchorDate: LocalDate,
        metric: StatsMetric,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        locale: Locale
    ): List<ChartDataPoint> {
        val (start, _) = dateRangeFor(StatsPeriod.WEEK, anchorDate, locale)
        val byDay = aggregateByEpochDay(metric, buckets, completions)
        val fullFmt = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
        return (0 until 7).map { offset ->
            val d = start.plusDays(offset.toLong())
            val v = byDay[d.toEpochDay()] ?: 0L
            ChartDataPoint(
                index = offset,
                axisLabel = d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).take(3).uppercase(locale),
                fullLabel = d.format(fullFmt).uppercase(locale),
                value = v,
                formattedValue = formatMetricValue(metric, v)
            )
        }
    }

    private fun buildMonthSeries(
        anchorDate: LocalDate,
        metric: StatsMetric,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        locale: Locale
    ): List<ChartDataPoint> {
        val ym = YearMonth.from(anchorDate)
        val daysInMonth = ym.lengthOfMonth()
        val byDay = aggregateByEpochDay(metric, buckets, completions)
        val fullFmt = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
        return (1..daysInMonth).map { day ->
            val d = ym.atDay(day)
            val v = byDay[d.toEpochDay()] ?: 0L
            val showTick = day == 1 || day == 10 || day == 20 || day == daysInMonth
            ChartDataPoint(
                index = day - 1,
                axisLabel = if (showTick) day.toString() else "",
                fullLabel = d.format(fullFmt).uppercase(locale),
                value = v,
                formattedValue = formatMetricValue(metric, v)
            )
        }
    }

    private fun buildYearSeries(
        year: Int,
        metric: StatsMetric,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        locale: Locale
    ): List<ChartDataPoint> {
        val values = LongArray(12)
        if (metric == StatsMetric.BOOKS) {
            for (c in completions) {
                val d = LocalDate.ofEpochDay(c.completedEpochDay)
                if (d.year == year) {
                    values[d.monthValue - 1] += 1L
                }
            }
        } else {
            for (b in buckets) {
                val d = LocalDate.ofEpochDay(b.dateEpochDay)
                if (d.year == year) {
                    values[d.monthValue - 1] += extractBucketMetric(b, metric)
                }
            }
        }
        return (1..12).map { m ->
            val month = Month.of(m)
            val v = values[m - 1]
            ChartDataPoint(
                index = m - 1,
                axisLabel = month.getDisplayName(TextStyle.NARROW, locale).uppercase(locale),
                fullLabel = "${month.getDisplayName(TextStyle.FULL, locale)} $year".uppercase(locale),
                value = v,
                formattedValue = formatMetricValue(metric, v)
            )
        }
    }

    /**
     * Builds the historical average series aligned 1:1 with [buildSeries] for the active [period].
     * Returns an empty list when fewer than 2 historical periods exist to avoid duplicating a single period.
     */
    fun buildAverageSeries(
        period: StatsPeriod,
        metric: StatsMetric,
        anchorDate: LocalDate,
        allBuckets: List<ReadingStatsBucketEntity>,
        allCompletions: List<BookCompletionEntity>,
        dayAverageMode: DayAverageMode = DayAverageMode.ALL_DAYS,
        today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault()
    ): List<ChartDataPoint> {
        val todayEpoch = today.toEpochDay()
        val earliestBucketEpoch = allBuckets
            .asSequence()
            .filter { it.dateEpochDay <= todayEpoch }
            .minOfOrNull { it.dateEpochDay }
        val earliestCompletionEpoch = allCompletions
            .asSequence()
            .filter { it.completedEpochDay <= todayEpoch }
            .minOfOrNull { it.completedEpochDay }
        val earliestEpoch = listOfNotNull(earliestBucketEpoch, earliestCompletionEpoch).minOrNull()
            ?: return emptyList()
        val earliestDate = LocalDate.ofEpochDay(earliestEpoch)

        return when (period) {
            StatsPeriod.DAY -> buildDayAverageSeries(
                anchorDate = anchorDate,
                metric = metric,
                allBuckets = allBuckets,
                allCompletions = allCompletions,
                dayAverageMode = dayAverageMode,
                earliestDate = earliestDate,
                today = today
            )
            StatsPeriod.WEEK -> buildWeekAverageSeries(
                anchorDate = anchorDate,
                metric = metric,
                allBuckets = allBuckets,
                allCompletions = allCompletions,
                earliestDate = earliestDate,
                today = today,
                locale = locale
            )
            StatsPeriod.MONTH -> buildMonthAverageSeries(
                anchorDate = anchorDate,
                metric = metric,
                allBuckets = allBuckets,
                allCompletions = allCompletions,
                earliestDate = earliestDate,
                today = today,
                locale = locale
            )
            StatsPeriod.YEAR -> buildYearAverageSeries(
                metric = metric,
                allBuckets = allBuckets,
                allCompletions = allCompletions,
                earliestDate = earliestDate,
                today = today,
                locale = locale
            )
        }
    }

    private fun buildDayAverageSeries(
        anchorDate: LocalDate,
        metric: StatsMetric,
        allBuckets: List<ReadingStatsBucketEntity>,
        allCompletions: List<BookCompletionEntity>,
        dayAverageMode: DayAverageMode,
        earliestDate: LocalDate,
        today: LocalDate
    ): List<ChartDataPoint> {
        val targetDow = anchorDate.dayOfWeek
        val earliestEpoch = earliestDate.toEpochDay()
        val todayEpoch = today.toEpochDay()

        val dayCount = if (dayAverageMode == DayAverageMode.ALL_DAYS) {
            (todayEpoch - earliestEpoch + 1L).coerceAtLeast(0L)
        } else {
            var count = 0L
            var cursor = earliestDate
            while (!cursor.isAfter(today)) {
                if (cursor.dayOfWeek == targetDow) count++
                cursor = cursor.plusDays(1)
            }
            count
        }
        if (dayCount < 2L) return emptyList()

        val totals = LongArray(24)
        if (metric == StatsMetric.BOOKS) {
            for (c in allCompletions) {
                if (c.completedEpochDay !in earliestEpoch..todayEpoch || c.completedHour !in 0..23) continue
                if (dayAverageMode == DayAverageMode.SAME_WEEKDAY &&
                    LocalDate.ofEpochDay(c.completedEpochDay).dayOfWeek != targetDow
                ) continue
                totals[c.completedHour] += 1L
            }
        } else {
            for (b in allBuckets) {
                if (b.dateEpochDay !in earliestEpoch..todayEpoch || b.hourOfDay !in 0..23) continue
                if (dayAverageMode == DayAverageMode.SAME_WEEKDAY &&
                    LocalDate.ofEpochDay(b.dateEpochDay).dayOfWeek != targetDow
                ) continue
                totals[b.hourOfDay] += extractBucketMetric(b, metric)
            }
        }

        return (0 until 24).map { hour ->
            val avg = Math.round(totals[hour].toDouble() / dayCount.toDouble())
            val nextHour = (hour + 1) % 24
            ChartDataPoint(
                index = hour,
                axisLabel = if (hour % 6 == 0) String.format(Locale.US, "%02d", hour) else "",
                fullLabel = String.format(Locale.US, "%02d:00 – %02d:00", hour, nextHour),
                value = avg,
                formattedValue = formatMetricValue(metric, avg)
            )
        }
    }

    private fun buildWeekAverageSeries(
        anchorDate: LocalDate,
        metric: StatsMetric,
        allBuckets: List<ReadingStatsBucketEntity>,
        allCompletions: List<BookCompletionEntity>,
        earliestDate: LocalDate,
        today: LocalDate,
        locale: Locale
    ): List<ChartDataPoint> {
        val firstDayOfWeek = WeekFields.of(locale).firstDayOfWeek
        val firstWeekStart = startOfWeek(earliestDate, firstDayOfWeek)
        val lastWeekStart = startOfWeek(today, firstDayOfWeek)
        val totalWeeks = ((lastWeekStart.toEpochDay() - firstWeekStart.toEpochDay()) / 7L) + 1L
        if (totalWeeks < 2L) return emptyList()

        val earliestEpoch = earliestDate.toEpochDay()
        val todayEpoch = today.toEpochDay()
        val slotCounts = LongArray(7)
        var weekCursor = firstWeekStart
        while (!weekCursor.isAfter(lastWeekStart)) {
            for (offset in 0 until 7) {
                val d = weekCursor.plusDays(offset.toLong())
                if (!d.isBefore(earliestDate) && !d.isAfter(today)) {
                    slotCounts[offset]++
                }
            }
            weekCursor = weekCursor.plusWeeks(1)
        }

        val totals = LongArray(7)
        val byDay = aggregateByEpochDay(metric, allBuckets, allCompletions)
        for ((epochDay, value) in byDay) {
            if (epochDay !in earliestEpoch..todayEpoch) continue
            val d = LocalDate.ofEpochDay(epochDay)
            val offset = ((d.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
            totals[offset] += value
        }

        val (start, _) = dateRangeFor(StatsPeriod.WEEK, anchorDate, locale)
        val fullFmt = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
        return (0 until 7).map { offset ->
            val d = start.plusDays(offset.toLong())
            val denom = slotCounts[offset].coerceAtLeast(1L)
            val avg = Math.round(totals[offset].toDouble() / denom.toDouble())
            ChartDataPoint(
                index = offset,
                axisLabel = d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).take(3).uppercase(locale),
                fullLabel = d.format(fullFmt).uppercase(locale),
                value = avg,
                formattedValue = formatMetricValue(metric, avg)
            )
        }
    }

    private fun buildMonthAverageSeries(
        anchorDate: LocalDate,
        metric: StatsMetric,
        allBuckets: List<ReadingStatsBucketEntity>,
        allCompletions: List<BookCompletionEntity>,
        earliestDate: LocalDate,
        today: LocalDate,
        locale: Locale
    ): List<ChartDataPoint> {
        val firstYm = YearMonth.from(earliestDate)
        val lastYm = YearMonth.from(today)
        val totalMonths = (lastYm.year - firstYm.year) * 12 + (lastYm.monthValue - firstYm.monthValue) + 1
        if (totalMonths < 2) return emptyList()

        val ym = YearMonth.from(anchorDate)
        val daysInMonth = ym.lengthOfMonth()
        val earliestEpoch = earliestDate.toEpochDay()
        val todayEpoch = today.toEpochDay()

        val dayCounts = LongArray(32)
        var ymCursor = firstYm
        while (!ymCursor.isAfter(lastYm)) {
            val len = ymCursor.lengthOfMonth()
            for (day in 1..len) {
                val d = ymCursor.atDay(day)
                if (!d.isBefore(earliestDate) && !d.isAfter(today)) {
                    dayCounts[day]++
                }
            }
            ymCursor = ymCursor.plusMonths(1)
        }

        val totals = LongArray(32)
        val byDay = aggregateByEpochDay(metric, allBuckets, allCompletions)
        for ((epochDay, value) in byDay) {
            if (epochDay !in earliestEpoch..todayEpoch) continue
            val d = LocalDate.ofEpochDay(epochDay)
            totals[d.dayOfMonth] += value
        }

        val fullFmt = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
        return (1..daysInMonth).map { day ->
            val d = ym.atDay(day)
            val denom = dayCounts[day].coerceAtLeast(1L)
            val avg = Math.round(totals[day].toDouble() / denom.toDouble())
            val showTick = day == 1 || day == 10 || day == 20 || day == daysInMonth
            ChartDataPoint(
                index = day - 1,
                axisLabel = if (showTick) day.toString() else "",
                fullLabel = d.format(fullFmt).uppercase(locale),
                value = avg,
                formattedValue = formatMetricValue(metric, avg)
            )
        }
    }

    private fun buildYearAverageSeries(
        metric: StatsMetric,
        allBuckets: List<ReadingStatsBucketEntity>,
        allCompletions: List<BookCompletionEntity>,
        earliestDate: LocalDate,
        today: LocalDate,
        locale: Locale
    ): List<ChartDataPoint> {
        val totalYears = today.year - earliestDate.year + 1
        if (totalYears < 2) return emptyList()

        val earliestEpoch = earliestDate.toEpochDay()
        val todayEpoch = today.toEpochDay()
        val monthCounts = LongArray(12)
        for (year in earliestDate.year..today.year) {
            for (m in 1..12) {
                val ym = YearMonth.of(year, m)
                val firstDay = ym.atDay(1)
                val lastDay = ym.atEndOfMonth()
                if (!lastDay.isBefore(earliestDate) && !firstDay.isAfter(today)) {
                    monthCounts[m - 1]++
                }
            }
        }

        val totals = LongArray(12)
        if (metric == StatsMetric.BOOKS) {
            for (c in allCompletions) {
                if (c.completedEpochDay !in earliestEpoch..todayEpoch) continue
                val d = LocalDate.ofEpochDay(c.completedEpochDay)
                totals[d.monthValue - 1] += 1L
            }
        } else {
            for (b in allBuckets) {
                if (b.dateEpochDay !in earliestEpoch..todayEpoch) continue
                val d = LocalDate.ofEpochDay(b.dateEpochDay)
                totals[d.monthValue - 1] += extractBucketMetric(b, metric)
            }
        }

        return (1..12).map { m ->
            val month = Month.of(m)
            val denom = monthCounts[m - 1].coerceAtLeast(1L)
            val avg = Math.round(totals[m - 1].toDouble() / denom.toDouble())
            ChartDataPoint(
                index = m - 1,
                axisLabel = month.getDisplayName(TextStyle.NARROW, locale).uppercase(locale),
                fullLabel = month.getDisplayName(TextStyle.FULL, locale).uppercase(locale),
                value = avg,
                formattedValue = formatMetricValue(metric, avg)
            )
        }
    }

    fun buildHeatmapCells(
        period: StatsPeriod,
        metric: StatsMetric,
        anchorDate: LocalDate,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        locale: Locale = Locale.getDefault()
    ): List<HeatmapCell> {
        val (start, end) = dateRangeFor(period, anchorDate, locale)
        val byDay = aggregateByEpochDay(metric, buckets, completions)
        val rawDays = mutableListOf<Pair<LocalDate, Long>>()
        var cursor = start
        var maxVal = 0L
        while (!cursor.isAfter(end)) {
            val v = byDay[cursor.toEpochDay()] ?: 0L
            if (v > maxVal) maxVal = v
            rawDays.add(cursor to v)
            cursor = cursor.plusDays(1)
        }
        return rawDays.map { (date, v) ->
            val intensity = if (maxVal <= 0L || v <= 0L) 0f else (v.toFloat() / maxVal.toFloat()).coerceIn(0.15f, 1f)
            HeatmapCell(
                date = date,
                value = v,
                intensity = intensity,
                formattedValue = formatMetricValue(metric, v)
            )
        }
    }

    fun computeSummary(
        period: StatsPeriod,
        anchorDate: LocalDate,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>,
        today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault()
    ): PeriodSummary {
        var totalTimeMs = 0L
        var totalPages = 0
        var totalWords = 0
        var wordsHighlighted = 0
        for (b in buckets) {
            totalTimeMs += b.readingTimeMs
            totalPages += b.pagesRead
            totalWords += b.wordsRead
            wordsHighlighted += b.wordsHighlighted
        }
        val booksFinished = completions.size
        val minutes = totalTimeMs / 60_000.0
        val avgWpm = if (minutes >= 0.5 && totalWords > 0) (totalWords / minutes).roundToInt() else 0

        val (start, end) = dateRangeFor(period, anchorDate, locale)
        val effectiveEnd = if (end.isAfter(today)) today else end
        val elapsedDays = (effectiveEnd.toEpochDay() - start.toEpochDay() + 1L).coerceAtLeast(1L)
        val avgDailyTimeMs = totalTimeMs / elapsedDays

        return PeriodSummary(
            totalTimeMs = totalTimeMs,
            totalPages = totalPages,
            totalWords = totalWords,
            booksFinished = booksFinished,
            wordsHighlighted = wordsHighlighted,
            avgWpm = avgWpm,
            avgDailyTimeMs = avgDailyTimeMs
        )
    }

    fun computeStreaks(
        activeEpochDaysSortedAsc: List<Long>,
        today: LocalDate = LocalDate.now()
    ): StreakInfo {
        if (activeEpochDaysSortedAsc.isEmpty()) return StreakInfo()
        val distinctDays = activeEpochDaysSortedAsc.distinct().sorted()

        var longest = 1
        var run = 1
        for (i in 1 until distinctDays.size) {
            if (distinctDays[i] == distinctDays[i - 1] + 1L) {
                run++
                if (run > longest) longest = run
            } else {
                run = 1
            }
        }

        val todayEpoch = today.toEpochDay()
        val lastActive = distinctDays.last()
        // Current streak stays alive if the user read today OR yesterday
        val current = if (lastActive == todayEpoch || lastActive == todayEpoch - 1L) {
            var c = 1
            var idx = distinctDays.lastIndex
            while (idx > 0 && distinctDays[idx] == distinctDays[idx - 1] + 1L) {
                c++
                idx--
            }
            c
        } else {
            0
        }

        return StreakInfo(currentStreakDays = current, longestStreakDays = longest)
    }

    fun computeBookBreakdowns(
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>
    ): List<BookPeriodBreakdown> {
        val completionCounts = completions.groupingBy { it.bookHash }.eachCount()
        val totalTimeAll = buckets.sumOf { it.readingTimeMs }.coerceAtLeast(1L)

        data class Acc(
            var title: String,
            var author: String,
            var timeMs: Long = 0L,
            var pages: Int = 0,
            var words: Int = 0,
            var highlighted: Int = 0
        )

        val map = LinkedHashMap<String, Acc>()
        for (b in buckets) {
            val acc = map.getOrPut(b.bookHash) { Acc(b.bookTitle, b.bookAuthor) }
            if (b.bookTitle.isNotBlank()) acc.title = b.bookTitle
            if (b.bookAuthor.isNotBlank()) acc.author = b.bookAuthor
            acc.timeMs += b.readingTimeMs
            acc.pages += b.pagesRead
            acc.words += b.wordsRead
            acc.highlighted += b.wordsHighlighted
        }
        // Include books completed in period even if 0ms bucket was recorded in that period
        for (c in completions) {
            map.getOrPut(c.bookHash) { Acc(c.bookTitle, c.bookAuthor) }
        }

        return map.entries
            .map { (hash, acc) ->
                BookPeriodBreakdown(
                    bookHash = hash,
                    title = acc.title.ifBlank { "Untitled" },
                    author = acc.author.ifBlank { "Unknown Author" },
                    readingTimeMs = acc.timeMs,
                    pagesRead = acc.pages,
                    wordsRead = acc.words,
                    wordsHighlighted = acc.highlighted,
                    shareFraction = (acc.timeMs.toFloat() / totalTimeAll.toFloat()).coerceIn(0f, 1f),
                    completedCountInPeriod = completionCounts[hash] ?: 0
                )
            }
            .sortedWith(
                compareByDescending<BookPeriodBreakdown> { it.readingTimeMs }
                    .thenByDescending { it.completedCountInPeriod }
                    .thenByDescending { it.pagesRead }
            )
    }

    private fun aggregateByEpochDay(
        metric: StatsMetric,
        buckets: List<ReadingStatsBucketEntity>,
        completions: List<BookCompletionEntity>
    ): Map<Long, Long> {
        val result = HashMap<Long, Long>()
        if (metric == StatsMetric.BOOKS) {
            for (c in completions) {
                result[c.completedEpochDay] = (result[c.completedEpochDay] ?: 0L) + 1L
            }
        } else {
            for (b in buckets) {
                result[b.dateEpochDay] = (result[b.dateEpochDay] ?: 0L) + extractBucketMetric(b, metric)
            }
        }
        return result
    }

    private fun extractBucketMetric(bucket: ReadingStatsBucketEntity, metric: StatsMetric): Long {
        return when (metric) {
            StatsMetric.TIME -> bucket.readingTimeMs
            StatsMetric.PAGES -> bucket.pagesRead.toLong()
            StatsMetric.WORDS -> bucket.wordsRead.toLong()
            StatsMetric.BOOKS -> 0L
            StatsMetric.HIGHLIGHTS -> bucket.wordsHighlighted.toLong()
        }
    }

    fun formatMetricValue(metric: StatsMetric, value: Long): String {
        return when (metric) {
            StatsMetric.TIME -> formatDuration(value)
            StatsMetric.PAGES -> String.format(Locale.US, "%,d %s", value, if (value == 1L) "page" else "pages")
            StatsMetric.WORDS -> String.format(Locale.US, "%,d %s", value, if (value == 1L) "word" else "words")
            StatsMetric.BOOKS -> String.format(Locale.US, "%,d %s", value, if (value == 1L) "book" else "books")
            StatsMetric.HIGHLIGHTS -> String.format(Locale.US, "%,d %s", value, if (value == 1L) "word" else "words")
        }
    }

    fun formatCompactAxisValue(metric: StatsMetric, value: Long): String {
        return when (metric) {
            StatsMetric.TIME -> {
                val totalSec = value / 1000L
                val hrs = totalSec / 3600L
                val mins = (totalSec % 3600L) / 60L
                when {
                    hrs > 0L -> "${hrs}h"
                    mins > 0L -> "${mins}m"
                    totalSec > 0L -> "${totalSec}s"
                    else -> "0"
                }
            }
            StatsMetric.PAGES, StatsMetric.WORDS, StatsMetric.BOOKS, StatsMetric.HIGHLIGHTS -> {
                when {
                    value >= 1_000_000L -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
                    value >= 1_000L -> String.format(Locale.US, "%.1fk", value / 1_000.0)
                    else -> value.toString()
                }
            }
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            totalSeconds > 0L -> "${seconds}s"
            else -> "0m"
        }
    }
}
