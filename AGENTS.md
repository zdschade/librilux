# AGENTS.md — Librilux Developer & Agent Handover Guide

This document contains essential architectural rules, design conventions, storage invariants, and stage progress notes for AI coding agents and developers working on **Librilux**.

---

## 1. Project Overview & Philosophy

- **App Name**: Librilux (`com.librilux.app`)
- **Platform**: Native Android (`minSdk = 26`, `targetSdk = 35`), written 100% in Kotlin with Jetpack Compose.
- **Core Tenets**:
  1. **Lightweight & Fast**: Minimal external dependencies. Do NOT add bloated third-party reader SDKs, heavy image loaders (Coil/Glide), or heavy networking stacks (Retrofit/OkHttp). Use Android's native primitives (`ZipFile`, `XmlPullParser`, `PdfRenderer`, `BitmapFactory` with in-memory `LruCache`, `HttpURLConnection`, `DocumentFile`).
  2. **Strict Network Boundary**: Network access is **ONLY** used for Stage 4 integrations (OPDS, ShelfMark, StoryGraph, Goodreads). The core reader, library, and backup systems operate completely offline.
  3. **Zero App-Private Book Storage**: Books must **NEVER** be stored in internal app-private storage (`context.filesDir` or `context.cacheDir`).
     - The user selects a **Book Storage Directory** on their device via Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`).
     - Users can drop books directly into that directory (in any folder hierarchy) and sync to Librilux.
     - Books imported via file picker or downloaded from OPDS are copied into `<LibraryRoot>/<Author>/<Title>/<Filename>` inside that designated directory.
     - Extracted cover images are saved inside `<LibraryRoot>/.covers/<fileHash>.jpg` (uniquely keyed per book so multiple books in the same folder never overwrite or share `cover.jpg`).

---

## 2. Industrial Design System (Nothing / Teenage Engineering Reference)

All UI screens and components (`com.librilux.app.ui.theme`) adhere to a minimal, technical, high-contrast industrial aesthetic:

- **Default Theme**: Dark Mode (`#0A0A0A` pitch black background, `#141414` carbon surface, `#262626` `1dp` exposed structural hairline grid borders, `#F4F2EE` warm off-white text, `#8E8E93` technical muted gray).
- **Light Mode**: Warm Paper (`#F4F2EE` background, `#EAE6DF` anodized surface, `#D0CCC4` `1dp` structural borders, `#111111` ink text, `#66645E` muted labels).
- **Industrial Accents**:
  - **International Orange (`#FF4F00`)**: Primary interactive accent, active toggles, reading progress indicators, active shelf pills.
  - **Signal Red (`#D71921`)**: Dot-matrix status indicators, destructive actions, and alerts.
- **Typography & Copy**:
  - Keep the industrial visual aesthetic (sharp `1dp` hairline borders, high-contrast monochrome + International Orange, monospace badges), but **DO NOT use sci-fi/technical flavor text** (no `SYS // E-READER.01`, `VOLS`, `SPEC`, etc.). Keep all text simple, clean, and direct.
  - Top bar buttons remain compact: `FIND`, `DRK`/`LGT`, `+ IMPORT`, `CFG`.
  - Sorting and display options live in a compact dropdown right next to the `ALL` and `+ SHELVES` row.
- **Logo Asset & Brand Frame**:
  - Vector logo source is preserved in `artwork/librilux.svg` and rendered natively via `ic_librilux_logo.xml` and `ic_launcher_foreground.xml`.
  - Top bar includes a dedicated industrial brand frame (`LogoPlaceholder`) featuring the vector logo mark inside a 28x28dp bordered frame alongside the `LIBRILUX` wordmark and signal accent.

---

## 3. Staged Roadmap & Current Status

| Stage | Scope | Status |
| :--- | :--- | :--- |
| **Stage 1: Library** | Storage engine (SAF folder sync & Calibre-style import), native metadata/cover parsers (`EPUB`, `MOBI`, `AZW`/`AZW3`, `PDF`, `TXT`, `HTML`), Room DB schema (including Stage 2-4 groundwork), Industrial Library UI (Grid & Technical List views, Sort, Group by Series, Series drill-down with sorting, Custom Shelves, Metadata Editor, Remove Book dialog with DB-only vs. File delete + keep-progress toggles). | **COMPLETED** |
| **Stage 2: Reader** | Dark/Light reader (Dark default), reflowable paged & infinite scroll engine (`EPUB`, `MOBI`, `AZW`/`AZW3`, `TXT`, `HTML`) with exact `TextMeasurer` full-height dynamic pagination + native `PdfRenderer` viewer (`PDF`), in-reader typography HUD (font, size, spacing, side/top/bottom margins submenu, alignment, hyphenation, first-line paragraph indent, hide status & nav bars), chapters/TOC, bookmarks, cross-page highlights & deletion, in-text search with query highlighting, `%` completed, reopen last open book on startup, cached recent book & library snapshots, and **Seamless Series Reading** (prompt to open next book in series on completion). | **COMPLETED** |
| **Stage 3: Settings & Backup** | Whole-app settings screen (`SettingsScreen` & `SettingsViewModel` — including **"Reopen last read book on startup"** toggle, library storage/display defaults, reader defaults, and OPDS/ShelfMark/Tracker configuration), `.librilux.json` reading data export & import (`BackupManager` matching books by SHA-256 `fileHash` with fallback to normalized `title + author`, plus Smart Merge vs. Overwrite modes), and scheduled automatic backups (`BackupScheduler` & `ScheduledBackupJobService`) to a user directory with retention pruning. | **COMPLETED** |
| **Stage 4: Integrations** | General OPDS 1.2/2.0 client (`OpdsClient`, tested for Calibre-Web, OpenSearch, HTTP Basic Auth, in-memory cover cache, streaming downloads into `<LibraryRoot>/<Author>/<Title>/`), ShelfMark book request integration (`ShelfMarkAndTrackersManager`), StoryGraph & Goodreads CSV import/export + per-book status & star-rating sync (`OpdsAndIntegrationsScreen` & `IntegrationsViewModel`). | **COMPLETED** |

