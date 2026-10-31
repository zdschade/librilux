package com.librilux.app.ui.library

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
                    text = "•••",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary
                )
            }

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
                    text = "$pct%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pct > 0) colors.accentOrange else colors.inkMuted
                )
            }
        }

        IndustrialProgressBar(progressPercent = book.progressPercent)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (!book.formattedSeriesLabel.isNullOrBlank()) {
                Text(
                    text = book.formattedSeriesLabel!!,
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
                text = book.author,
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
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .combinedClickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .background(colors.surfaceElevated)
        ) {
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
                seriesBadge = "${series.books.size} Books",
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
                TechnicalBadge(text = "${series.books.size} Books")
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(colors.background.copy(alpha = 0.9f), RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${series.completedCount}/${series.books.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (series.completedCount > 0) colors.accentOrange else colors.inkMuted
                )
            }
        }

        IndustrialProgressBar(progressPercent = series.averageProgressPercent)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 18.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = series.seriesName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = series.primaryAuthor,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            SeriesStackIcon(
                tint = colors.inkMuted,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(14.dp)
            )
        }
    }
}

/**
 * Dense tabular row for `TECHNICAL_LIST` view mode.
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
                            text = book.releaseDate.take(4),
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
                        text = book.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (book.shelves.isNotEmpty()) {
                        Text(
                            text = book.shelves.joinToString(", ") { it.name },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentOrange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val pct = book.progressPercent.roundToInt()
                Text(
                    text = "$pct%",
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
                        text = "•••",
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
            .border(1.dp, colors.gridLine)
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
                    TechnicalBadge(text = "${series.books.size} Books")
                    if (!series.earliestReleaseDate.isNullOrBlank()) {
                        Text(
                            text = series.earliestReleaseDate.take(4),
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
                    text = series.primaryAuthor,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${series.completedCount}/${series.books.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (series.completedCount > 0) colors.accentOrange else colors.inkMuted
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    SeriesStackIcon(
                        tint = colors.inkMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Open →",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary
                    )
                }
            }
        }

        IndustrialProgressBar(progressPercent = series.averageProgressPercent, height = 3.dp)
    }
}

/**
 * Small stacked-volumes icon drawn in the bottom-right of series cards.
 */
@Composable
fun SeriesStackIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokePx = 1.25.dp.toPx()
        val w = size.width
        val h = size.height
        val offset = 3.dp.toPx()
        val rectW = (w - offset).coerceAtLeast(2f)
        val rectH = (h - offset).coerceAtLeast(2f)

        // Back layer (top-right offset)
        drawLine(
            color = tint.copy(alpha = 0.7f),
            start = Offset(offset, 0f),
            end = Offset(w, 0f),
            strokeWidth = strokePx
        )
        drawLine(
            color = tint.copy(alpha = 0.7f),
            start = Offset(w, 0f),
            end = Offset(w, rectH),
            strokeWidth = strokePx
        )

        // Front card (bottom-left)
        drawRect(
            color = tint,
            topLeft = Offset(0f, offset),
            size = Size(rectW, rectH),
            style = Stroke(width = strokePx)
        )
    }
}
