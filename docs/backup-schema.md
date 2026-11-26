# Backup File Schema (`.librilux.json`)

This document specifies the JSON schema for Librilux's reading-data backup files (`.librilux.json`), defined in `BackupModels.kt` and processed by `BackupManager.kt`.

> **Note**: Book files (`.epub`, `.pdf`, `.mobi`, etc.) and extracted covers are **never** embedded in backups. Backups contain only reading state, organization, annotations, statistics, and preferences.

---

## Top-Level Payload (`LibriluxBackupPayload`)

Current exported `schemaVersion`: **`2`** (fully backwards-compatible with `schemaVersion: 1` backups via default empty lists and `ignoreUnknownKeys = true`).

| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `schemaVersion` | `Int` | `2` | Backup format version (`1` = pre-statistics, `2` = includes reading statistics). |
| `appVersion` | `String` | `"0.4.0"` | Librilux version that generated the backup. |
| `exportedAt` | `Long` | `now` | UTC epoch millis when the backup was created. |
| `preferences` | `BackupPreferencesRecord?` | `null` | App theme, library display defaults, and `ReaderSettings`. |
| `shelves` | `List<BackupShelfRecord>` | `[]` | Custom user shelves. |
| `books` | `List<BackupBookRecord>` | `[]` | Active library books, reading positions, and shelf memberships. |
| `archivedProgress` | `List<BackupArchivedProgressRecord>` | `[]` | Preserved progress for previously removed books (auto-restored if re-added). |
| `bookmarks` | `List<BackupBookmarkRecord>` | `[]` | User bookmarks across all books. |
| `highlights` | `List<BackupHighlightRecord>` | `[]` | User text highlights and notes across all books. |
| `readingStatsBuckets` | `List<BackupReadingStatsBucket>` | `[]` | *(v2)* Hourly per-book reading statistics buckets. |
| `bookCompletions` | `List<BackupBookCompletionRecord>` | `[]` | *(v2)* Append-only book completion events (including rereads). |

---

## Record Definitions

### `BackupPreferencesRecord`
| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `isDarkMode` | `Boolean` | `true` | App theme (`true` = Dark, `false` = Light). |
| `viewModeName` | `String` | `"GRID"` | `LibraryViewMode` enum name (`"GRID"`, `"TECHNICAL_LIST"`). |
| `sortFieldName` | `String` | `"TITLE"` | `SortField` enum name (`"TITLE"`, `"AUTHOR"`, `"LAST_READ"`, `"RELEASE_DATE"`, `"SERIES_INDEX"`). |
| `sortOrderName` | `String` | `"ASC"` | `SortOrder` enum name (`"ASC"`, `"DESC"`). |
| `groupBySeries` | `Boolean` | `false` | Whether library groups books by series. |
| `reopenLastBookOnStartup` | `Boolean` | `true` | Reopen last active book on cold launch. |
| `readerSettings` | `ReaderSettings` | `ReaderSettings()` | Full typography, theme, margins, scroll mode, hyphenation, and PDF display settings. |

### `BackupShelfRecord`
| Field | Type | Description |
| :--- | :--- | :--- |
| `name` | `String` | Shelf display name (matched case-insensitively on restore). |
| `createdAt` | `Long` | UTC epoch millis when created. |

### `BackupBookRecord`
| Field | Type | Description |
| :--- | :--- | :--- |
| `fileHash` | `String` | Primary book identifier (SHA-256 content hash). |
| `title` | `String` | Book title (used with `author` for fallback matching). |
| `author` | `String` | Book author. |
| `seriesName` | `String?` | Optional series name. |
| `seriesIndex` | `Double?` | Optional series number (supports decimals like `2.5`). |
| `releaseDate` | `String?` | ISO `YYYY-MM-DD` or `YYYY`. |
| `relativePath` | `String` | Path relative to the user's library directory. |
| `formatName` | `String` | `BookFormat` enum name (`"EPUB"`, `"PDF"`, `"MOBI"`, `"AZW"`, `"AZW3"`, `"TXT"`, `"HTML"`). |
| `progressPercent` | `Float` | Reading progress (`0.0`–`100.0`). |
| `currentChapter` | `Int` | Current chapter index (`0` for PDFs). |
| `currentOffset` | `Int` | Character offset in chapter (or page index for PDFs). |
| `totalLocations` | `Int` | Total pages/locations. |
| `isFinished` | `Boolean` | Whether the book is marked finished (`>= 98.5%`). |
| `addedAt` | `Long` | UTC epoch millis when added to library. |
| `lastReadAt` | `Long?` | UTC epoch millis when last opened/read. |
| `shelfNames` | `List<String>` | Names of custom shelves assigned to this book. |

