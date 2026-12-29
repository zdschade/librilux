package com.librilux.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.RemoveBookOptions
import com.librilux.app.domain.model.Shelf
import com.librilux.app.ui.theme.BookCoverThumbnail
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialConfirmDialog
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.TechnicalBadge
import kotlin.math.roundToInt

/**
 * Input field with visible 1dp structural border.
 */
@Composable
fun IndustrialTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkMuted
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted.copy(alpha = 0.5f)
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.accentOrange),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Checkbox row with 1dp border.
 */
@Composable
fun IndustrialToggleRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    subtitle: String? = null,
    isAlert: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    val activeColor = if (isAlert) colors.accentRed else colors.accentOrange
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
            .border(
                width = 1.dp,
                color = if (checked) activeColor else colors.gridLine,
                shape = RoundedCornerShape(2.dp)
            )
            .clickable { onCheckedChange(!checked) }
            .padding(10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(if (checked) activeColor else colors.background, RoundedCornerShape(2.dp))
                .border(1.dp, if (checked) activeColor else colors.inkMuted, RoundedCornerShape(2.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.background
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (checked && isAlert) colors.accentRed else colors.inkPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted
                )
            }
        }
    }
}

/**
 * Book Details & Metadata Editor dialog.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookDetailsAndEditorDialog(
    book: BookItem,
    allShelves: List<Shelf>,
    onDismiss: () -> Unit,
    onOpenReader: (BookItem) -> Unit,
    onSaveMetadata: (
        title: String,
        author: String,
        seriesName: String?,
        seriesIndex: Double?,
        releaseDate: String?,
        shelfIds: Set<Long>
    ) -> Unit,
    onUpdateProgress: (Float) -> Unit,
    onRequestRemove: (BookItem) -> Unit,
    onCreateShelfQuick: (String) -> Unit
) {
    val colors = LibriluxTheme.colors
    var title by remember(book.id) { mutableStateOf(book.title) }
    var author by remember(book.id) { mutableStateOf(book.author) }
    var seriesName by remember(book.id) { mutableStateOf(book.seriesName ?: "") }
    var seriesIndexText by remember(book.id) {
        mutableStateOf(
            book.seriesIndex?.let {
                if (it % 1.0 == 0.0) it.toInt().toString() else it.toString()
            } ?: ""
        )
    }
    var releaseDate by remember(book.id) { mutableStateOf(book.releaseDate ?: "") }
    var selectedShelfIds by remember(book.id) {
        mutableStateOf(book.shelves.map { it.id }.toSet())
    }
    var progressValue by remember(book.id, book.progressPercent) {
        mutableFloatStateOf(book.progressPercent)
    }
    var newShelfInput by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Book Details",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(
                        text = "Close",
                        onClick = onDismiss
                    )
                }

                DotMatrixDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BookCoverThumbnail(
                        coverUri = book.coverUri,
                        title = title,
                        author = author,
                        format = book.format,
                        seriesBadge = book.formattedSeriesLabel,
                        modifier = Modifier
                            .width(88.dp)
                            .height(126.dp)
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TechnicalBadge(text = book.format.badgeLabel, accent = true)
                            TechnicalBadge(text = formatFileSize(book.fileSize))
                            if (book.isDrmProtected) {
                                TechnicalBadge(text = "DRM", alert = true)
                            }
                        }

                        Text(
                            text = book.relativePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        IndustrialButton(
                            text = "Read Book",
                            onClick = {
                                onDismiss()
                                onOpenReader(book)
                            },
                            isPrimary = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Reading Progress
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Progress: ${progressValue.roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TechnicalBadge(
                                text = "0%",
                                modifier = Modifier.clickable {
                                    progressValue = 0f
                                    onUpdateProgress(0f)
                                }
                            )
                            TechnicalBadge(
                                text = "100%",
                                accent = progressValue >= 99.5f,
                                modifier = Modifier.clickable {
                                    progressValue = 100f
                                    onUpdateProgress(100f)
                                }
                            )
                        }
                    }

                    Slider(
                        value = progressValue,
                        onValueChange = { progressValue = it },
                        onValueChangeFinished = { onUpdateProgress(progressValue) },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accentOrange,
                            activeTrackColor = colors.accentOrange,
                            inactiveTrackColor = colors.gridLine
                        )
                    )
                }

                Text(
                    text = "Metadata",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentOrange
                )

                IndustrialTextField(
                    label = "Title",
                    value = title,
                    onValueChange = { title = it }
                )

                IndustrialTextField(
                    label = "Author",
                    value = author,
                    onValueChange = { author = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialTextField(
                        label = "Series",
                        value = seriesName,
                        onValueChange = { seriesName = it },
                        placeholder = "Series name",
                        modifier = Modifier.weight(0.7f)
                    )
                    IndustrialTextField(
                        label = "Book #",
                        value = seriesIndexText,
                        onValueChange = { seriesIndexText = it },
                        placeholder = "1",
                        modifier = Modifier.weight(0.3f)
                    )
                }

                IndustrialTextField(
                    label = "Release Date",
                    value = releaseDate,
                    onValueChange = { releaseDate = it },
                    placeholder = "YYYY-MM-DD"
                )

                Text(
                    text = "Shelves",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentOrange
                )

                if (allShelves.isEmpty()) {
                    Text(
                        text = "No shelves yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkMuted
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        allShelves.forEach { shelf ->
                            val isSelected = selectedShelfIds.contains(shelf.id)
                            Box(
                                modifier = Modifier
                                    .background(
                                        if (isSelected) colors.accentOrange else colors.surfaceElevated,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .border(
                                        1.dp,
                                        if (isSelected) colors.accentOrange else colors.gridLine,
                                        RoundedCornerShape(2.dp)
                                    )
                                    .clickable {
                                        selectedShelfIds = if (isSelected) {
                                            selectedShelfIds - shelf.id
                                        } else {
                                            selectedShelfIds + shelf.id
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = shelf.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) colors.background else colors.inkPrimary
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialTextField(
                        label = "New Shelf",
                        value = newShelfInput,
                        onValueChange = { newShelfInput = it },
                        placeholder = "Shelf name",
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "+ Add",
                        onClick = {
                            if (newShelfInput.isNotBlank()) {
                                onCreateShelfQuick(newShelfInput)
                                newShelfInput = ""
                            }
                        }
                    )
                }

                DotMatrixDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IndustrialButton(
                        text = "Remove",
                        onClick = { onRequestRemove(book) },
                        isDestructive = true
                    )

                    IndustrialButton(
                        text = "Save",
                        onClick = {
                            onSaveMetadata(
                                title,
                                author,
                                seriesName.takeIf { it.isNotBlank() },
                                seriesIndexText.trim().toDoubleOrNull(),
                                releaseDate.takeIf { it.isNotBlank() },
                                selectedShelfIds
                            )
                            onDismiss()
                        },
                        isPrimary = true
                    )
                }
            }
        }
    }
}

/**
 * Confirmation dialog for removing a book from the Library.
 */
