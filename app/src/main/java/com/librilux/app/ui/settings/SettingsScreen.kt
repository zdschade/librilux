package com.librilux.app.ui.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.librilux.app.data.backup.BackupFrequency
import com.librilux.app.data.backup.BackupImportMode
import com.librilux.app.data.backup.BackupManager
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import com.librilux.app.ui.library.IndustrialTextField
import com.librilux.app.ui.library.IndustrialToggleRow
import com.librilux.app.ui.library.LibraryViewModel
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialConfirmDialog
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.TechnicalBadge
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    libraryViewModel: LibraryViewModel,
    onBackToLibrary: () -> Unit,
    onOpenOpdsCatalog: () -> Unit,
    onOpenShelfMark: () -> Unit = onOpenOpdsCatalog,
    onOpenTrackers: () -> Unit = onOpenOpdsCatalog
) {
    val colors = LibriluxTheme.colors
    BackHandler(onBack = onBackToLibrary)

    var showImportOptionsModal by remember { mutableStateOf(false) }
    var importFromBackupFolder by remember { mutableStateOf(false) }
    var selectedImportMode by remember { mutableStateOf(BackupImportMode.SMART_MERGE) }
    var restoreSettingsOnImport by remember { mutableStateOf(true) }
    var showResetReaderDefaultsConfirm by remember { mutableStateOf(false) }
    var pendingOverwriteFromFolder by remember { mutableStateOf(false) }
    var pendingOverwriteBackupUri by remember { mutableStateOf<Uri?>(null) }

    val libraryFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            libraryViewModel.onLibraryDirectorySelected(treeUri)
        }
    }

    val backupFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            viewModel.onBackupDirectorySelected(treeUri)
        }
    }

    val exportBackupFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { targetUri: Uri? ->
        if (targetUri != null) {
            viewModel.exportBackupToUri(targetUri)
        }
    }

    val importBackupFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { sourceUri: Uri? ->
        if (sourceUri != null) {
            if (selectedImportMode == BackupImportMode.OVERWRITE) {
                pendingOverwriteBackupUri = sourceUri
            } else {
                viewModel.importBackupFromUri(
                    sourceUri = sourceUri,
                    mode = selectedImportMode,
                    restoreAppSettings = restoreSettingsOnImport
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IndustrialButton(
                text = "← Library",
                onClick = onBackToLibrary
            )
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            IndustrialButton(
                text = "Sync Library",
                onClick = { libraryViewModel.syncLibraryDirectory(false) }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )

        // 2. Progress / Status Banner
        if (uiState.isWorking) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colors.accentOrange,
                trackColor = colors.gridLine
            )
        }

        if (!uiState.statusMessage.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.accentOrange.copy(alpha = 0.65f))
                    .clickable { viewModel.clearStatusMessage() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = uiState.statusMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "×",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accentOrange
                )
            }
        }

        // 3. Scrollable Settings Sections
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // =========================================================================
            // SECTION 1: GENERAL & STARTUP
            // =========================================================================
            SettingsSectionCard(title = "General & Startup") {
                SettingGroupLabel("App Theme")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsChoiceChip(
                        label = "Dark Mode",
                        selected = uiState.isDarkMode,
                        onClick = { viewModel.setDarkMode(true) },
                        modifier = Modifier.weight(1f)
                    )
                    SettingsChoiceChip(
                        label = "Light Mode",
                        selected = !uiState.isDarkMode,
                        onClick = { viewModel.setDarkMode(false) },
                        modifier = Modifier.weight(1f)
                    )
                }

                IndustrialToggleRow(
                    checked = uiState.reopenLastBookOnStartup,
                    onCheckedChange = viewModel::setReopenLastBookOnStartup,
                    title = "Reopen last read book on startup",
                    subtitle = "If you were reading when the app was closed, open directly back to that book and page."
                )
            }

            // =========================================================================
            // SECTION 2: DATA BACKUP, EXPORT & IMPORT
            // =========================================================================
            SettingsSectionCard(
                title = "Data Backup & Restore",
                badgeText = "${uiState.totalBooksCount} Books"
            ) {
                Text(
                    text = "Export or restore your reading progress, reading statistics, custom shelves, bookmarks, highlights, and settings (.librilux.json). Book files themselves are never included.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TechnicalBadge(text = "${uiState.totalBooksCount} Books")
                    TechnicalBadge(text = "${uiState.totalShelvesCount} Shelves")
                    TechnicalBadge(text = "${uiState.totalBookmarksCount} Bookmarks")
                    TechnicalBadge(text = "${uiState.totalHighlightsCount} Highlights")
                    TechnicalBadge(text = "${uiState.totalStatsBucketsCount} Stat Logs")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialButton(
                        text = "Export Backup",
                        isPrimary = true,
                        onClick = {
                            exportBackupFileLauncher.launch(
                                BackupManager.defaultBackupFileName(isAutoBackup = false)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "Import Backup",
                        onClick = {
                            importFromBackupFolder = false
                            showImportOptionsModal = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                DotMatrixDivider()

                // Scheduled Automatic Backups Subsection
                SettingGroupLabel("Scheduled Automatic Backups")

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Backup Folder",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = formatReadableTreeUri(uiState.backupDirectoryUri),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IndustrialButton(
                            text = if (uiState.backupDirectoryUri.isNullOrBlank()) "Select Folder" else "Change",
                            onClick = { backupFolderLauncher.launch(null) }
                        )
                    }

                    if (uiState.lastBackupTimestamp != null || !uiState.lastBackupSummary.isNullOrBlank()) {
                        DotMatrixDivider()
                        val formattedDate = uiState.lastBackupTimestamp?.let { formatTimestamp(it) } ?: ""
                        Text(
                            text = buildString {
                                append("Last backup: ")
                                if (formattedDate.isNotEmpty()) append("$formattedDate • ")
                                append(uiState.lastBackupSummary ?: "Completed")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentOrange
                        )
                    }

                    if (!uiState.lastBackupError.isNullOrBlank()) {
                        DotMatrixDivider()
                        Text(
                            text = "Last backup error: ${uiState.lastBackupError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accentRed
                        )
                    }
                }

                SettingGroupLabel("Schedule Frequency")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BackupFrequency.entries.forEach { freq ->
                        SettingsChoiceChip(
                            label = freq.label,
                            selected = uiState.backupFrequency == freq,
                            onClick = { viewModel.setBackupFrequency(freq) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                SettingGroupLabel("Retain Max Auto-Backups")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(5, 10, 25).forEach { count ->
                        SettingsChoiceChip(
                            label = "$count Files",
                            selected = uiState.backupMaxRetainedFiles == count,
                            onClick = { viewModel.setBackupMaxRetainedFiles(count) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (!uiState.backupDirectoryUri.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IndustrialButton(
                            text = "Backup to Folder Now",
                            onClick = viewModel::runBackupToFolderNow,
                            modifier = Modifier.weight(1f)
                        )
                        IndustrialButton(
                            text = "Restore Latest",
                            onClick = {
                                importFromBackupFolder = true
                                showImportOptionsModal = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // =========================================================================
            // SECTION 3: LIBRARY & DISPLAY SETTINGS
            // =========================================================================
            SettingsSectionCard(title = "Library & Storage") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Book Storage Folder",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = formatReadableTreeUri(uiState.libraryTreeUri),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IndustrialButton(
                            text = if (uiState.libraryTreeUri.isNullOrBlank()) "Select Folder" else "Change",
                            onClick = { libraryFolderLauncher.launch(null) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IndustrialButton(
                            text = "Sync Folder Now",
                            onClick = { libraryViewModel.syncLibraryDirectory(false) },
                            modifier = Modifier.weight(1f)
                        )
                        if (uiState.ignoredFilesCount > 0) {
                            IndustrialButton(
                                text = "Restore Ignored (${uiState.ignoredFilesCount})",
                                onClick = { libraryViewModel.syncLibraryDirectory(true) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                SettingGroupLabel("Library View Mode")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsChoiceChip(
                        label = "Grid View",
                        selected = uiState.viewMode == LibraryViewMode.GRID,
                        onClick = { viewModel.setViewMode(LibraryViewMode.GRID) },
                        modifier = Modifier.weight(1f)
                    )
                    SettingsChoiceChip(
                        label = "List View",
                        selected = uiState.viewMode == LibraryViewMode.TECHNICAL_LIST,
                        onClick = { viewModel.setViewMode(LibraryViewMode.TECHNICAL_LIST) },
                        modifier = Modifier.weight(1f)
                    )
                }

                SettingGroupLabel("Default Sort Field")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        SortField.TITLE,
                        SortField.AUTHOR,
                        SortField.LAST_READ,
                        SortField.RELEASE_DATE
                    ).forEach { field ->
                        SettingsChoiceChip(
                            label = field.label,
                            selected = uiState.sortField == field,
                            onClick = { viewModel.setSortField(field) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                SettingGroupLabel("Sort Order")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsChoiceChip(
                        label = "Ascending ↑",
                        selected = uiState.sortOrder == SortOrder.ASC,
                        onClick = { viewModel.setSortOrder(SortOrder.ASC) },
                        modifier = Modifier.weight(1f)
                    )
                    SettingsChoiceChip(
                        label = "Descending ↓",
                        selected = uiState.sortOrder == SortOrder.DESC,
                        onClick = { viewModel.setSortOrder(SortOrder.DESC) },
                        modifier = Modifier.weight(1f)
                    )
                }

                IndustrialToggleRow(
                    checked = uiState.groupBySeries,
                    onCheckedChange = viewModel::setGroupBySeries,
                    title = "Group books by series",
                    subtitle = "Collapses books belonging to the same series into a single series stack."
                )
            }

            // =========================================================================
            // SECTION 4: DEFAULT READER SETTINGS
            // =========================================================================
            SettingsSectionCard(title = "Reader Defaults") {
                SettingGroupLabel("Reader Theme")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ReaderThemeMode.entries.forEach { mode ->
                        SettingsChoiceChip(
                            label = mode.label,
                            selected = uiState.readerSettings.themeMode == mode,
                            onClick = { viewModel.setReaderThemeMode(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                SettingGroupLabel("Scroll Style")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReaderScrollMode.entries.forEach { mode ->
                        SettingsChoiceChip(
                            label = mode.label,
                            selected = uiState.readerSettings.scrollMode == mode,
                            onClick = { viewModel.setReaderScrollMode(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                IndustrialToggleRow(
                    checked = uiState.readerSettings.immersiveFullscreen,
                    onCheckedChange = viewModel::setReaderImmersiveFullscreen,
                    title = "Hide status and navigation bars",
                    subtitle = "Fullscreen reading mode by default."
                )

                IndustrialToggleRow(
                    checked = uiState.readerSettings.firstLineIndent,
                    onCheckedChange = viewModel::setReaderFirstLineIndent,
                    title = "Indent first line of paragraphs",
                    subtitle = "Adds a classic book indentation at the start of each paragraph."
                )

                IndustrialToggleRow(
                    checked = uiState.readerSettings.hyphenation,
                    onCheckedChange = viewModel::setReaderHyphenation,
                    title = "Automatic hyphenation",
                    subtitle = "Hyphenates long words at line breaks for even spacing."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Font: ${uiState.readerSettings.fontFamily.label} • ${uiState.readerSettings.fontSizeSp.toInt()}sp • Margins: ${uiState.readerSettings.horizontalMarginDp}/${uiState.readerSettings.topMarginDp}/${uiState.readerSettings.bottomMarginDp}dp",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "Reset Defaults",
                        onClick = { showResetReaderDefaultsConfirm = true }
                    )
                }
            }

            // =========================================================================
            // SECTION 5: INTEGRATIONS SETUP (OPDS, SHELFMARK, TRACKERS)
            // =========================================================================
            IntegrationsSetupSection(
                uiState = uiState,
                onSaveOpds = viewModel::saveOpdsConfig,
                onOpenOpdsCatalog = onOpenOpdsCatalog,
                onSaveShelfMark = viewModel::saveShelfMarkConfig,
                onOpenShelfMark = onOpenShelfMark,
                onToggleStoryGraph = viewModel::setStoryGraphEnabled,
                onToggleGoodreads = viewModel::setGoodreadsEnabled,
                onToggleAutoPrompt = viewModel::setAutoPromptTrackerSyncOnFinish,
                onOpenTrackers = onOpenTrackers
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showImportOptionsModal) {
        BackupImportOptionsDialog(
            isFolderRestore = importFromBackupFolder,
            selectedMode = selectedImportMode,
            restoreSettings = restoreSettingsOnImport,
            onSelectMode = { selectedImportMode = it },
            onToggleRestoreSettings = { restoreSettingsOnImport = it },
            onDismiss = { showImportOptionsModal = false },
            onConfirm = {
                showImportOptionsModal = false
                if (importFromBackupFolder) {
                    if (selectedImportMode == BackupImportMode.OVERWRITE) {
                        pendingOverwriteFromFolder = true
                    } else {
                        viewModel.importLatestFromBackupFolder(
                            mode = selectedImportMode,
                            restoreAppSettings = restoreSettingsOnImport
                        )
                    }
                } else {
                    importBackupFileLauncher.launch(arrayOf("application/json", "*/*"))
                }
            }
        )
    }

    if (showResetReaderDefaultsConfirm) {
        IndustrialConfirmDialog(
            title = "Reset Reader Settings",
            message = "Reset all reader theme, font, spacing, and margin settings back to their defaults?",
            confirmLabel = "Reset",
            onDismiss = { showResetReaderDefaultsConfirm = false },
            onConfirm = {
                showResetReaderDefaultsConfirm = false
                viewModel.resetReaderSettingsToDefaults()
            }
        )
    }

    val overwriteFileUri = pendingOverwriteBackupUri
    if (pendingOverwriteFromFolder || overwriteFileUri != null) {
        IndustrialConfirmDialog(
            title = "Overwrite Reading Data",
            message = "This will replace reading progress, metadata, shelves, bookmarks, and highlights for books in the backup, and replace all reading statistics. This cannot be undone.",
            confirmLabel = "Overwrite",
            onDismiss = {
                pendingOverwriteFromFolder = false
                pendingOverwriteBackupUri = null
            },
            onConfirm = {
                if (pendingOverwriteFromFolder) {
                    pendingOverwriteFromFolder = false
                    viewModel.importLatestFromBackupFolder(
                        mode = BackupImportMode.OVERWRITE,
                        restoreAppSettings = restoreSettingsOnImport
                    )
                } else if (overwriteFileUri != null) {
                    pendingOverwriteBackupUri = null
                    viewModel.importBackupFromUri(
                        sourceUri = overwriteFileUri,
                        mode = BackupImportMode.OVERWRITE,
                        restoreAppSettings = restoreSettingsOnImport
                    )
                }
            }
        )
    }
}

@Composable
private fun IntegrationsSetupSection(
    uiState: SettingsUiState,
    onSaveOpds: (url: String, user: String, pass: String) -> Unit,
    onOpenOpdsCatalog: () -> Unit,
    onSaveShelfMark: (url: String, apiKey: String) -> Unit,
    onOpenShelfMark: () -> Unit,
    onToggleStoryGraph: (Boolean) -> Unit,
    onToggleGoodreads: (Boolean) -> Unit,
    onToggleAutoPrompt: (Boolean) -> Unit,
    onOpenTrackers: () -> Unit
) {
    val colors = LibriluxTheme.colors
    var opdsUrl by remember(uiState.opdsServerUrl) { mutableStateOf(uiState.opdsServerUrl) }
    var opdsUser by remember(uiState.opdsUsername) { mutableStateOf(uiState.opdsUsername) }
    var opdsPass by remember(uiState.opdsPassword) { mutableStateOf(uiState.opdsPassword) }

    var shelfMarkUrl by remember(uiState.shelfMarkUrl) { mutableStateOf(uiState.shelfMarkUrl) }
    var shelfMarkKey by remember(uiState.shelfMarkApiKey) { mutableStateOf(uiState.shelfMarkApiKey) }

    SettingsSectionCard(
        title = "Integrations & Catalogs",
        badgeText = "OPDS / Trackers"
    ) {
        // 1. OPDS Setup
        SettingGroupLabel("OPDS Catalog (Calibre-Web / Standard OPDS)")
        IndustrialTextField(
            value = opdsUrl,
            onValueChange = { opdsUrl = it },
            label = "OPDS Feed URL (e.g. https://books.example.com/opds)"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                IndustrialTextField(
                    value = opdsUser,
                    onValueChange = { opdsUser = it },
                    label = "Username (optional)"
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                IndustrialTextField(
                    value = opdsPass,
                    onValueChange = { opdsPass = it },
                    label = "Password (optional)"
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IndustrialButton(
                text = "Save OPDS",
                onClick = { onSaveOpds(opdsUrl, opdsUser, opdsPass) },
                modifier = Modifier.weight(1f)
            )
            IndustrialButton(
                text = "Open Catalog →",
                isPrimary = true,
                onClick = {
                    onSaveOpds(opdsUrl, opdsUser, opdsPass)
                    onOpenOpdsCatalog()
                },
                modifier = Modifier.weight(1f)
            )
        }

        DotMatrixDivider()

        // 2. ShelfMark Setup
        SettingGroupLabel("ShelfMark Book Requests")
        IndustrialTextField(
            value = shelfMarkUrl,
            onValueChange = { shelfMarkUrl = it },
            label = "ShelfMark Server URL"
        )
        IndustrialTextField(
            value = shelfMarkKey,
            onValueChange = { shelfMarkKey = it },
            label = "API Key / Token (optional)"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IndustrialButton(
                text = "Save ShelfMark",
                onClick = { onSaveShelfMark(shelfMarkUrl, shelfMarkKey) },
                modifier = Modifier.weight(1f)
            )
            IndustrialButton(
                text = "Request a Book →",
                isPrimary = true,
                onClick = {
                    onSaveShelfMark(shelfMarkUrl, shelfMarkKey)
                    onOpenShelfMark()
                },
                modifier = Modifier.weight(1f)
            )
        }

        DotMatrixDivider()

        // 3. Book Trackers Setup
        SettingGroupLabel("Book Trackers (StoryGraph & Goodreads)")
        IndustrialToggleRow(
            checked = uiState.storyGraphEnabled,
            onCheckedChange = onToggleStoryGraph,
            title = "Enable StoryGraph integration",
            subtitle = "Support StoryGraph CSV import/export and progress tracking."
        )
        IndustrialToggleRow(
            checked = uiState.goodreadsEnabled,
            onCheckedChange = onToggleGoodreads,
            title = "Enable Goodreads integration",
            subtitle = "Support Goodreads CSV import/export and shelf sync."
        )
        IndustrialToggleRow(
            checked = uiState.autoPromptTrackerSyncOnFinish,
            onCheckedChange = onToggleAutoPrompt,
            title = "Prompt to mark finished on book completion",
            subtitle = "Offer quick tracker update when reaching 100% of a book."
        )
        IndustrialButton(
            text = "Open CSV Sync & Ratings →",
            isPrimary = true,
            onClick = onOpenTrackers,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun BackupImportOptionsDialog(
    isFolderRestore: Boolean,
    selectedMode: BackupImportMode,
    restoreSettings: Boolean,
    onSelectMode: (BackupImportMode) -> Unit,
    onToggleRestoreSettings: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val colors = LibriluxTheme.colors

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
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
                Text(
                    text = if (isFolderRestore) "Restore Latest Folder Backup" else "Import Backup File",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )

                Text(
                    text = "Books are matched by SHA-256 file hash first, with automatic fallback to Title + Author.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkMuted
                )

                DotMatrixDivider()

                SettingGroupLabel("Conflict Resolution Mode")
                BackupImportMode.entries.forEach { mode ->
                    val isSelected = selectedMode == mode
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isSelected) colors.accentOrange.copy(alpha = 0.14f) else colors.background,
                                RoundedCornerShape(2.dp)
                            )
                            .border(
                                1.dp,
                                if (isSelected) colors.accentOrange else colors.gridLine,
                                RoundedCornerShape(2.dp)
                            )
                            .clickable { onSelectMode(mode) }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (isSelected) colors.accentOrange else colors.inkPrimary
                        )
                        Text(
                            text = mode.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted
                        )
                    }
                }

                IndustrialToggleRow(
                    checked = restoreSettings,
                    onCheckedChange = onToggleRestoreSettings,
                    title = "Restore App & Reader preferences",
                    subtitle = "Applies theme, sort options, and reader typography from the backup."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialButton(
                        text = "Cancel",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = if (isFolderRestore) "Restore Now" else "Choose File…",
                        isPrimary = true,
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    badgeText: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LibriluxTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            if (!badgeText.isNullOrBlank()) {
                TechnicalBadge(text = badgeText, accent = true)
            }
        }
        DotMatrixDivider()
        content()
    }
}

@Composable
private fun SettingGroupLabel(text: String) {
    val colors = LibriluxTheme.colors
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.inkMuted
    )
}

@Composable
private fun SettingsChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    Box(
        modifier = modifier
            .background(
                if (selected) colors.accentOrange else colors.surfaceElevated,
                RoundedCornerShape(2.dp)
            )
            .border(
                1.dp,
                if (selected) colors.accentOrange else colors.gridLine,
                RoundedCornerShape(2.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) Color.White else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatReadableTreeUri(uriStr: String?): String {
    if (uriStr.isNullOrBlank()) return "Not configured"
    return runCatching {
        val decoded = URLDecoder.decode(uriStr, "UTF-8")
        val afterTree = decoded.substringAfter("/tree/", decoded)
        afterTree.replace("primary:", "Internal Storage/")
    }.getOrDefault(uriStr)
}

private fun formatTimestamp(epochMs: Long): String {
    return runCatching {
        SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("")
}

