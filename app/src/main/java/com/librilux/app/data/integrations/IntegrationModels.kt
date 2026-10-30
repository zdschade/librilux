package com.librilux.app.data.integrations

import com.librilux.app.domain.model.BookFormat
import kotlinx.serialization.Serializable

/**
 * Downloadable book file link inside an OPDS 1.2 or OPDS 2.0 entry.
 */
data class OpdsAcquisitionLink(
    val href: String,
    val mimeType: String,
    val format: BookFormat,
    val label: String = format.badgeLabel
)

/**
 * Navigation catalog link (e.g., "New Books", "Authors", "Series", "Shelves") in an OPDS feed.
 */
data class OpdsNavigationItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val href: String,
    val countHint: Int? = null
)

/**
 * A book/publication entry in an OPDS 1.2 or 2.0 feed.
 */
data class OpdsPublicationItem(
    val id: String,
    val title: String,
    val author: String,
    val summary: String? = null,
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val releaseDate: String? = null,
    val coverUrl: String? = null,
    val acquisitions: List<OpdsAcquisitionLink> = emptyList(),
    val subsectionHref: String? = null
)

/**
 * Parsed result of fetching an OPDS 1.2 (Atom XML) or OPDS 2.0 (JSON) feed page.
 */
data class OpdsFeedPage(
    val title: String,
    val feedUrl: String,
    val navigationItems: List<OpdsNavigationItem> = emptyList(),
    val publications: List<OpdsPublicationItem> = emptyList(),
    val nextPageUrl: String? = null,
    val searchTemplateUrl: String? = null,
    val openSearchDescriptionUrl: String? = null
)

/**
 * Breadcrumb entry for navigating back through nested OPDS catalogs.
 */
data class OpdsBreadcrumb(
    val title: String,
    val url: String
)

/**
 * ShelfMark book request payload and local request history item.
 */
@Serializable
data class ShelfMarkRequestItem(
    val id: String,
    val title: String,
    val author: String,
    val isbnOrId: String = "",
    val preferredFormat: String = "EPUB",
    val notes: String = "",
    val requestedAt: Long = System.currentTimeMillis(),
    val status: String = "Submitted"
)

/**
 * Reading status values mapped across Librilux, StoryGraph, and Goodreads.
 */
@Serializable
enum class TrackerReadingStatus(
    val label: String,
    val goodreadsExclusiveShelf: String,
    val storyGraphReadStatus: String
) {
    TO_READ("To Read", "to-read", "to-read"),
    CURRENTLY_READING("Currently Reading", "currently-reading", "currently-reading"),
    READ("Read", "read", "read");

    companion object {
        fun fromRawStatus(raw: String?): TrackerReadingStatus? {
            val clean = raw?.trim()?.lowercase() ?: return null
            return when {
                clean == "read" || clean == "finished" || clean == "completed" -> READ
                clean.contains("current") || clean == "reading" || clean == "in-progress" -> CURRENTLY_READING
                clean.contains("to-read") || clean.contains("want") || clean == "tbr" || clean == "unread" -> TO_READ
                else -> null
            }
        }
    }
}

/**
 * Stored in `BookEntity.externalIdsJson` to persist StoryGraph/Goodreads ratings, reviews, and IDs.
 */
@Serializable
data class BookTrackerMetadata(
    val readingStatus: String? = null,
    val starRating: Float? = null, // 0.5 .. 5.0
    val reviewText: String? = null,
    val isbn: String? = null,
    val goodreadsBookId: String? = null,
    val storyGraphUid: String? = null,
    val lastSyncedAt: Long? = null
)

/**
 * Summary returned after importing a Goodreads or StoryGraph CSV file.
 */
data class TrackerCsvImportSummary(
    val providerName: String,
    val totalRowsParsed: Int,
    val matchedBooksUpdated: Int,
    val archivedBooksSaved: Int,
    val shelvesCreated: Int
)