### `BackupArchivedProgressRecord`
| Field | Type | Description |
| :--- | :--- | :--- |
| `fileHash` | `String` | SHA-256 hash of the removed book. |
| `normalizedTitleAuthor` | `String` | Lowercased, whitespace-collapsed `"title\|author"` key. |
| `title`, `author`, `seriesName`, `seriesIndex` | `String` / `Double?` | Metadata snapshot. |
| `progressPercent`, `currentChapter`, `currentOffset`, `isFinished`, `lastReadAt`, `updatedAt` | — | Saved reading state. |

### `BackupBookmarkRecord`
| Field | Type | Description |
| :--- | :--- | :--- |
| `bookHash` | `String` | SHA-256 hash of the parent book. |
| `bookTitle`, `bookAuthor` | `String` | Fallback matching fields. |
| `chapterIndex` | `Int` | Chapter index (`0` for PDFs). |
| `chapterTitle` | `String?` | Optional chapter title snapshot. |
| `textOffset` | `Int` | Paragraph index or PDF page index. |
| `progressPercent` | `Float` | Progress percentage at bookmark. |
| `snippet` | `String` | Short text excerpt around the bookmark. |
| `note` | `String?` | Optional user note. |
| `createdAt` | `Long` | UTC epoch millis. |

### `BackupHighlightRecord`
| Field | Type | Description |
| :--- | :--- | :--- |
| `bookHash` | `String` | SHA-256 hash of the parent book. |
| `bookTitle`, `bookAuthor` | `String` | Fallback matching fields. |
| `chapterIndex` | `Int` | Chapter index. |
| `startOffset`, `endOffset` | `Int` | Character range `[startOffset, endOffset)` in chapter. |
| `selectedText` | `String` | Highlighted passage text. |
| `note` | `String?` | Optional user note. |
| `colorHex` | `String` | Highlight hex color (default `"#FF4F00"`). |
| `createdAt` | `Long` | UTC epoch millis. |

### `BackupReadingStatsBucket` *(v2)*
| Field | Type | Description |
| :--- | :--- | :--- |
| `dateIso` | `String` | Local calendar date (`YYYY-MM-DD`). |
| `dateEpochDay` | `Long` | `LocalDate.toEpochDay()`. |
| `hourOfDay` | `Int` | Local hour (`0`–`23`). |
| `bookHash` | `String` | SHA-256 hash of the book. |
| `bookTitle`, `bookAuthor` | `String` | Denormalized display metadata. |
| `readingTimeMs` | `Long` | Active foreground reading time in milliseconds. |
| `pagesRead` | `Int` | Qualifying pages read. |
| `wordsRead` | `Int` | Qualifying words read. |
| `wordsHighlighted` | `Int` | Words highlighted during this hour. |
| `updatedAt` | `Long` | UTC epoch millis of last update. |

### `BackupBookCompletionRecord` *(v2)*
| Field | Type | Description |
| :--- | :--- | :--- |
| `bookHash` | `String` | SHA-256 hash of the completed book. |
| `bookTitle`, `bookAuthor` | `String` | Display metadata snapshot. |
| `completedAt` | `Long` | UTC epoch millis of completion. |
| `completedDateIso` | `String` | Local date (`YYYY-MM-DD`). |
| `completedEpochDay` | `Long` | `LocalDate.toEpochDay()`. |
| `completedHour` | `Int` | Local hour (`0`–`23`). |
| `totalReadingTimeMs` | `Long` | Cumulative time spent in book at completion. |
| `source` | `String` | `"AUTO_END"` or `"MANUAL"`. |
| `updatedAt` | `Long` | UTC epoch millis. |

