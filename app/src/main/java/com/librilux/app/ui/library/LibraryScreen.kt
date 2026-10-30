package com.librilux.app.ui.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.Shelf
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.LogoPlaceholder

@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    viewModel: LibraryViewModel,
    onOpenReader: (BookItem) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenOpdsCatalog: () -> Unit
) {
    val colors = LibriluxTheme.colors

    var showSearchBar by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showShelfDialog by remember { mutableStateOf(false) }
    var showAssignSeriesShelfDialog by remember { mutableStateOf(false) }
    var inspectedBookId by remember { mutableStateOf<Long?>(null) }
    var bookPendingRemoval by remember { mutableStateOf<BookItem?>(null) }

    val inspectedBook = remember(inspectedBookId, uiState.displayedBooks, uiState.activeSeriesBooks) {
        if (inspectedBookId == null) null
        else (uiState.displayedBooks + uiState.activeSeriesBooks).firstOrNull { it.id == inspectedBookId }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            viewModel.onLibraryDirectorySelected(treeUri)
        }
    }

    val bookFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.importExternalBookFiles(uris)
        }
    }

    BackHandler(enabled = uiState.activeSeriesName != null) {
        viewModel.closeSeriesGroup()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        // 1. Top Bar (buttons kept as FIND, DRK/LGT, + IMPORT, CFG)
        TopIndustrialBar(
            isDarkMode = uiState.isDarkMode,
            isSyncing = uiState.isSyncing,
            searchActive = showSearchBar || uiState.searchQuery.isNotEmpty(),
            onToggleSearch = {
                showSearchBar = !showSearchBar
                if (!showSearchBar) viewModel.setSearchQuery("")
            },
            onToggleTheme = { viewModel.toggleDarkMode() },
            onOpenImport = { showImportDialog = true },
            onOpenSettings = onOpenSettings
        )

        // 2. Search Bar (Expandable)
        if (showSearchBar || uiState.searchQuery.isNotEmpty()) {
            SearchStrip(
                query = uiState.searchQuery,
                onQueryChange = viewModel::setSearchQuery,
                onClear = {
                    viewModel.setSearchQuery("")
                    showSearchBar = false
                }
            )
        }

        // 3. Sync Progress / Status Banner
        if (uiState.isSyncing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = uiState.syncStatusMessage ?: "Syncing...",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = colors.accentOrange,
                    trackColor = colors.gridLine
                )
            }
        } else if (!uiState.statusBannerMessage.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.accentOrange.copy(alpha = 0.6f))
                    .clickable { viewModel.clearStatusBanner() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = uiState.statusBannerMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "×",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentOrange
                )
            }
        }

        // 4. Unified Shelves + Sort Dropdown Strip
        ShelvesAndSortRow(
            allBooksCount = uiState.allBooksCount,
            shelves = uiState.shelves,
            selectedShelfId = uiState.selectedShelfId,
            sortField = uiState.sortField,
            sortOrder = uiState.sortOrder,
            groupBySeries = uiState.groupBySeries,
            viewMode = uiState.viewMode,
            onSelectShelf = { id ->
                viewModel.selectShelf(id)
                viewModel.closeSeriesGroup()
            },
            onManageShelves = { showShelfDialog = true },
            onSelectSortField = viewModel::setSortField,
            onToggleSortOrder = viewModel::toggleSortOrder,
            onToggleGroupBySeries = { viewModel.setGroupBySeries(!uiState.groupBySeries) },
            onToggleViewMode = {
                val next = if (uiState.viewMode == LibraryViewMode.GRID) {
                    LibraryViewMode.TECHNICAL_LIST
                } else {
                    LibraryViewMode.GRID
                }
                viewModel.setViewMode(next)
            }
        )

        // 5. Series Drill-Down View OR Main Library Content
        if (uiState.activeSeriesName != null) {
            SeriesDrilldownHeader(
                seriesName = uiState.activeSeriesName,
                bookCount = uiState.activeSeriesBooks.size,
                sortField = uiState.activeSeriesSortField,
                sortOrder = uiState.activeSeriesSortOrder,
                onBack = { viewModel.closeSeriesGroup() },
                onSelectSortField = viewModel::setSeriesSortField,
                onToggleSortOrder = viewModel::toggleSeriesSortOrder,
                onShelveSeries = { showAssignSeriesShelfDialog = true }
            )

            BookCollectionViewport(
                books = uiState.activeSeriesBooks,
                viewMode = uiState.viewMode,
                onOpenReader = onOpenReader,
                onOpenDetails = { inspectedBookId = it.id },
                modifier = Modifier.weight(1f)
            )
        } else {
            if (uiState.libraryTreeUri.isNullOrBlank()) {
                StorageSetupCallout(
                    onSelectDirectory = { folderPickerLauncher.launch(null) },
                    modifier = Modifier.padding(12.dp)
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                val isEmpty = if (uiState.groupBySeries) {
                    uiState.seriesGroups.isEmpty() && uiState.standaloneBooksInGroupedMode.isEmpty()
                } else {
                    uiState.displayedBooks.isEmpty()
                }

                if (isEmpty && !uiState.isInitialLoading) {
                    EmptyLibraryState(
                        hasStorageFolder = !uiState.libraryTreeUri.isNullOrBlank(),
                        hasSearchOrFilter = uiState.searchQuery.isNotEmpty() || uiState.selectedShelfId != null,
                        onSelectStorageFolder = { folderPickerLauncher.launch(null) },
                        onSyncFolder = { viewModel.syncLibraryDirectory(false) },
                        onImportFiles = {
                            bookFilePickerLauncher.launch(arrayOf("*/*"))
                        },
                        onOpenOpds = onOpenOpdsCatalog
                    )
                } else if (!isEmpty && uiState.groupBySeries) {
                    GroupedSeriesAndBooksViewport(
                        uiState = uiState,
                        onOpenSeries = viewModel::openSeriesGroup,
                        onOpenReader = onOpenReader,
                        onOpenDetails = { inspectedBookId = it.id }
                    )
                } else {
                    BookCollectionViewport(
                        books = uiState.displayedBooks,
                        viewMode = uiState.viewMode,
                        onOpenReader = onOpenReader,
                        onOpenDetails = { inspectedBookId = it.id },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    // --- Dialogs ---

    if (showImportDialog) {
        ImportAndSyncDialog(
            hasLibraryFolder = !uiState.libraryTreeUri.isNullOrBlank(),
            libraryTreeUri = uiState.libraryTreeUri,
            ignoredFilesCount = uiState.ignoredFilesCount,
            onDismiss = { showImportDialog = false },
            onSelectLibraryFolder = { folderPickerLauncher.launch(null) },
            onSyncFolder = { includeIgnored ->
                viewModel.syncLibraryDirectory(includePreviouslyIgnored = includeIgnored)
            },
            onPickExternalBookFiles = {
                bookFilePickerLauncher.launch(arrayOf("*/*"))
            },
            onOpenOpdsCatalog = onOpenOpdsCatalog
        )
    }

    if (showShelfDialog) {
        ShelfManageDialog(
            shelves = uiState.shelves,
            onDismiss = { showShelfDialog = false },
            onCreateShelf = viewModel::createShelf,
            onDeleteShelf = viewModel::deleteShelf
        )
    }

    if (showAssignSeriesShelfDialog && uiState.activeSeriesName != null) {
        AssignSeriesToShelfDialog(
            seriesName = uiState.activeSeriesName,
            bookCount = uiState.activeSeriesBooks.size,
            shelves = uiState.shelves,
            onDismiss = { showAssignSeriesShelfDialog = false },
            onAssignToShelf = { shelfId ->
                viewModel.assignSeriesToShelf(uiState.activeSeriesBooks, shelfId)
            },
            onCreateShelf = viewModel::createShelf
        )
    }

    if (inspectedBook != null) {
        BookDetailsAndEditorDialog(
            book = inspectedBook,
            allShelves = uiState.shelves,
            onDismiss = { inspectedBookId = null },
            onOpenReader = onOpenReader,
            onSaveMetadata = { title, author, seriesName, seriesIndex, releaseDate, shelfIds ->
                viewModel.saveBookMetadataAndShelves(
                    bookId = inspectedBook.id,
                    title = title,
                    author = author,
                    seriesName = seriesName,
                    seriesIndex = seriesIndex,
                    releaseDate = releaseDate,
                    shelfIds = shelfIds
                )
            },
            onUpdateProgress = { newPct ->
                viewModel.updateBookProgress(inspectedBook, newPct)
            },
            onRequestRemove = { target ->
                inspectedBookId = null
                bookPendingRemoval = target
            },
            onCreateShelfQuick = viewModel::createShelf
        )
    }

    val removalTarget = bookPendingRemoval
    if (removalTarget != null) {
        RemoveBookDialog(
            book = removalTarget,
            onDismiss = { bookPendingRemoval = null },
            onConfirmRemove = { options ->
                viewModel.removeBook(removalTarget, options)
                bookPendingRemoval = null
            }
        )
    }
}

@Composable
private fun TopIndustrialBar(
    isDarkMode: Boolean,
    isSyncing: Boolean,
    searchActive: Boolean,
    onToggleSearch: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LogoPlaceholder()

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IndustrialButton(
                    text = if (searchActive) "FIND*" else "FIND",
                    onClick = onToggleSearch,
                    isPrimary = searchActive,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = if (isDarkMode) "DRK" else "LGT",
                    onClick = onToggleTheme,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = if (isSyncing) "SYNC…" else "+ IMPORT",
                    onClick = onOpenImport,
                    isPrimary = true,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
                IndustrialButton(
                    text = "CFG",
                    onClick = onOpenSettings,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )
    }
}

@Composable
private fun SearchStrip(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated)
            .border(1.dp, colors.gridLine)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .background(colors.background, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Search books...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted.copy(alpha = 0.6f)
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.accentOrange),
                modifier = Modifier.fillMaxWidth()
            )
        }
        IndustrialButton(
            text = "CLR",
            onClick = onClear,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

/**
 * Single row combining the `ALL` & `+ SHELVES` pills on the left and the Sort Dropdown on the right.
 */
@Composable
private fun ShelvesAndSortRow(
    allBooksCount: Int,
    shelves: List<Shelf>,
    selectedShelfId: Long?,
    sortField: SortField,
    sortOrder: SortOrder,
    groupBySeries: Boolean,
    viewMode: LibraryViewMode,
    onSelectShelf: (Long?) -> Unit,
    onManageShelves: () -> Unit,
    onSelectSortField: (SortField) -> Unit,
    onToggleSortOrder: () -> Unit,
    onToggleGroupBySeries: () -> Unit,
    onToggleViewMode: () -> Unit
) {
    val colors = LibriluxTheme.colors
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val sortOptions = listOf(
        SortField.TITLE,
        SortField.AUTHOR,
        SortField.LAST_READ,
        SortField.RELEASE_DATE
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Scrollable Shelves strip
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShelfPill(
                    label = "ALL [$allBooksCount]",
                    selected = selectedShelfId == null,
                    onClick = { onSelectShelf(null) }
                )

                shelves.forEach { shelf ->
                    ShelfPill(
                        label = "${shelf.name.uppercase()} [${shelf.bookCount}]",
                        selected = selectedShelfId == shelf.id,
                        onClick = { onSelectShelf(shelf.id) }
                    )
                }

                ShelfPill(
                    label = "+ SHELVES",
                    selected = false,
                    isAction = true,
                    onClick = onManageShelves
                )
            }

            // Right: Series toggle + Sort Dropdown
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                ShelfPill(
                    label = "SERIES",
                    selected = groupBySeries,
                    onClick = onToggleGroupBySeries
                )

                Box {
                    ShelfPill(
                        label = "${sortField.label} ${sortOrder.symbol} ▾",
                        selected = false,
                        onClick = { sortMenuExpanded = true }
                    )

                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                        modifier = Modifier
                            .background(colors.surface)
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    ) {
                        sortOptions.forEach { option ->
                            val isSelected = sortField == option
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                            ),
                                            color = if (isSelected) colors.accentOrange else colors.inkPrimary
                                        )
                                        if (isSelected) {
                                            Text(
                                                text = sortOrder.symbol,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = colors.accentOrange
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    onSelectSortField(option)
                                    sortMenuExpanded = false
                                }
                            )
                        }

                        HorizontalDivider(color = colors.gridLine)

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (sortOrder == SortOrder.ASC) "Order: Ascending ↑" else "Order: Descending ↓",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.inkPrimary
                                )
                            },
                            onClick = {
                                onToggleSortOrder()
                                sortMenuExpanded = false
                            }
                        )

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (groupBySeries) "✓ Group by Series" else "Group by Series",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (groupBySeries) colors.accentOrange else colors.inkPrimary
                                )
                            },
                            onClick = {
                                onToggleGroupBySeries()
                                sortMenuExpanded = false
                            }
                        )

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (viewMode == LibraryViewMode.GRID) "View: Grid (Switch to List)" else "View: List (Switch to Grid)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.inkPrimary
                                )
                            },
                            onClick = {
                                onToggleViewMode()
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )
    }
}

