package com.librilux.app.domain.stats

import com.librilux.app.domain.ReaderPage
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Delta emitted by [ReadingSessionTracker] whenever active reading time, counted pages/words,
 * or highlighted words should be persisted to a `(dateIso, hourOfDay, bookHash)` bucket.
 */
data class ReadingBucketDelta(
    val dateIso: String,
    val dateEpochDay: Long,
    val hourOfDay: Int,
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val deltaReadingTimeMs: Long = 0L,
    val deltaPagesRead: Int = 0,
    val deltaWordsRead: Int = 0,
    val deltaWordsHighlighted: Int = 0,
    val updatedAt: Long
)

/**
 * Completion event emitted when a book transitions from `< 98.5%` to `>= 98.5%` via sequential
 * reading (or manual finish).
 */
data class BookCompletionDelta(
    val bookHash: String,
    val bookTitle: String,
    val bookAuthor: String,
    val completedAt: Long,
    val completedDateIso: String,
    val completedEpochDay: Long,
    val completedHour: Int,
    val source: String
)

/**
 * Pure, deterministic reading-session state machine.
 *
 * Guarantees:
 * - Only counts active foreground reading time while a book is open in the Reader.
 * - Auto-pauses after [INACTIVITY_TIMEOUT_MS] (5 minutes) of no interaction; resumes cleanly
 *   on the next interaction without crediting the idle gap.
 * - Splits reading time cleanly across hour and midnight boundaries.
 * - Strictly couples pages read and words read: credits `+1` page and its words ONLY on a
 *   forward `+1` sequential turn after [MIN_PAGE_DWELL_MS] (2 seconds) dwell.
 * - Rapid flipping (`< 2s`), backward turns, and jumps (bookmarks, search, TOC, highlights,
 *   scrubbing) never count skipped pages OR the jumped-to landing page. Continuing sequentially
 *   from the jumped-to page after `>= 2s` dwell resumes counting automatically.
 * - Supports rereads cleanly: dropping below [COMPLETION_THRESHOLD_PERCENT] (98.5%) resets
 *   in-session finished state so finishing again on a later date emits a fresh completion event.
 */