@Composable
fun RemoveBookDialog(
    book: BookItem,
    onDismiss: () -> Unit,
    onConfirmRemove: (RemoveBookOptions) -> Unit
) {
    val colors = LibriluxTheme.colors
    var deletePhysicalFile by remember { mutableStateOf(false) }
    var keepProgressAndNotes by remember { mutableStateOf(true) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.accentRed, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Remove Book",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )

                Text(
                    text = "${book.title} — ${book.author}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary
                )

                IndustrialToggleRow(
                    checked = deletePhysicalFile,
                    onCheckedChange = { deletePhysicalFile = it },
                    title = "Delete file from storage folder",
                    subtitle = if (deletePhysicalFile) {
                        "Deletes '${book.relativePath}' from your device."
                    } else {
                        "Removes from Librilux only. The file stays in your folder."
                    },
                    isAlert = true
                )

                IndustrialToggleRow(
                    checked = keepProgressAndNotes,
                    onCheckedChange = { keepProgressAndNotes = it },
                    title = "Keep reading progress & notes",
                    subtitle = "Saves your progress and highlights for backups or future re-imports."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    IndustrialButton(
                        text = "Cancel",
                        onClick = onDismiss
                    )
                    IndustrialButton(
                        text = if (deletePhysicalFile) "Delete File" else "Remove",
                        onClick = {
                            onConfirmRemove(
                                RemoveBookOptions(
                                    deleteFileFromStorage = deletePhysicalFile,
                                    keepReadingProgressAndNotes = keepProgressAndNotes
                                )
                            )
                        },
                        isDestructive = true
                    )
                }
            }
        }
    }
}

/**
 * Dialog for creating and deleting Custom Shelves.
 */
