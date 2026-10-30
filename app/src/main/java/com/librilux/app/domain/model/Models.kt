package com.librilux.app.domain.model

import kotlinx.serialization.Serializable

/**
 * Supported ebook formats in Librilux.
 * Covers core formats (EPUB, MOBI, TXT, HTML, PDF) and Kindle formats (AZW, AZW3/KF8).
 */
@Serializable
enum class BookFormat(val extension: String, val badgeLabel: String, val mimeTypes: List<String>) {
    EPUB("epub", "EPUB", listOf("application/epub+zip")),
    MOBI("mobi", "MOBI", listOf("application/x-mobipocket-ebook", "application/octet-stream")),
    AZW("azw", "AZW", listOf("application/vnd.amazon.ebook", "application/octet-stream")),
    AZW3("azw3", "AZW3", listOf("application/x-mobi8-ebook", "application/octet-stream")),
    PDF("pdf", "PDF", listOf("application/pdf")),
    TXT("txt", "TXT", listOf("text/plain")),
    HTML("html", "HTML", listOf("text/html", "application/xhtml+xml"));

    companion object {
        fun fromFileName(fileName: String): BookFormat? {
            val lower = fileName.lowercase().trim()
            return when {
                lower.endsWith(".epub") -> EPUB
                lower.endsWith(".mobi") || lower.endsWith(".prc") -> MOBI
                lower.endsWith(".azw3") || lower.endsWith(".kf8") -> AZW3
                lower.endsWith(".azw") -> AZW
                lower.endsWith(".pdf") -> PDF
                lower.endsWith(".txt") || lower.endsWith(".text") -> TXT
                lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xhtml") -> HTML
                else -> null
            }
        }
    }
}

/**
 * Sorting options for the Library and Series views.
 */
enum class SortField(val label: String, val shortCode: String) {
    TITLE("Title", "TTL"),
    AUTHOR("Author", "AUT"),
    LAST_READ("Last Read", "LRD"),
    RELEASE_DATE("Release Date", "REL"),
    SERIES_INDEX("Series Order", "ORD")
}

enum class SortOrder(val symbol: String) {
    ASC("↑"),
    DESC("↓");

    fun toggle(): SortOrder = if (this == ASC) DESC else ASC
}

/**
 * Display style for the Library page.
 */
enum class LibraryViewMode(val label: String) {
    GRID("GRID"),
    TECHNICAL_LIST("LIST")
}

/**
 * Represents a custom user-defined Shelf for grouping books and series.
 */
@Serializable
data class Shelf(
    val id: Long,
    val name: String,
    val bookCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Core domain representation of a book in the Librilux library.
 */
@Serializable
data class BookItem(
    val id: Long,
    val title: String,
    val author: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val releaseDate: String?, // ISO YYYY-MM-DD or YYYY
    val addedAt: Long,
    val lastReadAt: Long?,
    val fileUri: String,
    val relativePath: String,
    val fileHash: String,
    val fileSize: Long,
    val format: BookFormat,
    val coverUri: String?,
    val progressPercent: Float, // 0f..100f
    val currentChapter: Int,
    val currentOffset: Int,
    val totalLocations: Int,
    val isFinished: Boolean,
    val isDrmProtected: Boolean = false,
    val shelves: List<Shelf> = emptyList()
) {
    /**
     * Formatted series badge string, e.g. "DUNE #1" or "FOUNDATION #2.5"
     */
    val formattedSeriesLabel: String?
        get() {
            val s = seriesName?.takeIf { it.isNotBlank() } ?: return null
            val idx = seriesIndex?.let {
                if (it % 1.0 == 0.0) "#${it.toInt()}" else "#$it"
            } ?: ""
            return if (idx.isNotEmpty()) "$s $idx" else s
        }

    val formattedSeriesIndexOnly: String?
        get() = seriesIndex?.let {
            if (it % 1.0 == 0.0) "#${it.toInt()}" else "#$it"
        }
}

/**
 * Represents a grouped Series in the Library when "Group by Series" is enabled.
 */
data class SeriesGroup(
    val seriesName: String,
    val books: List<BookItem>,
    val primaryAuthor: String,
    val coverUri: String?,
    val completedCount: Int,
    val averageProgressPercent: Float,
    val lastReadAt: Long?,
    val earliestReleaseDate: String?
)

/**
 * Options selected when removing a book from the Library.
 */
data class RemoveBookOptions(
    val deleteFileFromStorage: Boolean = false,
    val keepReadingProgressAndNotes: Boolean = true
)

/**
 * Metadata extracted from a book file by native parsers before database insertion.
 */
data class ExtractedBookMetadata(
    val title: String,
    val author: String,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val releaseDate: String? = null,
    val description: String? = null,
    val coverBytes: ByteArray? = null,
    val totalLocations: Int = 0,
    val isDrmProtected: Boolean = false
)

