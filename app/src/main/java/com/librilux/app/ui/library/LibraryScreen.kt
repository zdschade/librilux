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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import com.librilux.app.domain.model.SortField
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.LogoPlaceholder
import com.librilux.app.ui.theme.TechnicalBadge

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

    // Look up latest BookItem from state so edits reflect live
    val inspectedBook = remember(inspectedBookId, uiState.displayedBooks, uiState.activeSeriesBooks) {
        if (inspectedBookId == null) null
        else (uiState.displayedBooks + uiState.activeSeriesBooks).firstOrNull { it.id == inspectedBookId }
    }

    // SAF Directory Picker for user's Book Storage Directory
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            viewModel.onLibraryDirectorySelected(treeUri)
        }
    }

    // SAF Multi-File Picker for importing books from device into Library Folder
    val bookFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.importExternalBookFiles(uris)
        }
    }

    // Back handler when inside a Series drill-down view
    BackHandler(enabled = uiState.activeSeriesName != null) {
        viewModel.closeSeriesGroup()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        // 1. Industrial Top System Header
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

        // 3. Sync Progress / Status Banner Strip
        if (uiState.isSyncing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = (uiState.syncStatusMessage ?: "SYNCING LIBRARY FOLDER...").uppercase(),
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
                    text = "[DISMISS]",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange
                )
            }
        }

        // 4. Custom Shelves Strip
        ShelvesFilterStrip(
            allBooksCount = uiState.allBooksCount,
            shelves = uiState.shelves,
            selectedShelfId = uiState.selectedShelfId,
            onSelectShelf = { id ->
                viewModel.selectShelf(id)
                viewModel.closeSeriesGroup()
            },
            onManageShelves = { showShelfDialog = true }
        )

        // 5. Series Drill-Down View OR Main Library Controls + Content
        if (uiState.activeSeriesName != null) {
            SeriesDrilldownHeader(
                seriesName = uiState.activeSeriesName,
                bookCount = uiState.activeSeriesBooks.size,
                sortField = uiState.activeSeriesSortField,
                sortOrder = uiState.activeSeriesSortOrder,
                viewMode = uiState.viewMode,
                onBack = { viewModel.closeSeriesGroup() },
                onSelectSortField = viewModel::setSeriesSortField,
                onToggleSortOrder = viewModel::toggleSeriesSortOrder,
                onToggleViewMode = {
                    val next = if (uiState.viewMode == LibraryViewMode.GRID) {
                        LibraryViewMode.TECHNICAL_LIST
                    } else {
                        LibraryViewMode.GRID
                    }
                    viewModel.setViewMode(next)
                },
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
            // Main Library Sort, Group by Series & View Mode Bar
            LibrarySortAndDisplayBar(
                sortField = uiState.sortField,
                sortOrder = uiState.sortOrder,
                groupBySeries = uiState.groupBySeries,
                viewMode = uiState.viewMode,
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

            // Storage Directory Setup Banner if not yet configured
            if (uiState.libraryTreeUri.isNullOrBlank()) {
                StorageSetupCallout(
                    onSelectDirectory = { folderPickerLauncher.launch(null) },
                    modifier = Modifier.padding(12.dp)
                )
            }

            // Main Library Content Area
            Box(modifier = Modifier.weight(1f)) {
                val isEmpty = if (uiState.groupBySeries) {
                    uiState.seriesGroups.isEmpty() && uiState.standaloneBooksInGroupedMode.isEmpty()
                } else {
                    uiState.displayedBooks.isEmpty()
                }

                if (isEmpty) {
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
                } else if (uiState.groupBySeries) {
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

    // --- Modals & Dialogs ---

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
        Text(
            text = "QUERY //",
            style = MaterialTheme.typography.labelMedium,
            color = colors.accentOrange
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .background(colors.background, RoundedCornerShape(2.dp))
                .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Filter by title, author, series, or format…",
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

@Composable
private fun ShelvesFilterStrip(
    allBooksCount: Int,
    shelves: List<com.librilux.app.domain.model.Shelf>,
    selectedShelfId: Long?,
    onSelectShelf: (Long?) -> Unit,
    onManageShelves: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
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
            color = fg
        )
    }
}

@Composable
private fun LibrarySortAndDisplayBar(
    sortField: SortField,
    sortOrder: com.librilux.app.domain.model.SortOrder,
    groupBySeries: Boolean,
    viewMode: LibraryViewMode,
    onSelectSortField: (SortField) -> Unit,
    onToggleSortOrder: () -> Unit,
    onToggleGroupBySeries: () -> Unit,
    onToggleViewMode: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val librarySortOptions = listOf(
        SortField.TITLE,
        SortField.AUTHOR,
        SortField.LAST_READ,
        SortField.RELEASE_DATE
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SORT:",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted
            )

            librarySortOptions.forEach { option ->
                val isSelected = sortField == option
                Box(
                    modifier = Modifier
                        .background(
                            if (isSelected) colors.inkPrimary else colors.surfaceElevated,
                            RoundedCornerShape(2.dp)
                        )
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .clickable { onSelectSortField(option) }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = option.shortCode,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = if (isSelected) colors.background else colors.inkPrimary
                    )
                }
            }

            // Direction toggle
            Box(
                modifier = Modifier
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleSortOrder)
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(
                    text = sortOrder.symbol,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            // Group by Series toggle
            Box(
                modifier = Modifier
                    .background(
                        if (groupBySeries) colors.accentOrange else colors.surfaceElevated,
                        RoundedCornerShape(2.dp)
                    )
                    .border(
                        1.dp,
                        if (groupBySeries) colors.accentOrange else colors.gridLine,
                        RoundedCornerShape(2.dp)
                    )
                    .clickable(onClick = onToggleGroupBySeries)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (groupBySeries) "SERIES: ON" else "SERIES: OFF",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (groupBySeries) colors.background else colors.inkPrimary
                )
            }

            // View Mode toggle (GRID vs LIST)
            Box(
                modifier = Modifier
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleViewMode)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "VIEW: ${viewMode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary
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

/**
 * Header and sort controls when viewing a specific Series (drill-down from Group by Series).
 * Supports sorting books within the series by Series Order (`ORD`), Release Date (`REL`),
 * Title (`TTL`), or Last Read (`LRD`).
 */
@Composable
private fun SeriesDrilldownHeader(
    seriesName: String,
    bookCount: Int,
    sortField: SortField,
    sortOrder: com.librilux.app.domain.model.SortOrder,
    viewMode: LibraryViewMode,
    onBack: () -> Unit,
    onSelectSortField: (SortField) -> Unit,
    onToggleSortOrder: () -> Unit,
    onToggleViewMode: () -> Unit,
    onShelveSeries: () -> Unit
) {
    val colors = LibriluxTheme.colors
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
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    text = "← BACK",
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SERIES // $bookCount VOLS",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accentOrange
                    )
                    Text(
                        text = seriesName,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IndustrialButton(
                text = "+ SHELVE SERIES",
                onClick = onShelveSeries,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SERIES SORT:",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted
            )

            seriesSortOptions.forEach { option ->
                val isSelected = sortField == option
                Box(
                    modifier = Modifier
                        .background(
                            if (isSelected) colors.accentOrange else colors.surfaceElevated,
                            RoundedCornerShape(2.dp)
                        )
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .clickable { onSelectSortField(option) }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = option.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = if (isSelected) colors.background else colors.inkPrimary
                    )
                }
            }

            Box(
                modifier = Modifier
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleSortOrder)
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(
                    text = sortOrder.symbol,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accentOrange
                )
            }

            Box(
                modifier = Modifier
                    .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleViewMode)
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            ) {
                Text(
                    text = viewMode.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary
                )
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
    val colors = LibriluxTheme.colors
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
                    SectionDividerHeader(
                        title = "SERIES COLLECTIONS // ${uiState.seriesGroups.size}"
                    )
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
                    SectionDividerHeader(
                        title = "STANDALONE VOLUMES // ${uiState.standaloneBooksInGroupedMode.size}"
                    )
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
                    SectionDividerHeader(
                        title = "SERIES COLLECTIONS // ${uiState.seriesGroups.size}"
                    )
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
                    SectionDividerHeader(
                        title = "STANDALONE VOLUMES // ${uiState.standaloneBooksInGroupedMode.size}"
                    )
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TechnicalBadge(text = "REQUIRED // STORAGE", accent = true)
            Text(
                text = "DESIGNATE BOOK STORAGE DIRECTORY",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary
            )
        }
        Text(
            text = "Librilux never stores books in internal app-private storage. Select a folder on your device where you can drop books to sync, and where imported & OPDS books will be organized.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkMuted
        )
        IndustrialButton(
            text = "SELECT BOOK STORAGE FOLDER →",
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
            TechnicalBadge(
                text = if (hasSearchOrFilter) "0 MATCHES" else "LIBRARY EMPTY // 00",
                accent = true
            )

            Text(
                text = if (hasSearchOrFilter) {
                    "NO BOOKS MATCH CURRENT FILTER"
                } else {
                    "NO VOLUMES INDEXED"
                },
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )

            Text(
                text = if (hasSearchOrFilter) {
                    "Clear your search query or switch shelves to view all books."
                } else {
                    "Supported formats: EPUB, MOBI, AZW, AZW3 (KF8), PDF, TXT, HTML. Drop books directly into your Library Folder and sync, or import files from your device or OPDS catalog."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkMuted
            )

            DotMatrixDivider()

            if (!hasStorageFolder) {
                IndustrialButton(
                    text = "1. SELECT BOOK STORAGE FOLDER",
                    onClick = onSelectStorageFolder,
                    isPrimary = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                IndustrialButton(
                    text = "SYNC LIBRARY FOLDER",
                    onClick = onSyncFolder,
                    isPrimary = true,
                    modifier = Modifier.fillMaxWidth()
                )
                IndustrialButton(
                    text = "IMPORT BOOK FILE(S) FROM DEVICE",
                    onClick = onImportFiles,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            IndustrialButton(
                text = "CONNECT OPDS CATALOG (STAGE 4)",
                onClick = onOpenOpds,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

