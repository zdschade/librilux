package com.librilux.app.domain

import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.SeriesGroup
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder

/**
 * Pure domain logic for filtering, sorting, and grouping books and series in the Library.
 */
object LibraryOrganizer {

    /**
     * Filters books by search query and active shelf ID (`null` = All Books).
     */
    fun filterBooks(
        books: List<BookItem>,
        selectedShelfId: Long?,
        searchQuery: String
    ): List<BookItem> {
        val trimmedQuery = searchQuery.trim().lowercase()
        return books.filter { book ->
            val matchesShelf = selectedShelfId == null || book.shelves.any { it.id == selectedShelfId }
            if (!matchesShelf) return@filter false

            if (trimmedQuery.isEmpty()) return@filter true

            book.title.lowercase().contains(trimmedQuery) ||
                book.author.lowercase().contains(trimmedQuery) ||
                (book.seriesName?.lowercase()?.contains(trimmedQuery) == true) ||
                book.format.badgeLabel.lowercase().contains(trimmedQuery)
        }
    }

    /**
     * Sorts a list of [BookItem]s according to [sortField] and [sortOrder].
     */
    fun sortBooks(
        books: List<BookItem>,
        sortField: SortField,
        sortOrder: SortOrder
    ): List<BookItem> {
        val comparator: Comparator<BookItem> = when (sortField) {
            SortField.TITLE -> compareBy<BookItem> { normalizeSortTitle(it.title) }
                .thenBy { it.seriesIndex ?: Double.MAX_VALUE }
            SortField.AUTHOR -> compareBy<BookItem> { it.author.lowercase() }
                .thenBy { it.seriesName?.lowercase() ?: "" }
                .thenBy { it.seriesIndex ?: Double.MAX_VALUE }
                .thenBy { normalizeSortTitle(it.title) }
            SortField.LAST_READ -> compareBy<BookItem> { it.lastReadAt ?: 0L }
                .thenBy { it.addedAt }
                .thenBy { normalizeSortTitle(it.title) }
            SortField.RELEASE_DATE -> compareBy<BookItem> { it.releaseDate ?: "" }
                .thenBy { it.seriesIndex ?: Double.MAX_VALUE }
                .thenBy { normalizeSortTitle(it.title) }
            SortField.SERIES_INDEX -> compareBy<BookItem> { it.seriesIndex ?: Double.MAX_VALUE }
                .thenBy { it.releaseDate ?: "" }
                .thenBy { normalizeSortTitle(it.title) }
        }

        return if (sortOrder == SortOrder.ASC) {
            books.sortedWith(comparator)
        } else {
            books.sortedWith(comparator.reversed())
        }
    }

    /**
     * Groups books that have a non-empty `seriesName` into [SeriesGroup] items, while returning
     * standalone books alongside them. Also sorts the [SeriesGroup] list according to [sortField]
     * and [sortOrder].
     */
    fun buildSeriesGroupsAndStandalones(
        filteredBooks: List<BookItem>,
        sortField: SortField,
        sortOrder: SortOrder
    ): GroupedLibraryContent {
        val (inSeries, standalones) = filteredBooks.partition { !it.seriesName.isNullOrBlank() }

        val groupedMap = inSeries.groupBy { it.seriesName!!.trim().lowercase() }
        val seriesGroups = groupedMap.values.map { rawGroup ->
            // Default internal book order inside a series card is Series Index ASC
            val orderedBooks = sortBooks(rawGroup, SortField.SERIES_INDEX, SortOrder.ASC)
            val canonicalSeriesName = orderedBooks.first().seriesName!!.trim()
            val primaryAuthor = orderedBooks
                .groupingBy { it.author }
                .eachCount()
                .maxByOrNull { it.value }?.key ?: orderedBooks.first().author

            val coverBook = orderedBooks.firstOrNull { !it.coverUri.isNullOrBlank() } ?: orderedBooks.first()
            val completedCount = orderedBooks.count { it.isFinished || it.progressPercent >= 99.5f }
            val avgProgress = if (orderedBooks.isNotEmpty()) {
                orderedBooks.map { it.progressPercent }.average().toFloat()
            } else 0f
            val maxLastRead = orderedBooks.mapNotNull { it.lastReadAt }.maxOrNull()
            val earliestRelease = orderedBooks.mapNotNull { it.releaseDate?.takeIf { d -> d.isNotBlank() } }.minOrNull()

            SeriesGroup(
                seriesName = canonicalSeriesName,
                books = orderedBooks,
                primaryAuthor = primaryAuthor,
                coverUri = coverBook.coverUri,
                completedCount = completedCount,
                averageProgressPercent = avgProgress,
                lastReadAt = maxLastRead,
                earliestReleaseDate = earliestRelease
            )
        }

        val groupComparator: Comparator<SeriesGroup> = when (sortField) {
            SortField.TITLE, SortField.SERIES_INDEX -> compareBy { normalizeSortTitle(it.seriesName) }
            SortField.AUTHOR -> compareBy<SeriesGroup> { it.primaryAuthor.lowercase() }
                .thenBy { normalizeSortTitle(it.seriesName) }
            SortField.LAST_READ -> compareBy<SeriesGroup> { it.lastReadAt ?: 0L }
                .thenBy { normalizeSortTitle(it.seriesName) }
            SortField.RELEASE_DATE -> compareBy<SeriesGroup> { it.earliestReleaseDate ?: "" }
                .thenBy { normalizeSortTitle(it.seriesName) }
        }

        val sortedGroups = if (sortOrder == SortOrder.ASC) {
            seriesGroups.sortedWith(groupComparator)
        } else {
            seriesGroups.sortedWith(groupComparator.reversed())
        }

        val sortedStandalones = sortBooks(standalones, sortField, sortOrder)

        return GroupedLibraryContent(
            seriesGroups = sortedGroups,
            standaloneBooks = sortedStandalones
        )
    }

    /**
     * Strips leading articles ("The ", "A ", "An ") for natural alphabetical title sorting.
     */
    internal fun normalizeSortTitle(title: String): String {
        val lower = title.trim().lowercase()
        return when {
            lower.startsWith("the ") && lower.length > 4 -> lower.substring(4).trim()
            lower.startsWith("an ") && lower.length > 3 -> lower.substring(3).trim()
            lower.startsWith("a ") && lower.length > 2 -> lower.substring(2).trim()
            else -> lower
        }
    }

    data class GroupedLibraryContent(
        val seriesGroups: List<SeriesGroup>,
        val standaloneBooks: List<BookItem>
    )
}

