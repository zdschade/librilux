package com.librilux.app.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.SeriesGroup
import com.librilux.app.ui.theme.BookCoverThumbnail
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.TechnicalBadge
import kotlin.math.roundToInt

/**
 * Grid card for an individual [BookItem] with exposed 1dp structural hairline border,
 * format/series badges, and reading progress bar.
 * Tap to open in Reader; Long-press or tap `[•••]` to inspect/edit metadata or remove.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IndustrialBookGridCard(
    book: BookItem,
    onOpenReader: (BookItem) -> Unit,
    onOpenDetails: (BookItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .combinedClickable(
                onClick = { onOpenReader(book) },
                onLongClick = { onOpenDetails(book) }
            )
    ) {
        // Cover Container with Overlay Technical Badges
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
        ) {
            BookCoverThumbnail(
                coverUri = book.coverUri,
                title = book.title,
                author = book.author,
                format = book.format,
                seriesBadge = book.formattedSeriesLabel,
                modifier = Modifier.matchParentSize()
            )

            // Top-left format + DRM badge
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TechnicalBadge(text = book.format.badgeLabel)
                if (book.isDrmProtected) {
                    TechnicalBadge(text = "DRM", alert = true)
                }
            }

            // Top-right details / edit trigger button
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(colors.background.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .combinedClickable(
                        onClick = { onOpenDetails(book) }
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "SPEC",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary
                )
            }

            // Bottom-right progress percentage pill
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .background(colors.background.copy(alpha = 0.88f), RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                val pct = book.progressPercent.roundToInt()
                Text(
                    text = if (book.isFinished || pct >= 100) "DONE" else "$pct%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pct > 0) colors.accentOrange else colors.inkMuted
                )
            }
        }

        // Thin industrial reading progress bar directly below cover
        IndustrialProgressBar(progressPercent = book.progressPercent)

        // Metadata Footer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (!book.formattedSeriesLabel.isNullOrBlank()) {
                Text(
                    text = book.formattedSeriesLabel!!.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = book.title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = book.author.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (book.shelves.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    book.shelves.take(2).forEach { shelf ->
                        TechnicalBadge(text = shelf.name.take(10))
                    }
                    if (book.shelves.size > 2) {
                        TechnicalBadge(text = "+${book.shelves.size - 2}")
                    }
                }
            }
        }
    }
}

/**
 * Grid card representing a collapsed [SeriesGroup] when "Group by Series" is active.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IndustrialSeriesGridCard(
    series: SeriesGroup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val representativeBook = series.books.first()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.accentOrange.copy(alpha = 0.7f), RoundedCornerShape(2.dp))
            .combinedClickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .background(colors.surfaceElevated)
        ) {
            // Layered stack effect in background
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(top = 6.dp, start = 6.dp)
                    .border(1.dp, colors.gridLine)
            )

            BookCoverThumbnail(
                coverUri = series.coverUri,
                title = series.seriesName,
                author = series.primaryAuthor,
                format = representativeBook.format,
                seriesBadge = "SERIES // ${series.books.size} VOLS",
                modifier = Modifier
                    .matchParentSize()
                    .padding(end = 4.dp, bottom = 4.dp)
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TechnicalBadge(text = "SERIES • ${series.books.size}", accent = true)
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(colors.background.copy(alpha = 0.9f), RoundedCornerShape(2.dp))
                    .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${series.completedCount}/${series.books.size} READ",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange
                )
            }
        }

        IndustrialProgressBar(progressPercent = series.averageProgressPercent)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = "SERIES COLLECTION",
                style = MaterialTheme.typography.labelSmall,
                color = colors.accentOrange
            )
            Text(
                text = series.seriesName,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.inkPrimary,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = series.primaryAuthor.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Dense Teenage Engineering style tabular row for `TECHNICAL_LIST` view mode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TechnicalBookTableRow(
    book: BookItem,
    onOpenReader: (BookItem) -> Unit,
    onOpenDetails: (BookItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.gridLine)
            .combinedClickable(
                onClick = { onOpenReader(book) },
                onLongClick = { onOpenDetails(book) }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Compact Thumbnail
            BookCoverThumbnail(
                coverUri = book.coverUri,
                title = book.title,
                author = book.author,
                format = book.format,
                seriesBadge = null,
                modifier = Modifier
                    .width(42.dp)
                    .height(60.dp)
            )

            // Main Technical Column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TechnicalBadge(text = book.format.badgeLabel)
                    if (!book.formattedSeriesLabel.isNullOrBlank()) {
                        TechnicalBadge(text = book.formattedSeriesLabel!!, accent = true)
                    }
                    if (!book.releaseDate.isNullOrBlank()) {
                        Text(
                            text = "[${book.releaseDate.take(4)}]",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted
                        )
                    }
                }

                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = book.author.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (book.shelves.isNotEmpty()) {
                        Text(
                            text = "// " + book.shelves.joinToString(", ") { it.name.uppercase() },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentOrange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Right Status & SPEC Action Column
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val pct = book.progressPercent.roundToInt()
                Text(
                    text = "${pct.toString().padStart(3, ' ')}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (pct > 0) colors.accentOrange else colors.inkMuted
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .combinedClickable(onClick = { onOpenDetails(book) })
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "SPEC",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary
                    )
                }
            }
        }

        IndustrialProgressBar(progressPercent = book.progressPercent, height = 2.dp)
    }
}

/**
 * Dense tabular row for a [SeriesGroup] in `TECHNICAL_LIST` view mode.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TechnicalSeriesTableRow(
    series: SeriesGroup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val firstBook = series.books.first()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.accentOrange.copy(alpha = 0.65f))
            .combinedClickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BookCoverThumbnail(
                coverUri = series.coverUri,
                title = series.seriesName,
                author = series.primaryAuthor,
                format = firstBook.format,
                seriesBadge = null,
                modifier = Modifier
                    .width(42.dp)
                    .height(60.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TechnicalBadge(text = "SERIES // ${series.books.size} VOLS", accent = true)
                    if (!series.earliestReleaseDate.isNullOrBlank()) {
                        Text(
                            text = "[${series.earliestReleaseDate.take(4)}]",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted
                        )
                    }
                }

                Text(
                    text = series.seriesName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = series.primaryAuthor.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${series.completedCount}/${series.books.size} READ",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentOrange
                )
                Text(
                    text = "OPEN →",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary
                )
            }
        }

        IndustrialProgressBar(progressPercent = series.averageProgressPercent, height = 3.dp)
    }
}

