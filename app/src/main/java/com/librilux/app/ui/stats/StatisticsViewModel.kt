package com.librilux.app.ui.stats

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.domain.stats.BookPeriodBreakdown
import com.librilux.app.domain.stats.ChartDataPoint
import com.librilux.app.domain.stats.DayAverageMode
import com.librilux.app.domain.stats.HeatmapCell
import com.librilux.app.domain.stats.PeriodSummary
import com.librilux.app.domain.stats.ReadingStatsAggregator
import com.librilux.app.domain.stats.StatsChartType
import com.librilux.app.domain.stats.StatsMetric
import com.librilux.app.domain.stats.StatsPeriod
import com.librilux.app.domain.stats.StreakInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.util.Locale

data class StatisticsUiState(
    val period: StatsPeriod = StatsPeriod.DAY,
    val anchorDate: LocalDate = LocalDate.now(),
    val periodTitle: String = "",
    val canStepNext: Boolean = false,
    val isCurrentPeriod: Boolean = true,
    val selectedMetric: StatsMetric = StatsMetric.TIME,
    val chartType: StatsChartType = StatsChartType.LINE,
    val dayAverageMode: DayAverageMode = DayAverageMode.ALL_DAYS,
    val availableChartTypes: List<StatsChartType> = listOf(StatsChartType.LINE, StatsChartType.BAR),
    val chartPoints: List<ChartDataPoint> = emptyList(),
    val averageChartPoints: List<ChartDataPoint> = emptyList(),
    val heatmapCells: List<HeatmapCell> = emptyList(),
    val summary: PeriodSummary = PeriodSummary(),
    val streaks: StreakInfo = StreakInfo(),
    val allTimeBooksFinished: Int = 0,
    val bookBreakdowns: List<BookPeriodBreakdown> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class StatisticsViewModel(application: Application) : AndroidViewModel(application) {

    private val database = LibriluxDatabase.getInstance(application)
    private val statsDao = database.readingStatsDao()
    private val bookDao = database.bookDao()
    private val preferences = AppPreferences(application)

    private val _period = MutableStateFlow(StatsPeriod.DAY)
    private val _anchorDate = MutableStateFlow(LocalDate.now())
    private val _metric = MutableStateFlow(StatsMetric.TIME)
    private val _chartType = MutableStateFlow(preferences.statsChartType.value)
    private val _dayAverageMode = MutableStateFlow(DayAverageMode.ALL_DAYS)

    private val rangeFlow = combine(_period, _anchorDate) { period, anchor ->
        period to anchor
    }

    private val bucketsFlow = rangeFlow.flatMapLatest { (period, anchor) ->
        val (start, end) = ReadingStatsAggregator.dateRangeFor(period, anchor, Locale.getDefault())
        statsDao.observeBucketsInRange(start.toEpochDay(), end.toEpochDay())
    }

    private val completionsFlow = rangeFlow.flatMapLatest { (period, anchor) ->
        val (start, end) = ReadingStatsAggregator.dateRangeFor(period, anchor, Locale.getDefault())
        statsDao.observeCompletionsInRange(start.toEpochDay(), end.toEpochDay())
    }

    private val allHistoryFlow = combine(
        statsDao.observeAllBuckets(),
        statsDao.observeAllCompletions()
    ) { allBuckets, allCompletions ->
        allBuckets to allCompletions
    }

    private val activeDaysFlow = statsDao.observeActiveReadingEpochDays()
    private val allBooksFlow = bookDao.observeAllBooksWithShelves()
    private val allCompletionsCountFlow = statsDao.observeTotalCompletionCount()

    private data class QueryInputs(
        val period: StatsPeriod,
        val anchorDate: LocalDate,
        val metric: StatsMetric,
        val chartType: StatsChartType,
        val dayAverageMode: DayAverageMode
    )

    private val inputsFlow = combine(_period, _anchorDate, _metric, _chartType, _dayAverageMode) { p, a, m, c, d ->
        QueryInputs(p, a, m, c, d)
    }

    val uiState: StateFlow<StatisticsUiState> = combine(
        inputsFlow,
        bucketsFlow,
        completionsFlow,
        allHistoryFlow,
        combine(activeDaysFlow, allBooksFlow, allCompletionsCountFlow) { activeDays, books, completionEvents ->
            activeDays to maxOf(books.count { it.book.isFinished }, completionEvents)
        }
    ) { inputs, buckets, completions, allHistory, activeAndFinished ->
        val (allBuckets, allCompletions) = allHistory
        val (activeDays, allTimeFinished) = activeAndFinished
        val locale = Locale.getDefault()
        val today = LocalDate.now()
        val availableCharts = when (inputs.period) {
            StatsPeriod.DAY, StatsPeriod.WEEK -> listOf(StatsChartType.LINE, StatsChartType.BAR)
            StatsPeriod.MONTH, StatsPeriod.YEAR -> listOf(StatsChartType.LINE, StatsChartType.BAR, StatsChartType.HEATMAP)
        }
        val effectiveChartType = if (inputs.chartType in availableCharts) {
            inputs.chartType
        } else {
            StatsChartType.LINE
        }

        val (start, end) = ReadingStatsAggregator.dateRangeFor(inputs.period, inputs.anchorDate, locale)
        val isCurrentPeriod = !today.isBefore(start) && !today.isAfter(end)
        val canStepNext = end.isBefore(today)

        val chartPoints = ReadingStatsAggregator.buildSeries(
            period = inputs.period,
            metric = inputs.metric,
            anchorDate = inputs.anchorDate,
            buckets = buckets,
            completions = completions,
            locale = locale
        )

        val averageChartPoints = if (effectiveChartType != StatsChartType.HEATMAP) {
            ReadingStatsAggregator.buildAverageSeries(
                period = inputs.period,
                metric = inputs.metric,
                anchorDate = inputs.anchorDate,
                allBuckets = allBuckets,
                allCompletions = allCompletions,
                dayAverageMode = inputs.dayAverageMode,
                today = today,
                locale = locale
            )
        } else {
            emptyList()
        }

        val heatmapCells = if (effectiveChartType == StatsChartType.HEATMAP) {
            ReadingStatsAggregator.buildHeatmapCells(
                period = inputs.period,
                metric = inputs.metric,
                anchorDate = inputs.anchorDate,
                buckets = buckets,
                completions = completions,
                locale = locale
            )
        } else {
            emptyList()
        }

        val summary = ReadingStatsAggregator.computeSummary(
            period = inputs.period,
            anchorDate = inputs.anchorDate,
            buckets = buckets,
            completions = completions,
            today = today,
            locale = locale
        )

        val streaks = ReadingStatsAggregator.computeStreaks(activeDays, today)
        val bookBreakdowns = ReadingStatsAggregator.computeBookBreakdowns(buckets, completions)

        StatisticsUiState(
            period = inputs.period,
            anchorDate = inputs.anchorDate,
            periodTitle = ReadingStatsAggregator.formatPeriodTitle(inputs.period, inputs.anchorDate, locale),
            canStepNext = canStepNext,
            isCurrentPeriod = isCurrentPeriod,
            selectedMetric = inputs.metric,
            chartType = effectiveChartType,
            dayAverageMode = inputs.dayAverageMode,
            availableChartTypes = availableCharts,
            chartPoints = chartPoints,
            averageChartPoints = averageChartPoints,
            heatmapCells = heatmapCells,
            summary = summary,
            streaks = streaks,
            allTimeBooksFinished = allTimeFinished,
            bookBreakdowns = bookBreakdowns
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StatisticsUiState(
            periodTitle = ReadingStatsAggregator.formatPeriodTitle(StatsPeriod.DAY, LocalDate.now())
        )
    )

    fun selectPeriod(period: StatsPeriod) {
        _period.value = period
    }

    fun selectMetric(metric: StatsMetric) {
        _metric.value = metric
    }

    fun selectChartType(chartType: StatsChartType) {
        _chartType.value = chartType
        preferences.setStatsChartType(chartType)
    }

    fun selectDayAverageMode(mode: DayAverageMode) {
        _dayAverageMode.value = mode
    }

    fun stepPrevious() {
        val current = _anchorDate.value
        _anchorDate.value = when (_period.value) {
            StatsPeriod.DAY -> current.minusDays(1)
            StatsPeriod.WEEK -> current.minusWeeks(1)
            StatsPeriod.MONTH -> current.minusMonths(1)
            StatsPeriod.YEAR -> current.minusYears(1)
        }
    }

    fun stepNext() {
        val today = LocalDate.now()
        val current = _anchorDate.value
        val candidate = when (_period.value) {
            StatsPeriod.DAY -> current.plusDays(1)
            StatsPeriod.WEEK -> current.plusWeeks(1)
            StatsPeriod.MONTH -> current.plusMonths(1)
            StatsPeriod.YEAR -> current.plusYears(1)
        }
        _anchorDate.value = if (candidate.isAfter(today)) today else candidate
    }

    fun jumpToToday() {
        _anchorDate.value = LocalDate.now()
    }

    fun jumpToDate(date: LocalDate) {
        val today = LocalDate.now()
        _anchorDate.value = if (date.isAfter(today)) today else date
    }
}