class ReadingSessionTracker(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val onEmitBucketDelta: (ReadingBucketDelta) -> Unit,
    private val onEmitBookCompletion: (BookCompletionDelta) -> Unit
) {
    private var activeBookHash: String? = null
    private var activeBookTitle: String = ""
    private var activeBookAuthor: String = ""

    private var isForeground: Boolean = false
    private var lastTickMs: Long = 0L
    private var lastInteractionMs: Long = 0L

    private var currentPageIndex: Int = -1
    private var currentPageWordCount: Int = 0
    private var pageEnteredAtMs: Long = 0L
    private var wasFinished: Boolean = false

    val isActive: Boolean
        get() = activeBookHash != null

    fun openBook(
        bookHash: String,
        bookTitle: String,
        bookAuthor: String,
        initialPageIndex: Int,
        initialPageWordCount: Int,
        isInitiallyFinished: Boolean
    ) {
        if (activeBookHash != null && activeBookHash != bookHash) {
            flushActiveTime()
        }
        val now = clock()
        activeBookHash = bookHash
        activeBookTitle = bookTitle
        activeBookAuthor = bookAuthor
        currentPageIndex = initialPageIndex
        currentPageWordCount = initialPageWordCount.coerceAtLeast(0)
        pageEnteredAtMs = now
        wasFinished = isInitiallyFinished
        lastInteractionMs = now
        lastTickMs = now
    }

    fun closeBook() {
        flushActiveTime()
        activeBookHash = null
        activeBookTitle = ""
        activeBookAuthor = ""
        currentPageIndex = -1
        currentPageWordCount = 0
        pageEnteredAtMs = 0L
        wasFinished = false
    }

    fun onForegrounded() {
        val now = clock()
        isForeground = true
        lastTickMs = now
        lastInteractionMs = now
        pageEnteredAtMs = now
    }

    fun onBackgrounded() {
        flushActiveTime()
        isForeground = false
    }

    fun onUserInteraction() {
        if (activeBookHash == null || !isForeground) return
        val now = clock()
        flushActiveTimeAt(now)
        lastInteractionMs = now
        lastTickMs = now
    }

    fun onPeriodicTick() {
        if (activeBookHash == null || !isForeground) return
        flushActiveTimeAt(clock())
    }

    /**
     * Updates the current page anchor after pagination/re-layout without counting a page turn.
     */
    fun onPageAnchorUpdated(pageIndex: Int, pageWordCount: Int) {
        if (activeBookHash == null) return
        val now = clock()
        val changed = currentPageIndex != pageIndex
        currentPageIndex = pageIndex
        currentPageWordCount = pageWordCount.coerceAtLeast(0)
        if (changed || pageEnteredAtMs == 0L) {
            pageEnteredAtMs = now
        }
    }

    /**
     * Called on normal user-driven page turns (Paged mode, PDF mode, or Infinite Scroll page crossing).
     */
    fun onSequentialPageChanged(newPageIndex: Int, newPageWordCount: Int) {
        val hash = activeBookHash ?: return
        val now = clock()
        if (isForeground) {
            flushActiveTimeAt(now)
            lastInteractionMs = now
            lastTickMs = now
        }

        if (currentPageIndex >= 0 && newPageIndex == currentPageIndex + 1) {
            val dwellMs = now - pageEnteredAtMs
            if (dwellMs >= MIN_PAGE_DWELL_MS) {
                emitInstantDelta(
                    now = now,
                    bookHash = hash,
                    deltaPages = 1,
                    deltaWords = currentPageWordCount.coerceAtLeast(0)
                )
            }
        }

        currentPageIndex = newPageIndex
        currentPageWordCount = newPageWordCount.coerceAtLeast(0)
        pageEnteredAtMs = now
    }

    /**
     * Called when the user jumps via TOC, Bookmarks, Highlights, Search, Scrub slider, or Return.
     * Excludes skipped pages AND the jumped-to landing page; resuming forward `+1` turns after
     * `>= 2s` dwell on the new page automatically resumes counting.
     */
    fun onJumpToPosition(newPageIndex: Int, newPageWordCount: Int) {
        if (activeBookHash == null) return
        val now = clock()
        if (isForeground) {
            flushActiveTimeAt(now)
            lastInteractionMs = now
            lastTickMs = now
        }
        currentPageIndex = newPageIndex
        currentPageWordCount = newPageWordCount.coerceAtLeast(0)
        pageEnteredAtMs = now
    }

    /**
     * Records words highlighted as historical activity at the moment a highlight is created.
     */
    fun recordHighlightWords(selectedText: String) {
        val hash = activeBookHash ?: return
        val wordCount = countWordsInText(selectedText)
        if (wordCount <= 0) return
        val now = clock()
        if (isForeground) {
            flushActiveTimeAt(now)
            lastInteractionMs = now
            lastTickMs = now
        }
        emitInstantDelta(
            now = now,
            bookHash = hash,
            deltaWordsHighlighted = wordCount
        )
    }

    /**
     * Tracks book completion transitions (`< 98.5%` -> `>= 98.5%`) when reached via sequential
     * reading (`!viaJump`). Dropping below `98.5%` resets [wasFinished] so future rereads count.
     */
    fun onProgressUpdated(progressPercent: Float, viaJump: Boolean) {
        val hash = activeBookHash ?: return
        val isNowFinished = progressPercent >= COMPLETION_THRESHOLD_PERCENT
        if (!wasFinished && isNowFinished && !viaJump) {
            val now = clock()
            val zdt = Instant.ofEpochMilli(now).atZone(zoneIdProvider())
            val localDate = zdt.toLocalDate()
            onEmitBookCompletion(
                BookCompletionDelta(
                    bookHash = hash,
                    bookTitle = activeBookTitle,
                    bookAuthor = activeBookAuthor,
                    completedAt = now,
                    completedDateIso = localDate.toString(),
                    completedEpochDay = localDate.toEpochDay(),
                    completedHour = zdt.hour,
                    source = "AUTO_END"
                )
            )
        }
        wasFinished = isNowFinished
    }

    fun flushActiveTime() {
        flushActiveTimeAt(clock())
    }

    private fun flushActiveTimeAt(now: Long) {
        val hash = activeBookHash ?: return
        if (!isForeground || lastTickMs <= 0L) return

        val effectiveEnd = minOf(now, lastInteractionMs + INACTIVITY_TIMEOUT_MS)
        if (effectiveEnd > lastTickMs) {
            val zone = zoneIdProvider()
            var cursor = lastTickMs
            while (cursor < effectiveEnd) {
                val zdt = Instant.ofEpochMilli(cursor).atZone(zone)
                val nextHourMs = zdt.truncatedTo(ChronoUnit.HOURS)
                    .plusHours(1)
                    .toInstant()
                    .toEpochMilli()
                val sliceEnd = minOf(effectiveEnd, nextHourMs)
                val deltaMs = sliceEnd - cursor
                if (deltaMs > 0L) {
                    val localDate = zdt.toLocalDate()
                    onEmitBucketDelta(
                        ReadingBucketDelta(
                            dateIso = localDate.toString(),
                            dateEpochDay = localDate.toEpochDay(),
                            hourOfDay = zdt.hour,
                            bookHash = hash,
                            bookTitle = activeBookTitle,
                            bookAuthor = activeBookAuthor,
                            deltaReadingTimeMs = deltaMs,
                            updatedAt = sliceEnd
                        )
                    )
                }
                cursor = sliceEnd
            }
            lastTickMs = effectiveEnd
        }
    }

    private fun emitInstantDelta(
        now: Long,
        bookHash: String,
        deltaPages: Int = 0,
        deltaWords: Int = 0,
        deltaWordsHighlighted: Int = 0
    ) {
        val zdt = Instant.ofEpochMilli(now).atZone(zoneIdProvider())
        val localDate = zdt.toLocalDate()
        onEmitBucketDelta(
            ReadingBucketDelta(
                dateIso = localDate.toString(),
                dateEpochDay = localDate.toEpochDay(),
                hourOfDay = zdt.hour,
                bookHash = bookHash,
                bookTitle = activeBookTitle,
                bookAuthor = activeBookAuthor,
                deltaPagesRead = deltaPages,
                deltaWordsRead = deltaWords,
                deltaWordsHighlighted = deltaWordsHighlighted,
                updatedAt = now
            )
        )
    }

    companion object {
        const val INACTIVITY_TIMEOUT_MS = 5 * 60 * 1000L // 5 minutes
        const val MIN_PAGE_DWELL_MS = 2_000L // 2 seconds
        const val COMPLETION_THRESHOLD_PERCENT = 98.5f

        fun countWordsInPage(page: ReaderPage?): Int {
            if (page == null) return 0
            var total = 0
            for (para in page.paragraphs) {
                if (para.isImage || para.isOrnament || para.isAsterism) continue
                total += countWordsInText(para.text)
            }
            return total
        }

        fun countWordsInText(text: String): Int {
            if (text.isBlank()) return 0
            var count = 0
            var inWord = false
            for (ch in text) {
                if (ch.isWhitespace()) {
                    inWord = false
                } else if (!inWord) {
                    inWord = true
                    count++
                }
            }
            return count
        }
    }
}
