# Reading Statistics Schema

This document specifies the Room SQLite database schema, tracking invariants, aggregation rules, and external API sync design for Librilux's reading statistics system (introduced in `LibriluxDatabase` **version 2**).

---

## Storage Philosophy

- **Bounded growth**: Raw tap/tick events are never stored. Reading activity is aggregated into hourly buckets per book (`reading_stats_buckets`), capping storage at most 24 rows/day per actively read book (~1.5 MB over 10 years for a heavy daily reader).
- **Historical accuracy**: Hourly buckets preserve exact 24-hour granularity for *any* past day, daily granularity for weeks/months/heatmaps, and monthly granularity for years.
- **Reread-safe**: Buckets accumulate by `(dateIso, hourOfDay, bookHash)` and book completions are append-only by `(bookHash, completedDateIso)`, so rereading a book never wipes or overwrites earlier history.
- **External API sync ready**: Both tables carry `bookHash` (SHA-256), denormalized `bookTitle`/`bookAuthor`, ISO-8601 dates, UTC epoch timestamps (`updatedAt`), and a nullable `syncedAt` watermark for incremental push/pull to external trackers.

---

## Tables

### 1. `reading_stats_buckets`

Defined in `ReadingStatsBucketEntity.kt`. Stores aggregated reading activity for a single book within a single local clock hour.

**Primary Key**: `(dateIso, hourOfDay, bookHash)`

| Column | SQLite Type | Nullable | Default | Description |
| :--- | :--- | :--- | :--- | :--- |
| `dateIso` | `TEXT` | No | — | Local calendar date in ISO-8601 format (`YYYY-MM-DD`). |
| `dateEpochDay` | `INTEGER` | No | — | `LocalDate.toEpochDay()` for fast integer range and streak queries. |
| `hourOfDay` | `INTEGER` | No | — | Local hour of day (`0`–`23`). |
| `bookHash` | `TEXT` | No | — | SHA-256 hash of the book file, linking to `books.fileHash`. |
| `bookTitle` | `TEXT` | No | — | Denormalized book title snapshot (preserved if file is removed). |
| `bookAuthor` | `TEXT` | No | — | Denormalized author snapshot. |
| `readingTimeMs` | `INTEGER` | No | `0` | Active foreground reading duration in milliseconds. |
| `pagesRead` | `INTEGER` | No | `0` | Count of qualifying sequentially read pages. |
| `wordsRead` | `INTEGER` | No | `0` | Total words across qualifying sequentially read pages (`0` for PDFs). |
| `wordsHighlighted` | `INTEGER` | No | `0` | Historical count of words highlighted during this hour. |
| `updatedAt` | `INTEGER` | No | `now` | UTC epoch millis of the last modification. |
| `syncedAt` | `INTEGER` | Yes | `NULL` | UTC epoch millis when last synced to an external tracker API (`NULL` = unsynced / dirty). |

**Indices**:
- `index_reading_stats_buckets_dateEpochDay` on `(dateEpochDay)`
- `index_reading_stats_buckets_bookHash` on `(bookHash)`
- `index_reading_stats_buckets_updatedAt` on `(updatedAt)`

---

### 2. `book_completion_events`

Defined in `BookCompletionEntity.kt`. Append-only log of book completion events (supports multiple rereads across different dates).

**Primary Key**: `id` (`INTEGER PRIMARY KEY AUTOINCREMENT`)

| Column | SQLite Type | Nullable | Default | Description |
| :--- | :--- | :--- | :--- | :--- |
| `id` | `INTEGER` | No | Auto | Surrogate row ID. |
| `bookHash` | `TEXT` | No | — | SHA-256 hash of the completed book. |
| `bookTitle` | `TEXT` | No | — | Book title snapshot at completion time. |
| `bookAuthor` | `TEXT` | No | — | Book author snapshot at completion time. |
| `completedAt` | `INTEGER` | No | `now` | Exact UTC epoch millis when finished. |
| `completedDateIso` | `TEXT` | No | — | Local calendar date (`YYYY-MM-DD`). |
| `completedEpochDay` | `INTEGER` | No | — | `LocalDate.toEpochDay()`. |
| `completedHour` | `INTEGER` | No | — | Local hour of day (`0`–`23`). |
| `totalReadingTimeMs` | `INTEGER` | No | `0` | Snapshot of cumulative `readingTimeMs` spent in this book up to completion. |
| `source` | `TEXT` | No | `"AUTO_END"` | Completion origin: `"AUTO_END"` (reached sequentially in Reader) or `"MANUAL"`. |
| `updatedAt` | `INTEGER` | No | `now` | UTC epoch millis of last modification. |
| `syncedAt` | `INTEGER` | Yes | `NULL` | UTC epoch millis when last synced to an external tracker API. |

**Indices**:
- `index_book_completion_events_bookHash_completedDateIso` (**UNIQUE**) on `(bookHash, completedDateIso)` — prevents same-day duplicate completion triggers while allowing rereads on later dates.
- `index_book_completion_events_completedEpochDay` on `(completedEpochDay)`
- `index_book_completion_events_bookHash` on `(bookHash)`

---

## Tracking Semantics (`ReadingSessionTracker`)

| Metric | Rule |
| :--- | :--- |
| **Time spent reading** | Active only while `ReaderScreen` is mounted AND the Activity is foregrounded (`ON_RESUME` to `ON_PAUSE`). Auto-pauses after **5 minutes** (`300_000 ms`) of no pointer/page interaction; keeps counting while in-reader modals are open. Sessions crossing hour or midnight boundaries are split cleanly across buckets. |
| **Pages read** | Incremented (`+1`) only on a forward sequential turn (`newPageIndex == currentPageIndex + 1`) after **>= 2 seconds** (`2_000 ms`) dwell on the page. Rapid flipping (`< 2s`), backward turns, and jumps (TOC, Bookmarks, Highlights, Search, Scrub slider, Return) are excluded. |
| **Words read** | Strictly coupled to counted pages: credits the whitespace-delimited word count of the page just finished (excluding images/ornaments) only when that page passes the forward `+1` + `>= 2s` dwell check. Neither skipped pages nor jumped-to landing pages are counted unless the user continues reading sequentially from the jump target. PDFs credit `0` words. |
| **Books read** | Emitted on a `< 98.5%` -> `>= 98.5%` transition reached via sequential reading (`!viaJump`). Starting a reread drops progress below `98.5%`, resetting finished state so completing the book again on a later date records a new `book_completion_events` row. |
| **Words highlighted** | Credited at highlight creation time (`addHighlight`) into the active hour bucket. Retained as historical activity even if the highlight is later deleted. |

---

## Aggregation & Sync Notes

- **Periods**:
  - `DAY`: 24 hourly buckets (`00`–`23`) for `anchorDate`.
  - `WEEK`: 7 daily totals aligned to `WeekFields.of(Locale.getDefault()).firstDayOfWeek`.
  - `MONTH`: 28–31 daily totals (also rendered as a 7-column calendar heatmap).
  - `YEAR`: 12 monthly totals (also rendered as a 52-week contribution heatmap).
- **Streaks**: Computed from `SELECT DISTINCT dateEpochDay FROM reading_stats_buckets WHERE readingTimeMs > 0`. Current streak stays active if the latest active day is today or yesterday.
- **External API Sync**: Whenever `ReadingStatsDao.incrementBucket` modifies a bucket, `syncedAt` is reset to `NULL`. A future sync worker can query `WHERE syncedAt IS NULL OR updatedAt > syncedAt` to push only changed hourly buckets and completions.
