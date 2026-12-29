package com.librilux.app.ui.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.librilux.app.data.backup.BackupFrequency
import com.librilux.app.data.backup.BackupImportMode
import com.librilux.app.data.backup.BackupManager
import com.librilux.app.data.backup.BackupScheduler
import com.librilux.app.data.local.AppPreferences
import com.librilux.app.data.local.LibriluxDatabase
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.ReaderScrollMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val isDarkMode: Boolean = true,
    val reopenLastBookOnStartup: Boolean = true,
    val libraryTreeUri: String? = null,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val sortField: SortField = SortField.TITLE,
    val sortOrder: SortOrder = SortOrder.ASC,
    val groupBySeries: Boolean = false,
    val readerSettings: ReaderSettings = ReaderSettings(),
    val totalBooksCount: Int = 0,
    val totalShelvesCount: Int = 0,
    val totalBookmarksCount: Int = 0,
    val totalHighlightsCount: Int = 0,
    val totalStatsBucketsCount: Int = 0,
    val ignoredFilesCount: Int = 0,
    val backupDirectoryUri: String? = null,
    val backupFrequency: BackupFrequency = BackupFrequency.OFF,
    val backupMaxRetainedFiles: Int = 10,
    val lastBackupTimestamp: Long? = null,
    val lastBackupSummary: String? = null,
    val lastBackupError: String? = null,
    val opdsServerUrl: String = "",
    val opdsUsername: String = "",
    val opdsPassword: String = "",
    val shelfMarkUrl: String = "",
    val shelfMarkApiKey: String = "",
    val storyGraphEnabled: Boolean = true,
    val goodreadsEnabled: Boolean = true,
    val autoPromptTrackerSyncOnFinish: Boolean = true,
    val isWorking: Boolean = false,
    val statusMessage: String? = null
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val database = LibriluxDatabase.getInstance(application)
    private val bookDao = database.bookDao()
    private val shelfDao = database.shelfDao()
    private val readerDataDao = database.readerDataDao()
    private val readingStatsDao = database.readingStatsDao()
    val preferences = AppPreferences(application)
    private val backupManager = BackupManager(application, database, preferences)

    private val _isWorking = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)

    private data class CorePrefsBundle(
        val isDarkMode: Boolean,
        val reopenLastBookOnStartup: Boolean,
        val libraryTreeUri: String?,
        val viewMode: LibraryViewMode,
        val sortField: SortField,
        val sortOrder: SortOrder,
        val groupBySeries: Boolean,
        val readerSettings: ReaderSettings
    )

    private data class DbCountsBundle(
        val booksCount: Int,
        val shelvesCount: Int,
        val bookmarksCount: Int,
        val highlightsCount: Int,
        val statsBucketsCount: Int,
        val ignoredCount: Int
    )

    private data class BackupPrefsBundle(
        val directoryUri: String?,
        val frequency: BackupFrequency,
        val maxRetained: Int,
        val lastTimestamp: Long?,
        val lastSummary: String?,
        val lastError: String?
    )

    private data class IntegrationsPrefsBundle(
        val opdsUrl: String,
        val opdsUser: String,
        val opdsPass: String,
        val shelfMarkUrl: String,
        val shelfMarkKey: String,
        val storyGraph: Boolean,
        val goodreads: Boolean,
        val autoPrompt: Boolean
    )

    private val corePrefsFlow = combine(
        combine(
            preferences.isDarkMode,
            preferences.reopenLastBookOnStartup,
            preferences.libraryTreeUri,
            preferences.viewMode
        ) { dark, reopen, treeUri, viewMode ->
             CorePartA(dark, reopen, treeUri, viewMode)
        },
        combine(
            preferences.sortField,
            preferences.sortOrder,
            preferences.groupBySeries,
            preferences.readerSettings
        ) { sortField, sortOrder, group, reader ->
            CorePartB(sortField, sortOrder, group, reader)
        }
    ) { a, b ->
        CorePrefsBundle(
            isDarkMode = a.dark,
            reopenLastBookOnStartup = a.reopen,
            libraryTreeUri = a.treeUri,
            viewMode = a.viewMode,
            sortField = b.sortField,
            sortOrder = b.sortOrder,
            groupBySeries = b.group,
            readerSettings = b.reader
        )
    }

    private data class CorePartA(
        val dark: Boolean,
        val reopen: Boolean,
        val treeUri: String?,
        val viewMode: LibraryViewMode
    )

    private data class CorePartB(
        val sortField: SortField,
        val sortOrder: SortOrder,
        val group: Boolean,
        val reader: ReaderSettings
    )

    private val dbCountsFlow = combine(
        combine(
            bookDao.observeAllBooksWithShelves(),
            shelfDao.observeAllShelves(),
            readerDataDao.observeTotalBookmarkCount()
        ) { books, shelves, bookmarks ->
            Triple(books.size, shelves.size, bookmarks)
        },
        combine(
            readerDataDao.observeTotalHighlightCount(),
            readingStatsDao.observeTotalBucketCount(),
            bookDao.observeIgnoredFileCount()
        ) { highlights, statsBuckets, ignored ->
            Triple(highlights, statsBuckets, ignored)
        }
    ) { partA, partB ->
        DbCountsBundle(
            booksCount = partA.first,
            shelvesCount = partA.second,
            bookmarksCount = partA.third,
            highlightsCount = partB.first,
            statsBucketsCount = partB.second,
            ignoredCount = partB.third
        )
    }

    private val backupPrefsFlow = combine(
        combine(
            preferences.backupDirectoryUri,
            preferences.backupFrequency,
            preferences.backupMaxRetainedFiles
        ) { dir, freq, maxRetained ->
            Triple(dir, freq, maxRetained)
        },
        combine(
            preferences.lastBackupTimestamp,
            preferences.lastBackupSummary,
            preferences.lastBackupError
        ) { lastTs, lastSum, lastErr ->
            Triple(lastTs, lastSum, lastErr)
        }
    ) { partA, partB ->
        BackupPrefsBundle(
            directoryUri = partA.first,
            frequency = partA.second,
            maxRetained = partA.third,
            lastTimestamp = partB.first,
            lastSummary = partB.second,
            lastError = partB.third
        )
    }

    private val integrationsPrefsFlow = combine(
        combine(
            preferences.opdsServerUrl,
            preferences.opdsUsername,
            preferences.opdsPassword,
            preferences.shelfMarkUrl
        ) { opdsUrl, opdsUser, opdsPass, smUrl ->
            listOf(opdsUrl, opdsUser, opdsPass, smUrl)
        },
        combine(
            preferences.shelfMarkApiKey,
            preferences.storyGraphEnabled,
            preferences.goodreadsEnabled,
            preferences.autoPromptTrackerSyncOnFinish
        ) { smKey, sg, gr, autoPrompt ->
            IntegrationsPartB(smKey, sg, gr, autoPrompt)
        }
    ) { partA, partB ->
        IntegrationsPrefsBundle(
            opdsUrl = partA[0],
            opdsUser = partA[1],
            opdsPass = partA[2],
            shelfMarkUrl = partA[3],
            shelfMarkKey = partB.smKey,
            storyGraph = partB.sg,
            goodreads = partB.gr,
            autoPrompt = partB.autoPrompt
        )
    }

    private data class IntegrationsPartB(
        val smKey: String,
        val sg: Boolean,
        val gr: Boolean,
        val autoPrompt: Boolean
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        corePrefsFlow,
        dbCountsFlow,
        backupPrefsFlow,
        integrationsPrefsFlow,
        combine(_isWorking, _statusMessage) { working, msg -> working to msg }
    ) { core, counts, backup, integrations, statusPair ->
        SettingsUiState(
            isDarkMode = core.isDarkMode,
            reopenLastBookOnStartup = core.reopenLastBookOnStartup,
            libraryTreeUri = core.libraryTreeUri,
            viewMode = core.viewMode,
            sortField = core.sortField,
            sortOrder = core.sortOrder,
            groupBySeries = core.groupBySeries,
            readerSettings = core.readerSettings,
            totalBooksCount = counts.booksCount,
            totalShelvesCount = counts.shelvesCount,
            totalBookmarksCount = counts.bookmarksCount,
            totalHighlightsCount = counts.highlightsCount,
            totalStatsBucketsCount = counts.statsBucketsCount,
            ignoredFilesCount = counts.ignoredCount,
            backupDirectoryUri = backup.directoryUri,
            backupFrequency = backup.frequency,
            backupMaxRetainedFiles = backup.maxRetained,
            lastBackupTimestamp = backup.lastTimestamp,
            lastBackupSummary = backup.lastSummary,
            lastBackupError = backup.lastError,
            opdsServerUrl = integrations.opdsUrl,
            opdsUsername = integrations.opdsUser,
            opdsPassword = integrations.opdsPass,
            shelfMarkUrl = integrations.shelfMarkUrl,
            shelfMarkApiKey = integrations.shelfMarkKey,
            storyGraphEnabled = integrations.storyGraph,
            goodreadsEnabled = integrations.goodreads,
            autoPromptTrackerSyncOnFinish = integrations.autoPrompt,
            isWorking = statusPair.first,
            statusMessage = statusPair.second
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SettingsUiState(
            isDarkMode = preferences.isDarkMode.value,
            reopenLastBookOnStartup = preferences.reopenLastBookOnStartup.value,
            libraryTreeUri = preferences.libraryTreeUri.value,
            viewMode = preferences.viewMode.value,
            sortField = preferences.sortField.value,
            sortOrder = preferences.sortOrder.value,
            groupBySeries = preferences.groupBySeries.value,
            readerSettings = preferences.readerSettings.value,
            backupDirectoryUri = preferences.backupDirectoryUri.value,
            backupFrequency = preferences.backupFrequency.value,
            backupMaxRetainedFiles = preferences.backupMaxRetainedFiles.value,
            lastBackupTimestamp = preferences.lastBackupTimestamp.value,
            lastBackupSummary = preferences.lastBackupSummary.value,
            lastBackupError = preferences.lastBackupError.value,
            opdsServerUrl = preferences.opdsServerUrl.value,
            opdsUsername = preferences.opdsUsername.value,
            opdsPassword = preferences.opdsPassword.value,
            shelfMarkUrl = preferences.shelfMarkUrl.value,
            shelfMarkApiKey = preferences.shelfMarkApiKey.value,
            storyGraphEnabled = preferences.storyGraphEnabled.value,
            goodreadsEnabled = preferences.goodreadsEnabled.value,
            autoPromptTrackerSyncOnFinish = preferences.autoPromptTrackerSyncOnFinish.value
        )
    )

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    // --- General & Startup ---

    fun setDarkMode(dark: Boolean) {
        preferences.setDarkMode(dark)
    }

    fun setReopenLastBookOnStartup(enabled: Boolean) {
        preferences.setReopenLastBookOnStartup(enabled)
        if (!enabled) {
            preferences.setLastOpenBookId(null)
        }
    }

    // --- Library Display Settings ---

    fun setViewMode(mode: LibraryViewMode) {
        preferences.setViewMode(mode)
    }

    fun setSortField(field: SortField) {
        preferences.setSortField(field)
    }

    fun setSortOrder(order: SortOrder) {
        preferences.setSortOrder(order)
    }

    fun setGroupBySeries(enabled: Boolean) {
        preferences.setGroupBySeries(enabled)
    }

    // --- Default Reader Settings ---

    fun setReaderThemeMode(mode: ReaderThemeMode) {
        preferences.updateReaderSettings { it.copy(themeMode = mode) }
    }

    fun setReaderScrollMode(mode: ReaderScrollMode) {
        preferences.updateReaderSettings { it.copy(scrollMode = mode) }
    }

    fun setReaderImmersiveFullscreen(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(immersiveFullscreen = enabled) }
    }

    fun setReaderFirstLineIndent(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(firstLineIndent = enabled) }
    }

    fun setReaderHyphenation(enabled: Boolean) {
        preferences.updateReaderSettings { it.copy(hyphenation = enabled) }
    }

    fun resetReaderSettingsToDefaults() {
        val defaultTheme = if (preferences.isDarkMode.value) ReaderThemeMode.DARK else ReaderThemeMode.LIGHT
        preferences.updateReaderSettings { ReaderSettings(themeMode = defaultTheme) }
        _statusMessage.value = "Reader typography and layout reset to defaults."
    }

    // --- Data Backup, Export & Import ---

    fun exportBackupToUri(targetUri: Uri) {
        if (_isWorking.value) return
        viewModelScope.launch {
            _isWorking.value = true
            val res = backupManager.exportBackupToUri(targetUri)
            res.onSuccess { out ->
                _statusMessage.value = "Saved ${out.fileName} (${out.bookCount} books, ${out.bookmarkCount} bookmarks, ${out.highlightCount} highlights, ${out.statsBucketCount} stat logs)"
            }.onFailure { err ->
                _statusMessage.value = "Export failed: ${err.message ?: "Unknown error"}"
            }
            _isWorking.value = false
        }
    }

    fun importBackupFromUri(
        sourceUri: Uri,
        mode: BackupImportMode,
        restoreAppSettings: Boolean
    ) {
        if (_isWorking.value) return
        viewModelScope.launch {
            _isWorking.value = true
            val res = backupManager.importBackupFromUri(
                sourceUri = sourceUri,
                mode = mode,
                restoreAppSettings = restoreAppSettings
            )
            res.onSuccess { summary ->
                val archivedNote = if (summary.archivedBooks > 0) " (+${summary.archivedBooks} archived for future sync)" else ""
                val statsNote = if (summary.statsBucketsRestored > 0 || summary.bookCompletionsRestored > 0) {
                    ", ${summary.statsBucketsRestored} stat logs, ${summary.bookCompletionsRestored} completions"
                } else ""
                _statusMessage.value = "Restored ${summary.matchedBooks} books$archivedNote, ${summary.shelvesRestored} shelves, ${summary.bookmarksRestored} bookmarks, ${summary.highlightsRestored} highlights$statsNote."
            }.onFailure { err ->
                _statusMessage.value = "Import failed: ${err.message ?: "Invalid backup file"}"
            }
            _isWorking.value = false
        }
    }

    fun importLatestFromBackupFolder(
        mode: BackupImportMode,
        restoreAppSettings: Boolean
    ) {
        val dirStr = preferences.backupDirectoryUri.value
        if (dirStr.isNullOrBlank()) {
            _statusMessage.value = "Select a backup folder first."
            return
        }
        if (_isWorking.value) return
        viewModelScope.launch {
            _isWorking.value = true
            val res = backupManager.importLatestFromBackupDirectory(
                directoryTreeUri = Uri.parse(dirStr),
                mode = mode,
                restoreAppSettings = restoreAppSettings
            )
            res.onSuccess { summary ->
                val statsNote = if (summary.statsBucketsRestored > 0 || summary.bookCompletionsRestored > 0) {
                    ", ${summary.statsBucketsRestored} stat logs, ${summary.bookCompletionsRestored} completions"
                } else ""
                _statusMessage.value = "Restored from folder: ${summary.matchedBooks} books, ${summary.shelvesRestored} shelves, ${summary.bookmarksRestored} bookmarks, ${summary.highlightsRestored} highlights$statsNote."
            }.onFailure { err ->
                _statusMessage.value = "Restore failed: ${err.message ?: "No backup found"}"
            }
            _isWorking.value = false
        }
    }

    fun onBackupDirectorySelected(treeUri: Uri) {
        val app = getApplication<Application>()
        val persisted = runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            app.contentResolver.takePersistableUriPermission(treeUri, flags)
            true
        }.getOrDefault(false)
        preferences.setBackupDirectoryUri(treeUri.toString())
        if (preferences.backupFrequency.value == BackupFrequency.OFF) {
            preferences.setBackupFrequency(BackupFrequency.DAILY)
        }
        BackupScheduler.syncSchedule(app)
        _statusMessage.value = if (persisted) {
            "Backup folder configured."
        } else {
            "Backup folder set, but Android did not grant persistent access — automatic backups may stop after restart."
        }
    }

    fun setBackupFrequency(frequency: BackupFrequency) {
        preferences.setBackupFrequency(frequency)
        BackupScheduler.syncSchedule(getApplication())
        _statusMessage.value = if (frequency == BackupFrequency.OFF) {
            "Scheduled automatic backups turned off."
        } else {
            "Scheduled automatic backups set to ${frequency.label}."
        }
    }

    fun setBackupMaxRetainedFiles(maxFiles: Int) {
        preferences.setBackupMaxRetainedFiles(maxFiles)
    }

    fun runBackupToFolderNow() {
        val dirStr = preferences.backupDirectoryUri.value
        if (dirStr.isNullOrBlank()) {
            _statusMessage.value = "Select a backup folder first."
            return
        }
        if (_isWorking.value) return
        viewModelScope.launch {
            _isWorking.value = true
            val res = backupManager.exportBackupToDirectory(
                directoryTreeUri = Uri.parse(dirStr),
                isScheduledAutoBackup = false,
                maxRetainedFiles = preferences.backupMaxRetainedFiles.value
            )
            res.onSuccess { out ->
                _statusMessage.value = "Saved ${out.fileName} to backup folder (${out.bookCount} books, ${out.statsBucketCount} stat logs)."
            }.onFailure { err ->
                _statusMessage.value = "Folder backup failed: ${err.message ?: "Unable to write"}"
            }
            _isWorking.value = false
        }
    }

    // --- Stage 4 Integrations Configuration ---

    fun saveOpdsConfig(serverUrl: String, username: String, password: String) {
        preferences.setOpdsConfig(serverUrl, username, password)
        _statusMessage.value = "OPDS catalog settings saved."
    }

    fun saveShelfMarkConfig(serverUrl: String, apiKey: String) {
        preferences.setShelfMarkConfig(serverUrl, apiKey)
        _statusMessage.value = "ShelfMark settings saved."
    }

    fun setStoryGraphEnabled(enabled: Boolean) {
        preferences.setStoryGraphEnabled(enabled)
    }

    fun setGoodreadsEnabled(enabled: Boolean) {
        preferences.setGoodreadsEnabled(enabled)
    }

    fun setAutoPromptTrackerSyncOnFinish(enabled: Boolean) {
        preferences.setAutoPromptTrackerSyncOnFinish(enabled)
    }
}

