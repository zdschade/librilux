package com.librilux.app.domain.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class ReadingSessionTrackerTest {

    private val utc = ZoneOffset.UTC

    private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long {
        return LocalDateTime.of(year, month, day, hour, minute, second).toInstant(utc).toEpochMilli()
    }

    @Test
    fun `counts active foreground reading time and ignores backgrounded time`() {
        var now = epochMs(2026, 11, 26, 14, 0, 0)
        val deltas = mutableListOf<ReadingBucketDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = { deltas.add(it) },
            onEmitBookCompletion = {}
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 0, 250, false)
        tracker.onForegrounded()

        // Read for 2 minutes
        now += 2 * 60_000L
        tracker.onBackgrounded()

        // Backgrounded for 10 minutes — must NOT count
        now += 10 * 60_000L
        tracker.onForegrounded()

        // Read for 1 more minute
        now += 60_000L
        tracker.onBackgrounded()

        val totalMs = deltas.sumOf { it.deltaReadingTimeMs }
        assertEquals(3 * 60_000L, totalMs)
    }

    @Test
    fun `auto pauses after 5 minutes of inactivity and resumes cleanly without crediting idle gap`() {
        var now = epochMs(2026, 11, 26, 10, 0, 0)
        val deltas = mutableListOf<ReadingBucketDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = { deltas.add(it) },
            onEmitBookCompletion = {}
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 0, 250, false)
        tracker.onForegrounded()

        // User goes idle for 12 minutes -> only 5 minutes should be credited
        now += 12 * 60_000L
        tracker.onUserInteraction()
        assertEquals(5 * 60_000L, deltas.sumOf { it.deltaReadingTimeMs })

        // User reads for 90 seconds after waking up -> should add 90s cleanly
        now += 90_000L
        tracker.onBackgrounded()
        assertEquals(5 * 60_000L + 90_000L, deltas.sumOf { it.deltaReadingTimeMs })
    }

    @Test
    fun `splits reading time cleanly across hour and midnight boundaries`() {
        var now = epochMs(2026, 11, 26, 23, 57, 0)
        val deltas = mutableListOf<ReadingBucketDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = { deltas.add(it) },
            onEmitBookCompletion = {}
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 0, 250, false)
        tracker.onForegrounded()

        // 4 minutes across midnight: 3m in 2026-11-26 23:00, 1m in 2026-11-27 00:00
        now += 4 * 60_000L
        tracker.onBackgrounded()

        assertEquals(2, deltas.size)
        assertEquals("2026-11-26", deltas[0].dateIso)
        assertEquals(23, deltas[0].hourOfDay)
        assertEquals(3 * 60_000L, deltas[0].deltaReadingTimeMs)

        assertEquals("2026-11-27", deltas[1].dateIso)
        assertEquals(0, deltas[1].hourOfDay)
        assertEquals(1 * 60_000L, deltas[1].deltaReadingTimeMs)
    }

    @Test
    fun `couples pages and words strictly to forward sequential turns with 2s dwell and excludes jumps and rapid flips`() {
        var now = epochMs(2026, 11, 26, 15, 0, 0)
        val deltas = mutableListOf<ReadingBucketDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = { deltas.add(it) },
            onEmitBookCompletion = {}
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 0, 300, false)
        tracker.onForegrounded()

        // Rapid flip (< 2s): neither page nor words counted
        now += 1_000L
        tracker.onSequentialPageChanged(1, 280)
        assertEquals(0, deltas.sumOf { it.deltaPagesRead })
        assertEquals(0, deltas.sumOf { it.deltaWordsRead })

        // Normal read (>= 2s) on page 1 -> turn to page 2: credits page 1 (280 words)
        now += 10_000L
        tracker.onSequentialPageChanged(2, 310)
        assertEquals(1, deltas.sumOf { it.deltaPagesRead })
        assertEquals(280, deltas.sumOf { it.deltaWordsRead })

        // Backward turn (2 -> 1) even after >= 2s: ignored
        now += 10_000L
        tracker.onSequentialPageChanged(1, 280)
        assertEquals(1, deltas.sumOf { it.deltaPagesRead })
        assertEquals(280, deltas.sumOf { it.deltaWordsRead })

        // Jump to page 50 (e.g. bookmark/search): skipped pages AND page 50 itself NOT counted
        now += 5_000L
        tracker.onJumpToPosition(50, 400)
        assertEquals(1, deltas.sumOf { it.deltaPagesRead })
        assertEquals(280, deltas.sumOf { it.deltaWordsRead })

        // Leave page 50 by jumping back (e.g. Return button): still 0 added for page 50
        now += 5_000L
        tracker.onJumpToPosition(2, 310)
        assertEquals(1, deltas.sumOf { it.deltaPagesRead })
        assertEquals(280, deltas.sumOf { it.deltaWordsRead })

        // Jump to page 50 again, dwell >= 2s, and CONTINUE reading sequentially (50 -> 51): page 50 IS counted!
        now += 5_000L
        tracker.onJumpToPosition(50, 400)
        now += 8_000L
        tracker.onSequentialPageChanged(51, 350)
        assertEquals(2, deltas.sumOf { it.deltaPagesRead })
        assertEquals(280 + 400, deltas.sumOf { it.deltaWordsRead })
    }

    @Test
    fun `records completion at 98_5 percent sequentially, ignores jump to end, and supports rereads`() {
        var now = epochMs(2026, 1, 15, 20, 0, 0)
        val completions = mutableListOf<BookCompletionDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = {},
            onEmitBookCompletion = { completions.add(it) }
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 98, 250, false)

        // Direct jump to 99% should NOT trigger completion
        tracker.onProgressUpdated(99.0f, viaJump = true)
        assertTrue(completions.isEmpty())

        // Drop back below 98.5% then read sequentially past 98.5% -> triggers completion #1
        tracker.onProgressUpdated(98.0f, viaJump = false)
        tracker.onProgressUpdated(98.5f, viaJump = false)
        assertEquals(1, completions.size)
        assertEquals("2026-01-15", completions[0].completedDateIso)

        // Staying at >= 98.5% does not emit duplicates
        tracker.onProgressUpdated(100.0f, viaJump = false)
        assertEquals(1, completions.size)

        // Reread months later: drop to Chapter 1 (1%) and finish again sequentially -> triggers completion #2
        now = epochMs(2026, 11, 26, 21, 30, 0)
        tracker.onProgressUpdated(1.0f, viaJump = true)
        tracker.onProgressUpdated(99.0f, viaJump = false)
        assertEquals(2, completions.size)
        assertEquals("2026-11-26", completions[1].completedDateIso)
    }

    @Test
    fun `counts highlighted words accurately`() {
        val now = epochMs(2026, 11, 26, 12, 30, 0)
        val deltas = mutableListOf<ReadingBucketDelta>()
        val tracker = ReadingSessionTracker(
            clock = { now },
            zoneIdProvider = { utc },
            onEmitBucketDelta = { deltas.add(it) },
            onEmitBookCompletion = {}
        )

        tracker.openBook("hash1", "Dune", "Frank Herbert", 10, 250, false)
        tracker.recordHighlightWords("Fear is the mind-killer.")

        assertEquals(1, deltas.size)
        assertEquals(4, deltas[0].deltaWordsHighlighted)
    }
}