@Composable
private fun ShelfPill(
    label: String,
    selected: Boolean,
    isAction: Boolean = false,
    onClick: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val bg = when {
        selected -> colors.accentOrange
        isAction -> colors.surface
        else -> colors.surfaceElevated
    }
    val fg = when {
        selected -> colors.background
        isAction -> colors.accentOrange
        else -> colors.inkPrimary
    }
    val border = when {
        selected -> colors.accentOrange
        isAction -> colors.accentOrange.copy(alpha = 0.6f)
        else -> colors.gridLine
    }

    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(2.dp))
            .border(1.dp, border, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = fg,
            maxLines = 1
        )
    }
}

/**
 * Header and sort dropdown when viewing a specific Series.
 */
@Composable
private fun SeriesDrilldownHeader(
    seriesName: String,
    bookCount: Int,
    sortField: SortField,
    sortOrder: SortOrder,
    onBack: () -> Unit,
    onSelectSortField: (SortField) -> Unit,
    onToggleSortOrder: () -> Unit,
    onShelveSeries: () -> Unit
) {
    val colors = LibriluxTheme.colors
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val seriesSortOptions = listOf(
        SortField.SERIES_INDEX,
        SortField.RELEASE_DATE,
        SortField.TITLE,
        SortField.LAST_READ
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, colors.accentOrange)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                IndustrialButton(
                    text = "← Back",
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = seriesName,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$bookCount books",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IndustrialButton(
                    text = "+ Shelf",
                    onClick = onShelveSeries,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                )

                Box {
                    ShelfPill(
                        label = "${sortField.label} ${sortOrder.symbol} ▾",
                        selected = false,
                        onClick = { sortMenuExpanded = true }
                    )

                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                        modifier = Modifier
                            .background(colors.surface)
                            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    ) {
                        seriesSortOptions.forEach { option ->
                            val isSelected = sortField == option
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                            ),
                                            color = if (isSelected) colors.accentOrange else colors.inkPrimary
                                        )
                                        if (isSelected) {
                                            Text(
                                                text = sortOrder.symbol,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = colors.accentOrange
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    onSelectSortField(option)
                                    sortMenuExpanded = false
                                }
                            )
                        }

                        HorizontalDivider(color = colors.gridLine)

                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (sortOrder == SortOrder.ASC) "Order: Ascending ↑" else "Order: Descending ↓",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.inkPrimary
                                )
                            },
                            onClick = {
                                onToggleSortOrder()
                                sortMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookCollectionViewport(
    books: List<BookItem>,
    viewMode: LibraryViewMode,
    onOpenReader: (BookItem) -> Unit,
    onOpenDetails: (BookItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (viewMode == LibraryViewMode.GRID) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier
        ) {
            items(books, key = { "book_${it.id}" }) { book ->
                IndustrialBookGridCard(
                    book = book,
                    onOpenReader = onOpenReader,
                    onOpenDetails = onOpenDetails
                )
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = modifier
        ) {
            items(books, key = { "book_row_${it.id}" }) { book ->
                TechnicalBookTableRow(
                    book = book,
                    onOpenReader = onOpenReader,
                    onOpenDetails = onOpenDetails
                )
            }
        }
    }
}

@Composable
private fun GroupedSeriesAndBooksViewport(
    uiState: LibraryUiState,
    onOpenSeries: (String) -> Unit,
    onOpenReader: (BookItem) -> Unit,
    onOpenDetails: (BookItem) -> Unit
) {
    if (uiState.viewMode == LibraryViewMode.GRID) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (uiState.seriesGroups.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionDividerHeader(title = "Series (${uiState.seriesGroups.size})")
                }
                items(
                    uiState.seriesGroups,
                    key = { "series_grid_${it.seriesName}" }
                ) { series ->
                    IndustrialSeriesGridCard(
                        series = series,
                        onClick = { onOpenSeries(series.seriesName) }
                    )
                }
            }

            if (uiState.standaloneBooksInGroupedMode.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionDividerHeader(title = "Books (${uiState.standaloneBooksInGroupedMode.size})")
                }
                items(
                    uiState.standaloneBooksInGroupedMode,
                    key = { "standalone_grid_${it.id}" }
                ) { book ->
                    IndustrialBookGridCard(
                        book = book,
                        onOpenReader = onOpenReader,
                        onOpenDetails = onOpenDetails
                    )
                }
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (uiState.seriesGroups.isNotEmpty()) {
                item {
                    SectionDividerHeader(title = "Series (${uiState.seriesGroups.size})")
                }
                items(
                    uiState.seriesGroups,
                    key = { "series_row_${it.seriesName}" }
                ) { series ->
                    TechnicalSeriesTableRow(
                        series = series,
                        onClick = { onOpenSeries(series.seriesName) }
                    )
                }
            }

            if (uiState.standaloneBooksInGroupedMode.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    SectionDividerHeader(title = "Books (${uiState.standaloneBooksInGroupedMode.size})")
                }
                items(
                    uiState.standaloneBooksInGroupedMode,
                    key = { "standalone_row_${it.id}" }
                ) { book ->
                    TechnicalBookTableRow(
                        book = book,
                        onOpenReader = onOpenReader,
                        onOpenDetails = onOpenDetails
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionDividerHeader(title: String) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.accentOrange
        )
        DotMatrixDivider()
    }
}