---

## Import Matching & Conflict Resolution

### Book Matching
Books, bookmarks, and highlights are matched against the local library in two steps:
1. Exact SHA-256 `fileHash` match.
2. Fallback to normalized `title|author` (trimmed, lowercased, collapsed whitespace).

Unmatched books from the backup are saved into `archived_progress` so if those files are synced later, their progress is restored automatically.

### `SMART_MERGE` vs `OVERWRITE`

| Data Type | `SMART_MERGE` | `OVERWRITE` |
| :--- | :--- | :--- |
| **Book progress** | Keeps the furthest progress (`backup > local + 0.1%`) or newer `lastReadAt` if `backup > 0%`. | Replaces local progress and `isFinished` with backup values. |
| **Shelves** | Unions backup shelves onto existing local shelf assignments. | Replaces each matched book's shelf assignments with the backup's shelves. |
| **Bookmarks & Highlights** | Deduplicates by `(bookHash, chapterIndex, offset)` / `selectedText` and inserts only missing entries. | Same deduplicated additive insert. |
| **Reading Stats Buckets** | Merges per `(dateIso, hourOfDay, bookHash)` taking `max(local, backup)` for `readingTimeMs`, `pagesRead`, `wordsRead`, and `wordsHighlighted` — overlapping backups never double-count. | Clears local `reading_stats_buckets` and replaces with backup buckets. |
| **Book Completions** | Inserts deduplicated by `(bookHash, completedDateIso)`, preserving all rereads across different dates. | Clears local `book_completion_events` and replaces with backup completions. |
| **App & Reader Settings** | Applied only if `restoreAppSettings = true`. | Applied only if `restoreAppSettings = true`. |

---

## Example Payload

```json
{
  "schemaVersion": 2,
  "appVersion": "0.4.0",
  "exportedAt": 1795615200000,
  "preferences": {
    "isDarkMode": true,
    "viewModeName": "GRID",
    "sortFieldName": "LAST_READ",
    "sortOrderName": "DESC",
    "groupBySeries": false,
    "reopenLastBookOnStartup": true,
    "readerSettings": {
      "themeMode": "DARK",
      "scrollMode": "PAGED",
      "fontSizeSp": 19.0
    }
  },
  "shelves": [
    { "name": "Sci-Fi", "createdAt": 1795000000000 }
  ],
  "books": [
    {
      "fileHash": "e3b0c44298fc1c149afbf4c8996fb924...",
      "title": "Dune",
      "author": "Frank Herbert",
      "seriesName": "Dune",
      "seriesIndex": 1.0,
      "formatName": "EPUB",
      "progressPercent": 99.2,
      "currentChapter": 47,
      "currentOffset": 1204,
      "isFinished": true,
      "lastReadAt": 1795615100000,
      "shelfNames": ["Sci-Fi"]
    }
  ],
  "archivedProgress": [],
  "bookmarks": [],
  "highlights": [],
  "readingStatsBuckets": [
    {
      "dateIso": "2026-11-26",
      "dateEpochDay": 20783,
      "hourOfDay": 14,
      "bookHash": "e3b0c44298fc1c149afbf4c8996fb924...",
      "bookTitle": "Dune",
      "bookAuthor": "Frank Herbert",
      "readingTimeMs": 1800000,
      "pagesRead": 22,
      "wordsRead": 6400,
      "wordsHighlighted": 35,
      "updatedAt": 1795615200000
    }
  ],
  "bookCompletions": [
    {
      "bookHash": "e3b0c44298fc1c149afbf4c8996fb924...",
      "bookTitle": "Dune",
      "bookAuthor": "Frank Herbert",
      "completedAt": 1795615200000,
      "completedDateIso": "2026-11-26",
      "completedEpochDay": 20783,
      "completedHour": 14,
      "totalReadingTimeMs": 36000000,
      "source": "AUTO_END",
      "updatedAt": 1795615200000
    }
  ]
}
```
