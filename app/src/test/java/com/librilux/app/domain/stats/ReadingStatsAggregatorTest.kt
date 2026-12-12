package com.librilux.app.domain.stats

import com.librilux.app.data.local.entity.BookCompletionEntity
import com.librilux.app.data.local.entity.ReadingStatsBucketEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class ReadingStatsAggregatorTest {

    @Test
    fun `builds 24 hourly points for day period`() {
        val date = LocalDate.of(2026, 11, 26)
        val buckets = listOf(
            ReadingStatsBucketEntity(
                dateIso = date.toString(),
                dateEpochDay = date.toEpochDay(),
                hourOfDay = 9,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 15 * 60_000L,
                pagesRead = 12,
                wordsRead = 3600
            ),
            ReadingStatsBucketEntity(
                dateIso = date.toString(),
                dateEpochDay = date.toEpochDay(),
                hourOfDay = 9,
                bookHash = "h2",
                bookTitle = "Foundation",
                bookAuthor = "Isaac Asimov",
                readingTimeMs = 10 * 60_000L,
                pagesRead = 8,
                wordsRead = 2400
            )
        )

        val points = ReadingStatsAggregator.buildSeries(
            period = StatsPeriod.DAY,
            metric = StatsMetric.TIME,
            anchorDate = date,
            buckets = buckets,
            completions = emptyList(),
            locale = Locale.US
        )

        assertEquals(24, points.size)
        assertEquals(25 * 60_000L, points[9].value)
        assertEquals(0L, points[10].value)
        assertEquals("09:00 – 10:00", points[9].fullLabel)
    }

    @Test
    fun `builds 12 monthly points for year period and counts books completed`() {
        val d1 = LocalDate.of(2026, 3, 12)
        val d2 = LocalDate.of(2026, 11, 26)
        val completions = listOf(
            BookCompletionEntity(
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                completedDateIso = d1.toString(),
                completedEpochDay = d1.toEpochDay(),
                completedHour = 21
            ),
            BookCompletionEntity(
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                completedDateIso = d2.toString(),
                completedEpochDay = d2.toEpochDay(),
                completedHour = 22
            )
        )

        val points = ReadingStatsAggregator.buildSeries(
            period = StatsPeriod.YEAR,
            metric = StatsMetric.BOOKS,
            anchorDate = d2,
            buckets = emptyList(),
            completions = completions,
            locale = Locale.US
        )

        assertEquals(12, points.size)
        assertEquals(1L, points[2].value) // March
        assertEquals(1L, points[10].value) // November
        assertEquals(0L, points[0].value)
    }

    @Test
    fun `computes current and longest streaks accurately with yesterday grace`() {
        val today = LocalDate.of(2026, 11, 26)
        val days = listOf(
            today.minusDays(10).toEpochDay(),
            today.minusDays(9).toEpochDay(),
            today.minusDays(8).toEpochDay(),
            today.minusDays(7).toEpochDay(),
            today.minusDays(3).toEpochDay(),
            today.minusDays(2).toEpochDay(),
            today.minusDays(1).toEpochDay()
        )

        val streaks = ReadingStatsAggregator.computeStreaks(days, today)
        assertEquals(3, streaks.currentStreakDays)
        assertEquals(4, streaks.longestStreakDays)
    }

    @Test
    fun `computes summary wpm and per-book breakdown shares`() {
        val date = LocalDate.of(2026, 11, 26)
        val buckets = listOf(
            ReadingStatsBucketEntity(
                dateIso = date.toString(),
                dateEpochDay = date.toEpochDay(),
                hourOfDay = 14,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 30 * 60_000L,
                pagesRead = 25,
                wordsRead = 7500
            ),
            ReadingStatsBucketEntity(
                dateIso = date.toString(),
                dateEpochDay = date.toEpochDay(),
                hourOfDay = 15,
                bookHash = "h2",
                bookTitle = "Foundation",
                bookAuthor = "Isaac Asimov",
                readingTimeMs = 10 * 60_000L,
                pagesRead = 10,
                wordsRead = 2500
            )
        )

        val summary = ReadingStatsAggregator.computeSummary(
            period = StatsPeriod.DAY,
            anchorDate = date,
            buckets = buckets,
            completions = emptyList(),
            today = date,
            locale = Locale.US
        )
        assertEquals(40 * 60_000L, summary.totalTimeMs)
        assertEquals(35, summary.totalPages)
        assertEquals(10_000, summary.totalWords)
        assertEquals(250, summary.avgWpm)

        val breakdowns = ReadingStatsAggregator.computeBookBreakdowns(buckets, emptyList())
        assertEquals(2, breakdowns.size)
        assertEquals("Dune", breakdowns[0].title)
        assertEquals(0.75f, breakdowns[0].shareFraction, 0.01f)
        assertEquals(0.25f, breakdowns[1].shareFraction, 0.01f)
    }

    @Test
    fun `builds day average series for all days vs same weekday`() {
        // Two Tuesdays (Nov 17 & Nov 24) and one Wednesday (Nov 18), spanning 8 days (Nov 17..Nov 24)
        val tue1 = LocalDate.of(2026, 11, 17)
        val wed1 = LocalDate.of(2026, 11, 18)
        val tue2 = LocalDate.of(2026, 11, 24)

        val buckets = listOf(
            ReadingStatsBucketEntity(
                dateIso = tue1.toString(),
                dateEpochDay = tue1.toEpochDay(),
                hourOfDay = 20,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 40 * 60_000L,
                pagesRead = 40
            ),
            ReadingStatsBucketEntity(
                dateIso = wed1.toString(),
                dateEpochDay = wed1.toEpochDay(),
                hourOfDay = 20,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 20 * 60_000L,
                pagesRead = 20
            ),
            ReadingStatsBucketEntity(
                dateIso = tue2.toString(),
                dateEpochDay = tue2.toEpochDay(),
                hourOfDay = 20,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                readingTimeMs = 20 * 60_000L,
                pagesRead = 20
            )
        )

        val allDaysAvg = ReadingStatsAggregator.buildAverageSeries(
            period = StatsPeriod.DAY,
            metric = StatsMetric.PAGES,
            anchorDate = tue2,
            allBuckets = buckets,
            allCompletions = emptyList(),
            dayAverageMode = DayAverageMode.ALL_DAYS,
            today = tue2,
            locale = Locale.US
        )
        assertEquals(24, allDaysAvg.size)
        // Total 80 pages across 8 days (Nov 17..Nov 24) = 10 pages/day at hour 20
        assertEquals(10L, allDaysAvg[20].value)

        val sameWeekdayAvg = ReadingStatsAggregator.buildAverageSeries(
            period = StatsPeriod.DAY,
            metric = StatsMetric.PAGES,
            anchorDate = tue2,
            allBuckets = buckets,
            allCompletions = emptyList(),
            dayAverageMode = DayAverageMode.SAME_WEEKDAY,
            today = tue2,
            locale = Locale.US
        )
        assertEquals(24, sameWeekdayAvg.size)
        // Total 60 pages across 2 Tuesdays = 30 pages/Tuesday at hour 20
        assertEquals(30L, sameWeekdayAvg[20].value)
    }

    @Test
    fun `builds week average series across multiple weeks`() {
        val mon1 = LocalDate.of(2026, 11, 16)
        val mon2 = LocalDate.of(2026, 11, 23)
        val buckets = listOf(
            ReadingStatsBucketEntity(
                dateIso = mon1.toString(),
                dateEpochDay = mon1.toEpochDay(),
                hourOfDay = 10,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                pagesRead = 10
            ),
            ReadingStatsBucketEntity(
                dateIso = mon2.toString(),
                dateEpochDay = mon2.toEpochDay(),
                hourOfDay = 10,
                bookHash = "h1",
                bookTitle = "Dune",
                bookAuthor = "Frank Herbert",
                pagesRead = 30
            )
        )

        val weekAvg = ReadingStatsAggregator.buildAverageSeries(
            period = StatsPeriod.WEEK,
            metric = StatsMetric.PAGES,
            anchorDate = mon2,
            allBuckets = buckets,
            allCompletions = emptyList(),
            today = mon2,
            locale = Locale.US
        )
        assertEquals(7, weekAvg.size)
        // In Locale.US, week starts on Sunday (index 0), so Monday is index 1 -> (10 + 30) / 2 = 20
        assertEquals(20L, weekAvg[1].value)
    }
}
