package com.librilux.app.ui.placeholders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.librilux.app.domain.model.BookItem
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialProgressBar
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.TechnicalBadge
import kotlin.math.roundToInt

/**
 * Stage 2 Placeholder: Reader Screen.
 * Allows testing book launch from the Library and updating reading progress so "Sort by Last Read"
 * and reading completion states can be verified during Stage 1 testing.
 */
@Composable
fun ReaderStagePlaceholderScreen(
    book: BookItem,
    onUpdateProgress: (Float) -> Unit,
    onBackToLibrary: () -> Unit
) {
    val colors = LibriluxTheme.colors
    BackHandler(onBack = onBackToLibrary)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IndustrialButton(text = "← LIBRARY", onClick = onBackToLibrary)
            TechnicalBadge(text = "STAGE 2 // READER PREVIEW", accent = true)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TechnicalBadge(text = book.format.badgeLabel, accent = true)
                if (!book.formattedSeriesLabel.isNullOrBlank()) {
                    TechnicalBadge(text = book.formattedSeriesLabel!!)
                }
            }

            Text(
                text = book.title,
                style = MaterialTheme.typography.headlineLarge,
                color = colors.inkPrimary
            )
            Text(
                text = "BY ${book.author.uppercase()}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkMuted
            )

            DotMatrixDivider(accentEvery = 6)

            Text(
                text = "STAGE 2 (READER) GROUNDWORK READY",
                style = MaterialTheme.typography.labelLarge,
                color = colors.accentOrange
            )
            Text(
                text = "Full reflowable & PDF rendering, font/size/spacing controls, paged vs. infinite scroll, chapters, bookmarks, text search, highlighting, and seamless next-in-series prompts will be implemented in Stage 2.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "TEST PROGRESS SIMULATION (CURRENT: ${book.progressPercent.roundToInt()}%)",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted
            )
            IndustrialProgressBar(progressPercent = book.progressPercent, height = 6.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IndustrialButton(
                    text = "SET 25%",
                    onClick = { onUpdateProgress(25f) },
                    modifier = Modifier.weight(1f)
                )
                IndustrialButton(
                    text = "SET 50%",
                    onClick = { onUpdateProgress(50f) },
                    modifier = Modifier.weight(1f)
                )
                IndustrialButton(
                    text = "MARK 100%",
                    onClick = { onUpdateProgress(100f) },
                    isPrimary = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Stage 3 Placeholder: Whole-App Settings & Data Backup Screen.
 */
@Composable
fun SettingsStagePlaceholderScreen(
    libraryTreeUri: String?,
    isDarkMode: Boolean,
    onToggleDarkMode: () -> Unit,
    onBackToLibrary: () -> Unit
) {
    val colors = LibriluxTheme.colors
    BackHandler(onBack = onBackToLibrary)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IndustrialButton(text = "← LIBRARY", onClick = onBackToLibrary)
            TechnicalBadge(text = "STAGE 3 // SETTINGS & BACKUP", accent = true)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "SYSTEM CONFIGURATION",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            DotMatrixDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "DISPLAY THEME",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = if (isDarkMode) "DARK MODE (PITCH BLACK #0A0A0A)" else "LIGHT MODE (WARM PAPER #F4F2EE)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
                IndustrialButton(
                    text = if (isDarkMode) "SWITCH TO LIGHT" else "SWITCH TO DARK",
                    onClick = onToggleDarkMode
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "LIBRARY STORAGE DIRECTORY",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary
                )
                Text(
                    text = libraryTreeUri ?: "Not configured",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }

            DotMatrixDivider()

            Text(
                text = "PLANNED FOR STAGE 3 & STAGE 4:",
                style = MaterialTheme.typography.labelLarge,
                color = colors.accentOrange
            )
            Text(
                text = "• Export & Import reading data (.librilux.json with titles, progress, shelves, bookmarks, highlights)\n• Scheduled automatic backups to a chosen directory\n• OPDS, ShelfMark, StoryGraph & Goodreads configuration",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary
            )
        }
    }
}

/**
 * Stage 4 Placeholder: OPDS Catalog Browser & Downloader.
 */
@Composable
fun OpdsStagePlaceholderScreen(
    onBackToLibrary: () -> Unit
) {
    val colors = LibriluxTheme.colors
    BackHandler(onBack = onBackToLibrary)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IndustrialButton(text = "← LIBRARY", onClick = onBackToLibrary)
            TechnicalBadge(text = "STAGE 4 // OPDS & INTEGRATIONS", accent = true)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "OPDS CATALOG // CALIBRE-WEB",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            DotMatrixDivider()
            Text(
                text = "In Stage 4, you will be able to connect your Calibre-Web or standard OPDS 1.2/2.0 server, search and browse feeds, and download books directly into <LibraryRoot>/<Author>/<Title>/ in your designated storage directory.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary
            )
        }
    }
}

