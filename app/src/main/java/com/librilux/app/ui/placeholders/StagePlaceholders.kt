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
            IndustrialButton(text = "← Library", onClick = onBackToLibrary)
            TechnicalBadge(text = "Stage 2", accent = true)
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
                text = book.author,
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkMuted
            )

            DotMatrixDivider()

            Text(
                text = "Reader will be implemented in Stage 2.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Progress (${book.progressPercent.roundToInt()}%)",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkMuted
            )
            IndustrialProgressBar(progressPercent = book.progressPercent, height = 6.dp)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IndustrialButton(
                    text = "25%",
                    onClick = { onUpdateProgress(25f) },
                    modifier = Modifier.weight(1f)
                )
                IndustrialButton(
                    text = "50%",
                    onClick = { onUpdateProgress(50f) },
                    modifier = Modifier.weight(1f)
                )
                IndustrialButton(
                    text = "100%",
                    onClick = { onUpdateProgress(100f) },
                    isPrimary = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Stage 3 Placeholder: Settings & Data Backup Screen.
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
            IndustrialButton(text = "← Library", onClick = onBackToLibrary)
            TechnicalBadge(text = "Stage 3", accent = true)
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
                text = "Settings",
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
                        text = "Theme",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = if (isDarkMode) "Dark" else "Light",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
                IndustrialButton(
                    text = if (isDarkMode) "Light Mode" else "Dark Mode",
                    onClick = onToggleDarkMode
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Library Folder",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary
                )
                Text(
                    text = libraryTreeUri ?: "Not set",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }

            DotMatrixDivider()

            Text(
                text = "Whole-app settings (including 'Reopen last read book on startup' toggle), data export/import, and scheduled backups will be added in Stage 3.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkMuted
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
            IndustrialButton(text = "← Library", onClick = onBackToLibrary)
            TechnicalBadge(text = "Stage 4", accent = true)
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
                text = "OPDS Catalog",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            DotMatrixDivider()
            Text(
                text = "OPDS catalog browsing and downloading will be implemented in Stage 4.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary
            )
        }
    }
}
