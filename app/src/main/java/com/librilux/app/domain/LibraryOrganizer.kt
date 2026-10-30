package com.librilux.app.domain

import com.librilux.app.data.parser.SeriesHeuristics
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.SeriesGroup
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder

/**
 * Pure domain logic for fuzzy series enrichment, filtering, sorting, and grouping books
 * and series in the Library.
 */
object LibraryOrganizer {

    /**
     * Enriches books with title-extracted series metadata and performs library-wide fuzzy
     * series matching so books with variations like:
     * - "Ascension: The Beginning After the End (Book 8)"
     * - "Apotheosis: The Beginning After the End, Book 12"
     * are grouped into the same canonical series ("The Beginning After the End").
     */
    fun enrichBooksWithFuzzySeries(books: List<BookItem>): List<BookItem> {
        if (books.isEmpty()) return books

        // Step 1: Extract series & index from title for any book missing seriesName or seriesIndex
        val step1 = books.map { book ->
            if (!book.seriesName.isNullOrBlank() && book.seriesIndex != null) {
                book
            } else {
                val parsed = SeriesHeuristics.extractFromTitle(book.title)
                val resolvedSeries = book.seriesName?.takeIf { it.isNotBlank() } ?: parsed.seriesName
                val resolvedIndex = book.seriesIndex
                    ?: parsed.seriesIndex
                    ?: if (!resolvedSeries.isNullOrBlank()) SeriesHeuristics.extractBookNumberOnly(book.title) else null

                if (resolvedSeries != book.seriesName || resolvedIndex != book.seriesIndex) {
                    book.copy(seriesName = resolvedSeries, seriesIndex = resolvedIndex)
                } else {
                    book
                }
            }
        }

        // Step 2: Build canonical series clusters using fuzzy key matching
        val canonicalClusters = mutableListOf<MutableList<String>>()
        for (book in step1) {
            val sName = book.seriesName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val matchingCluster = canonicalClusters.firstOrNull { cluster ->
                cluster.any { existing -> SeriesHeuristics.areSeriesNamesFuzzyMatch(existing, sName) }
            }
            if (matchingCluster != null) {
                matchingCluster.add(sName)
            } else {
                canonicalClusters.add(mutableListOf(sName))
            }
        }

        // Choose the best canonical display name for each cluster (preferring one starting with "The " or most frequent)
        val rawToCanonical = mutableMapOf<String, String>()
        val canonicalSeriesList = mutableListOf<String>()
        for (cluster in canonicalClusters) {
            val canonical = cluster
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenByDescending { it.key.startsWith("The ", ignoreCase = true) }
                        .thenBy { it.key.length }
                )
                .first()
                .key
            canonicalSeriesList.add(canonical)
            for (variant in cluster) {
                rawToCanonical[variant] = canonical
            }
        }

        // Step 3: Normalize series names to their cluster canonical name, AND check if any remaining
        // standalone book has a title that contains a known canonical series name!
        return step1.map { book ->
            val currentSeries = book.seriesName?.trim()?.takeIf { it.isNotEmpty() }
            if (currentSeries != null) {
                val canonical = rawToCanonical[currentSeries] ?: currentSeries
                val idx = book.seriesIndex ?: SeriesHeuristics.extractBookNumberOnly(book.title)
                book.copy(seriesName = canonical, seriesIndex = idx)
            } else {
                // Fuzzy scan against known canonical series in the library
                val matchedCanonical = canonicalSeriesList.firstOrNull { knownSeries ->
                    SeriesHeuristics.doesTitleContainSeries(book.title, knownSeries)
                }
                if (matchedCanonical != null) {
                    val idx = book.seriesIndex ?: SeriesHeuristics.extractBookNumberOnly(book.title)
                    book.copy(seriesName = matchedCanonical, seriesIndex = idx)
                } else {
                    book
                }
            }
        }
    }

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
     * Groups books that have a non-empty `seriesName` into [SeriesGroup] items using fuzzy
     * series keys, while returning standalone books alongside them.
     */
    fun buildSeriesGroupsAndStandalones(
        filteredBooks: List<BookItem>,
        sortField: SortField,
        sortOrder: SortOrder
    ): GroupedLibraryContent {
        val (inSeries, standalones) = filteredBooks.partition { !it.seriesName.isNullOrBlank() }

        val groupedMap = inSeries.groupBy { SeriesHeuristics.fuzzySeriesKey(it.seriesName!!) }
        val seriesGroups = groupedMap.values.map { rawGroup ->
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