@Composable
private fun StorageSetupCallout(
    onSelectDirectory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
            .border(1.dp, colors.accentOrange, RoundedCornerShape(2.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Select Library Folder",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkPrimary
        )
        Text(
            text = "Choose a folder on your device where your books are stored.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkMuted
        )
        IndustrialButton(
            text = "Select Folder",
            onClick = onSelectDirectory,
            isPrimary = true
        )
    }
}

@Composable
private fun EmptyLibraryState(
    hasStorageFolder: Boolean,
    hasSearchOrFilter: Boolean,
    onSelectStorageFolder: () -> Unit,
    onSyncFolder: () -> Unit,
    onImportFiles: () -> Unit,
    onOpenOpds: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (hasSearchOrFilter) "No matching books" else "No books in library",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )

            Text(
                text = if (hasSearchOrFilter) {
                    "Clear your search or switch shelves to view all books."
                } else {
                    "Drop books into your library folder and sync, or import files from your device or OPDS."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkMuted
            )

            DotMatrixDivider()

            if (!hasStorageFolder) {
                IndustrialButton(
                    text = "Select Library Folder",
                    onClick = onSelectStorageFolder,
                    isPrimary = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                IndustrialButton(
                    text = "Sync Folder",
                    onClick = onSyncFolder,
                    isPrimary = true,
                    modifier = Modifier.fillMaxWidth()
                )
                IndustrialButton(
                    text = "Import Files",
                    onClick = onImportFiles,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            IndustrialButton(
                text = "OPDS Catalog",
                onClick = onOpenOpds,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
