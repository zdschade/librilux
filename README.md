# LIBRILUX // Android eReader

A fast, lightweight, native Android eReader written in Kotlin and Jetpack Compose with an industrial design language inspired by **Nothing** and **Teenage Engineering**.

## Core Architectural Principles
- **Zero App-Private Book Storage**: Books are never stored in internal app-private storage (`filesDir`/`cacheDir`). You designate a **Book Storage Directory** on your device where you can drop books to sync directly, and where imported/OPDS books are automatically organized into `<LibraryRoot>/<Author>/<Title>/` with `cover.jpg` saved alongside them.
- **Minimal Dependencies & Native Parsers**: Zero bloated third-party reader SDKs. Uses lightweight native parsers for `EPUB`, `MOBI`, `AZW`, `AZW3` (KF8), `PDF`, `TXT`, and `HTML`.
- **Strict Network Boundary**: Network is used strictly for Stage 4 integrations (OPDS, ShelfMark, StoryGraph, Goodreads).

## Staged Build Status
1. **Stage 1: Library (Completed)**
   - Industrial UI in Dark Mode (default) and Warm Paper Light Mode
   - Designated Library Folder selection & recursive folder sync
   - Copy-import external book files from device into `<LibraryRoot>/<Author>/<Title>/`
   - Native metadata & cover extraction (`EPUB`, `MOBI`, `AZW`, `AZW3`, `PDF`, `TXT`, `HTML`)
   - Sort by `Title`, `Author`, `Last Read`, `Release Date` (ASC / DESC)
   - `Group by Series` mode with Series drill-down and intra-series sorting (`Series Order`, `Release Date`, `Title`, `Last Read`)
   - Many-to-many Custom Shelves for books and entire series
   - Full Book Spec & Metadata Editor (Title, Author, Series Name, Series `#`, Release Date, Shelves, Progress)
   - Remove Book dialog with toggles to remove from database only vs. delete file from storage, and keep reading progress/annotations
2. **Stage 2: Reader (Next Stage)**
3. **Stage 3: Settings & Data Backup**
4. **Stage 4: Integrations (OPDS, ShelfMark, StoryGraph, Goodreads)**

See [AGENTS.md](AGENTS.md) for detailed technical documentation and handover notes for future models/agents.