---

## 4. Package Structure (`app/src/main/java/com/librilux/app`)

- `LibriluxApplication.kt`, `MainActivity.kt` — Application entry point (checks overdue scheduled backups) and single-activity navigation between `Library`, `Reader`, `Statistics`, `Settings`, and `OpdsCatalog`.
- `data/local/`
  - `LibriluxDatabase.kt` — Room database (`librilux.db`, schema version 2).
  - `entity/` — `Entities.kt` (`BookEntity`, `ShelfEntity`, `BookShelfCrossRef`, `BookmarkEntity`, `HighlightEntity`, `ArchivedProgressEntity`, `IgnoredFileEntity`), `ReadingStatsBucketEntity.kt`, `BookCompletionEntity.kt`.
  - `dao/` — `BookDao.kt`, `ShelfDao.kt`, `ReaderDataDao.kt`, `ReadingStatsDao.kt`.
  - `AppPreferences.kt` — Lightweight `SharedPreferences` wrapper with `StateFlow` emissions for library directory URI, theme mode, view mode, sort options, reader settings, and integration configs.
- `data/parser/`
  - `BookMetadataParser.kt` & `SeriesHeuristics.kt` — Unified dispatcher and heuristics for title, author, series name/index, release date, cover bytes, and format.
  - `BookContentParser.kt` — Chapter/TOC/text extractor for reflowable formats (`EPUB`, `MOBI`, `AZW`/`AZW3`, `TXT`, `HTML`).
  - `EpubMetadataParser.kt`, `MobiAzwMetadataParser.kt`, `PdfMetadataParser.kt`, `TextHtmlMetadataParser.kt` — Format-specific parsers.
- `data/storage/`
  - `LibraryStorageManager.kt` — Handles recursive SAF directory scanning, SHA-256 hashing, copying imported files into `<LibraryRoot>/<Author>/<Title>/`, saving `.covers/<fileHash>.jpg`, and deleting files when requested.
  - `CoverBitmapCache.kt`, `EpubImageCache.kt`, `RecentBookCache.kt` — In-memory caches and recent book preloading.
- `domain/`
  - `LibraryOrganizer.kt`, `ReaderPaginator.kt` — Library filtering/sorting/grouping and `TextMeasurer`-based pagination.
  - `model/` — `Models.kt`, `ReaderModels.kt`.
  - `stats/` — `ReadingSessionTracker.kt`, `ReadingStatsModels.kt`.
- `ui/theme/`
  - `Color.kt`, `Type.kt`, `Theme.kt`, `IndustrialComponents.kt` — Reusable Teenage Engineering / Nothing style UI primitives.
- `ui/library/`
  - `LibraryViewModel.kt`, `LibraryScreen.kt`, `LibraryCardsAndRows.kt`, `LibraryDialogsAndSheets.kt` — Library grid/list views, series drill-down, shelf management, metadata editor, and remove confirmation modal.
- `ui/reader/`
  - `ReaderViewModel.kt`, `ReaderScreen.kt`, `ReaderOverlaysAndModals.kt`, `PdfReaderView.kt` — Reflowable & PDF reading viewports, typography HUD, TOC/Bookmarks/Highlights/Search modals, and Seamless Series Reading.
- `ui/stats/`
  - `StatisticsViewModel.kt`, `StatisticsScreen.kt`, `StatsCharts.kt` — Reading statistics dashboard, calendar/contribution heatmaps, and streaks.
- `data/backup/` & `ui/settings/`
  - `BackupModels.kt`, `BackupManager.kt`, `BackupScheduler.kt` — `.librilux.json` export/import (Smart Merge & Overwrite) and `JobScheduler` background automatic backups.
  - `SettingsViewModel.kt`, `SettingsScreen.kt` — Whole-app settings screen covering Startup & Appearance, Library Storage & Display, Backup & Restore, Reader Defaults, and Integrations configuration.
- `data/integrations/` & `ui/integrations/`
  - `IntegrationModels.kt` — Data models for OPDS 1.2/2.0 feeds, ShelfMark book requests, and StoryGraph/Goodreads tracker sync.
  - `OpdsClient.kt` — Native `HttpURLConnection` + `XmlPullParser` / `kotlinx.serialization.json` OPDS 1.2 & 2.0 client with HTTP Basic Auth, Calibre-Web `/opds` discovery, OpenSearch, and RAM-only cover caching.
  - `ShelfMarkAndTrackersManager.kt` — ShelfMark book request submission + history and RFC-4180 Goodreads/StoryGraph CSV import & export.
  - `IntegrationsViewModel.kt`, `OpdsAndIntegrationsScreen.kt` — 3-tab industrial UI for OPDS Catalog browsing/downloading, ShelfMark book requests, and StoryGraph/Goodreads CSV sync & ratings.