@Composable
fun ShelfManageDialog(
    shelves: List<Shelf>,
    onDismiss: () -> Unit,
    onCreateShelf: (String) -> Unit,
    onDeleteShelf: (Long) -> Unit
) {
    val colors = LibriluxTheme.colors
    var newShelfName by remember { mutableStateOf("") }
    var shelfPendingDelete by remember { mutableStateOf<Shelf?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shelves",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(text = "Done", onClick = onDismiss)
                }

                DotMatrixDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialTextField(
                        label = "New Shelf",
                        value = newShelfName,
                        onValueChange = { newShelfName = it },
                        placeholder = "Shelf name",
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "+ Create",
                        onClick = {
                            if (newShelfName.isNotBlank()) {
                                onCreateShelf(newShelfName)
                                newShelfName = ""
                            }
                        },
                        isPrimary = true
                    )
                }

                if (shelves.isEmpty()) {
                    Text(
                        text = "No custom shelves created yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkMuted
                    )
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        shelves.forEach { shelf ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = shelf.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.inkPrimary
                                    )
                                    Text(
                                        text = "${shelf.bookCount} books",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkMuted
                                    )
                                }
                                IndustrialButton(
                                    text = "Delete",
                                    onClick = { shelfPendingDelete = shelf },
                                    isDestructive = true
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingShelf = shelfPendingDelete
    if (pendingShelf != null) {
        IndustrialConfirmDialog(
            title = "Delete Shelf",
            message = "Are you sure you want to delete this shelf? Your books will stay in your library.",
            confirmLabel = "Delete",
            onDismiss = { shelfPendingDelete = null },
            onConfirm = {
                onDeleteShelf(pendingShelf.id)
                shelfPendingDelete = null
            },
            previewContent = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = pendingShelf.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = if (pendingShelf.bookCount == 1) "1 book" else "${pendingShelf.bookCount} books",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted
                        )
                    }
                }
            }
        )
    }
}

/**
 * Dialog for assigning an entire Series to a Custom Shelf at once.
 */
@Composable
fun AssignSeriesToShelfDialog(
    seriesName: String,
    bookCount: Int,
    shelves: List<Shelf>,
    onDismiss: () -> Unit,
    onAssignToShelf: (Long) -> Unit,
    onCreateShelf: (String) -> Unit
) {
    val colors = LibriluxTheme.colors
    var newShelfName by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Add Series to Shelf",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )
                Text(
                    text = "$seriesName ($bookCount books)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted
                )

                shelves.forEach { shelf ->
                    IndustrialButton(
                        text = "+ ${shelf.name}",
                        onClick = {
                            onAssignToShelf(shelf.id)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialTextField(
                        label = "New Shelf",
                        value = newShelfName,
                        onValueChange = { newShelfName = it },
                        placeholder = "Shelf name",
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "+ Create",
                        onClick = {
                            if (newShelfName.isNotBlank()) {
                                onCreateShelf(newShelfName)
                                newShelfName = ""
                            }
                        },
                        isPrimary = true
                    )
                }

                IndustrialButton(
                    text = "Close",
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}

/**
 * Dialog for importing books and syncing the Library Folder.
 */
@Composable
fun ImportAndSyncDialog(
    hasLibraryFolder: Boolean,
    libraryTreeUri: String?,
    ignoredFilesCount: Int,
    onDismiss: () -> Unit,
    onSelectLibraryFolder: () -> Unit,
    onSyncFolder: (includePreviouslyIgnored: Boolean) -> Unit,
    onPickExternalBookFiles: () -> Unit,
    onOpenOpdsCatalog: () -> Unit
) {
    val colors = LibriluxTheme.colors
    var includeIgnored by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, colors.inkPrimary, RoundedCornerShape(2.dp)),
            color = colors.surface,
            shape = RoundedCornerShape(2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Import & Sync",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    IndustrialButton(text = "Close", onClick = onDismiss)
                }

                DotMatrixDivider()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Library Folder",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accentOrange
                    )
                    Text(
                        text = if (hasLibraryFolder) {
                            libraryTreeUri ?: ""
                        } else {
                            "No folder selected."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    IndustrialButton(
                        text = if (hasLibraryFolder) "Change Folder" else "Select Folder",
                        onClick = {
                            onDismiss()
                            onSelectLibraryFolder()
                        },
                        isPrimary = !hasLibraryFolder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (hasLibraryFolder) {
                    if (ignoredFilesCount > 0) {
                        IndustrialToggleRow(
                            checked = includeIgnored,
                            onCheckedChange = { includeIgnored = it },
                            title = "Re-import $ignoredFilesCount previously removed file(s)",
                            subtitle = "Include files you previously removed from the library."
                        )
                    }

                    IndustrialButton(
                        text = "Sync Folder",
                        onClick = {
                            onDismiss()
                            onSyncFolder(includeIgnored)
                        },
                        isPrimary = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    IndustrialButton(
                        text = "Import Files from Device",
                        onClick = {
                            onDismiss()
                            onPickExternalBookFiles()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                IndustrialButton(
                    text = "OPDS Catalog",
                    onClick = {
                        onDismiss()
                        onOpenOpdsCatalog()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 KB"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    return "%.1f MB".format(mb)
}
