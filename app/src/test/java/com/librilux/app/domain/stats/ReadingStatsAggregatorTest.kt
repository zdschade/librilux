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
}
