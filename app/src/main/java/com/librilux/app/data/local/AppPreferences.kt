package com.librilux.app.data.local

import android.content.Context
import android.content.SharedPreferences
import com.librilux.app.data.backup.BackupFrequency
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.Shelf
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import com.librilux.app.domain.stats.StatsChartType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CachedLibrarySnapshot(
    val books: List<BookItem> = emptyList(),
    val shelves: List<Shelf> = emptyList()
)

/**
 * Lightweight preference store backed by Android [SharedPreferences] with reactive [StateFlow]
 * streams. Avoids extra DataStore dependencies while staying fast and synchronous on startup.
 */
class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _libraryTreeUri = MutableStateFlow(prefs.getString(KEY_LIBRARY_TREE_URI, null))
    val libraryTreeUri: StateFlow<String?> = _libraryTreeUri.asStateFlow()

    private val _isDarkMode = MutableStateFlow(prefs.getBoolean(KEY_DARK_MODE, true)) // Dark mode default
    val isDarkMode: StateFlow<Boolean> = _isDarkMode.asStateFlow()

    private val _viewMode = MutableStateFlow(
        runCatching {
            LibraryViewMode.valueOf(prefs.getString(KEY_VIEW_MODE, LibraryViewMode.GRID.name)!!)
        }.getOrDefault(LibraryViewMode.GRID)
    )
    val viewMode: StateFlow<LibraryViewMode> = _viewMode.asStateFlow()

    private val _sortField = MutableStateFlow(
        runCatching {
            SortField.valueOf(prefs.getString(KEY_SORT_FIELD, SortField.TITLE.name)!!)
        }.getOrDefault(SortField.TITLE)
    )
    val sortField: StateFlow<SortField> = _sortField.asStateFlow()

    private val _sortOrder = MutableStateFlow(
        runCatching {
            SortOrder.valueOf(prefs.getString(KEY_SORT_ORDER, SortOrder.ASC.name)!!)
        }.getOrDefault(SortOrder.ASC)
    )
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    private val _groupBySeries = MutableStateFlow(prefs.getBoolean(KEY_GROUP_BY_SERIES, false))
    val groupBySeries: StateFlow<Boolean> = _groupBySeries.asStateFlow()

    // Stage 3 groundwork: Reopen last active book in Reader on app startup (Default: true)
    private val _reopenLastBookOnStartup = MutableStateFlow(
        prefs.getBoolean(KEY_REOPEN_LAST_BOOK_ON_STARTUP, true)
    )
    val reopenLastBookOnStartup: StateFlow<Boolean> = _reopenLastBookOnStartup.asStateFlow()

    private val _readerSettings = MutableStateFlow(loadReaderSettings())
    val readerSettings: StateFlow<ReaderSettings> = _readerSettings.asStateFlow()

    // --- Stage 3: Data Backup & Scheduled Backup Settings ---
    private val _backupDirectoryUri = MutableStateFlow(prefs.getString(KEY_BACKUP_DIRECTORY_URI, null))
    val backupDirectoryUri: StateFlow<String?> = _backupDirectoryUri.asStateFlow()

    private val _backupFrequency = MutableStateFlow(
        runCatching {
            BackupFrequency.valueOf(prefs.getString(KEY_BACKUP_FREQUENCY, BackupFrequency.OFF.name)!!)
        }.getOrDefault(BackupFrequency.OFF)
    )
    val backupFrequency: StateFlow<BackupFrequency> = _backupFrequency.asStateFlow()

    private val _backupMaxRetainedFiles = MutableStateFlow(
        prefs.getInt(KEY_BACKUP_MAX_RETAINED, 10).coerceIn(1, 50)
    )
    val backupMaxRetainedFiles: StateFlow<Int> = _backupMaxRetainedFiles.asStateFlow()

    private val _lastBackupTimestamp = MutableStateFlow(
        prefs.getLong(KEY_LAST_BACKUP_TIMESTAMP, -1L).takeIf { it > 0L }
    )
    val lastBackupTimestamp: StateFlow<Long?> = _lastBackupTimestamp.asStateFlow()

    // Seed from lastBackupTimestamp if absent so upgrading doesn't trigger an unexpected immediate backup
    private val _lastAutoBackupTimestamp = MutableStateFlow(
        prefs.getLong(KEY_LAST_AUTO_BACKUP_TIMESTAMP, -1L).takeIf { it > 0L }
            ?: prefs.getLong(KEY_LAST_BACKUP_TIMESTAMP, -1L).takeIf { it > 0L }
    )
    val lastAutoBackupTimestamp: StateFlow<Long?> = _lastAutoBackupTimestamp.asStateFlow()

    private val _lastBackupSummary = MutableStateFlow(
        prefs.getString(KEY_LAST_BACKUP_SUMMARY, null)
    )
    val lastBackupSummary: StateFlow<String?> = _lastBackupSummary.asStateFlow()

    private val _lastBackupError = MutableStateFlow(
        prefs.getString(KEY_LAST_BACKUP_ERROR, null)
    )
    val lastBackupError: StateFlow<String?> = _lastBackupError.asStateFlow()

    // --- Stage 4 Groundwork: OPDS, ShelfMark, and Book Tracker Settings ---
    private val _opdsServerUrl = MutableStateFlow(prefs.getString(KEY_OPDS_SERVER_URL, "") ?: "")
    val opdsServerUrl: StateFlow<String> = _opdsServerUrl.asStateFlow()

    private val _opdsUsername = MutableStateFlow(prefs.getString(KEY_OPDS_USERNAME, "") ?: "")
    val opdsUsername: StateFlow<String> = _opdsUsername.asStateFlow()

    private val _opdsPassword = MutableStateFlow(prefs.getString(KEY_OPDS_PASSWORD, "") ?: "")
    val opdsPassword: StateFlow<String> = _opdsPassword.asStateFlow()

    private val _shelfMarkUrl = MutableStateFlow(prefs.getString(KEY_SHELFMARK_URL, "") ?: "")
    val shelfMarkUrl: StateFlow<String> = _shelfMarkUrl.asStateFlow()

    private val _shelfMarkApiKey = MutableStateFlow(prefs.getString(KEY_SHELFMARK_API_KEY, "") ?: "")
    val shelfMarkApiKey: StateFlow<String> = _shelfMarkApiKey.asStateFlow()

    private val _storyGraphEnabled = MutableStateFlow(prefs.getBoolean(KEY_STORYGRAPH_ENABLED, true))
    val storyGraphEnabled: StateFlow<Boolean> = _storyGraphEnabled.asStateFlow()

    private val _goodreadsEnabled = MutableStateFlow(prefs.getBoolean(KEY_GOODREADS_ENABLED, true))
    val goodreadsEnabled: StateFlow<Boolean> = _goodreadsEnabled.asStateFlow()

    private val _autoPromptTrackerSyncOnFinish = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_PROMPT_TRACKER_ON_FINISH, true)
    )
    val autoPromptTrackerSyncOnFinish: StateFlow<Boolean> = _autoPromptTrackerSyncOnFinish.asStateFlow()

    private val _statsChartType = MutableStateFlow(
        runCatching {
            StatsChartType.valueOf(prefs.getString(KEY_STATS_CHART_TYPE, StatsChartType.LINE.name)!!)
        }.getOrDefault(StatsChartType.LINE)
    )
    val statsChartType: StateFlow<StatsChartType> = _statsChartType.asStateFlow()

    private val preferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        when (key) {
            KEY_LIBRARY_TREE_URI -> _libraryTreeUri.value = sp.getString(KEY_LIBRARY_TREE_URI, null)
            KEY_DARK_MODE -> _isDarkMode.value = sp.getBoolean(KEY_DARK_MODE, true)
            KEY_VIEW_MODE -> _viewMode.value = runCatching {
                LibraryViewMode.valueOf(sp.getString(KEY_VIEW_MODE, LibraryViewMode.GRID.name)!!)
            }.getOrDefault(LibraryViewMode.GRID)
            KEY_SORT_FIELD -> _sortField.value = runCatching {
                SortField.valueOf(sp.getString(KEY_SORT_FIELD, SortField.TITLE.name)!!)
            }.getOrDefault(SortField.TITLE)
            KEY_SORT_ORDER -> _sortOrder.value = runCatching {
                SortOrder.valueOf(sp.getString(KEY_SORT_ORDER, SortOrder.ASC.name)!!)
            }.getOrDefault(SortOrder.ASC)
            KEY_GROUP_BY_SERIES -> _groupBySeries.value = sp.getBoolean(KEY_GROUP_BY_SERIES, false)
            KEY_REOPEN_LAST_BOOK_ON_STARTUP -> _reopenLastBookOnStartup.value = sp.getBoolean(KEY_REOPEN_LAST_BOOK_ON_STARTUP, true)
            KEY_READER_SETTINGS_JSON -> _readerSettings.value = loadReaderSettings()
            KEY_BACKUP_DIRECTORY_URI -> _backupDirectoryUri.value = sp.getString(KEY_BACKUP_DIRECTORY_URI, null)
            KEY_BACKUP_FREQUENCY -> _backupFrequency.value = runCatching {
                BackupFrequency.valueOf(sp.getString(KEY_BACKUP_FREQUENCY, BackupFrequency.OFF.name)!!)
            }.getOrDefault(BackupFrequency.OFF)
            KEY_BACKUP_MAX_RETAINED -> _backupMaxRetainedFiles.value = sp.getInt(KEY_BACKUP_MAX_RETAINED, 10).coerceIn(1, 50)
            KEY_LAST_BACKUP_TIMESTAMP -> _lastBackupTimestamp.value = sp.getLong(KEY_LAST_BACKUP_TIMESTAMP, -1L).takeIf { it > 0L }
            KEY_LAST_AUTO_BACKUP_TIMESTAMP -> _lastAutoBackupTimestamp.value = sp.getLong(KEY_LAST_AUTO_BACKUP_TIMESTAMP, -1L).takeIf { it > 0L }
            KEY_LAST_BACKUP_SUMMARY -> _lastBackupSummary.value = sp.getString(KEY_LAST_BACKUP_SUMMARY, null)
            KEY_LAST_BACKUP_ERROR -> _lastBackupError.value = sp.getString(KEY_LAST_BACKUP_ERROR, null)
            KEY_OPDS_SERVER_URL -> _opdsServerUrl.value = sp.getString(KEY_OPDS_SERVER_URL, "") ?: ""
            KEY_OPDS_USERNAME -> _opdsUsername.value = sp.getString(KEY_OPDS_USERNAME, "") ?: ""
            KEY_OPDS_PASSWORD -> _opdsPassword.value = sp.getString(KEY_OPDS_PASSWORD, "") ?: ""
            KEY_SHELFMARK_URL -> _shelfMarkUrl.value = sp.getString(KEY_SHELFMARK_URL, "") ?: ""
            KEY_SHELFMARK_API_KEY -> _shelfMarkApiKey.value = sp.getString(KEY_SHELFMARK_API_KEY, "") ?: ""
            KEY_STORYGRAPH_ENABLED -> _storyGraphEnabled.value = sp.getBoolean(KEY_STORYGRAPH_ENABLED, true)
            KEY_GOODREADS_ENABLED -> _goodreadsEnabled.value = sp.getBoolean(KEY_GOODREADS_ENABLED, true)
            KEY_AUTO_PROMPT_TRACKER_ON_FINISH -> _autoPromptTrackerSyncOnFinish.value = sp.getBoolean(KEY_AUTO_PROMPT_TRACKER_ON_FINISH, true)
            KEY_STATS_CHART_TYPE -> _statsChartType.value = runCatching {
                StatsChartType.valueOf(sp.getString(KEY_STATS_CHART_TYPE, StatsChartType.LINE.name)!!)
            }.getOrDefault(StatsChartType.LINE)
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    private fun loadReaderSettings(): ReaderSettings {
        val raw = prefs.getString(KEY_READER_SETTINGS_JSON, null) ?: return ReaderSettings()
        return runCatching { json.decodeFromString<ReaderSettings>(raw) }
            .getOrDefault(ReaderSettings())
    }

    fun updateReaderSettings(transform: (ReaderSettings) -> ReaderSettings) {
        val updated = transform(_readerSettings.value)
        prefs.edit().putString(KEY_READER_SETTINGS_JSON, json.encodeToString(updated)).apply()
        _readerSettings.value = updated
    }

    fun setLibraryTreeUri(uriString: String?) {
        prefs.edit().putString(KEY_LIBRARY_TREE_URI, uriString).apply()
        _libraryTreeUri.value = uriString
    }

    fun setDarkMode(dark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_MODE, dark).apply()
        _isDarkMode.value = dark
        updateReaderSettings { current ->
            val nextTheme = if (dark) {
                if (current.themeMode == ReaderThemeMode.LIGHT || current.themeMode == ReaderThemeMode.SEPIA) {
                    ReaderThemeMode.DARK
                } else current.themeMode
            } else {
                if (current.themeMode == ReaderThemeMode.DARK || current.themeMode == ReaderThemeMode.OLED) {
                    ReaderThemeMode.LIGHT
                } else current.themeMode
            }
            current.copy(themeMode = nextTheme)
        }
    }

    fun setViewMode(mode: LibraryViewMode) {
        prefs.edit().putString(KEY_VIEW_MODE, mode.name).apply()
        _viewMode.value = mode
    }

    fun setSortField(field: SortField) {
        prefs.edit().putString(KEY_SORT_FIELD, field.name).apply()
        _sortField.value = field
    }

    fun setSortOrder(order: SortOrder) {
        prefs.edit().putString(KEY_SORT_ORDER, order.name).apply()
        _sortOrder.value = order
    }

    fun setGroupBySeries(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GROUP_BY_SERIES, enabled).apply()
        _groupBySeries.value = enabled
    }

    fun setReopenLastBookOnStartup(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REOPEN_LAST_BOOK_ON_STARTUP, enabled).apply()
        _reopenLastBookOnStartup.value = enabled
    }

    fun setBackupDirectoryUri(uriString: String?) {
        prefs.edit().putString(KEY_BACKUP_DIRECTORY_URI, uriString).apply()
        _backupDirectoryUri.value = uriString
    }

    fun setBackupFrequency(frequency: BackupFrequency) {
        prefs.edit().putString(KEY_BACKUP_FREQUENCY, frequency.name).apply()
        _backupFrequency.value = frequency
    }

    fun setBackupMaxRetainedFiles(maxFiles: Int) {
        val clamped = maxFiles.coerceIn(1, 50)
        prefs.edit().putInt(KEY_BACKUP_MAX_RETAINED, clamped).apply()
        _backupMaxRetainedFiles.value = clamped
    }

    fun recordBackupSuccess(
        timestampMs: Long,
        summary: String,
        isAutoBackup: Boolean = false
    ) {
        val editor = prefs.edit()
            .putLong(KEY_LAST_BACKUP_TIMESTAMP, timestampMs)
            .putString(KEY_LAST_BACKUP_SUMMARY, summary)
            .remove(KEY_LAST_BACKUP_ERROR)
        if (isAutoBackup) {
            editor.putLong(KEY_LAST_AUTO_BACKUP_TIMESTAMP, timestampMs)
            _lastAutoBackupTimestamp.value = timestampMs
        }
        editor.apply()
        _lastBackupTimestamp.value = timestampMs
        _lastBackupSummary.value = summary
        _lastBackupError.value = null
    }

    fun recordBackupFailure(errorMessage: String) {
        val clean = errorMessage.trim().ifEmpty { "Backup failed." }
        prefs.edit().putString(KEY_LAST_BACKUP_ERROR, clean).apply()
        _lastBackupError.value = clean
    }

    fun setOpdsConfig(serverUrl: String, username: String, password: String) {
        val cleanUrl = serverUrl.trim()
        val cleanUser = username.trim()
        prefs.edit()
            .putString(KEY_OPDS_SERVER_URL, cleanUrl)
            .putString(KEY_OPDS_USERNAME, cleanUser)
            .putString(KEY_OPDS_PASSWORD, password)
            .apply()
        _opdsServerUrl.value = cleanUrl
        _opdsUsername.value = cleanUser
        _opdsPassword.value = password
    }

    fun setShelfMarkConfig(serverUrl: String, apiKey: String) {
        val cleanUrl = serverUrl.trim()
        val cleanKey = apiKey.trim()
        prefs.edit()
            .putString(KEY_SHELFMARK_URL, cleanUrl)
            .putString(KEY_SHELFMARK_API_KEY, cleanKey)
            .apply()
        _shelfMarkUrl.value = cleanUrl
        _shelfMarkApiKey.value = cleanKey
    }

    fun setStoryGraphEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STORYGRAPH_ENABLED, enabled).apply()
        _storyGraphEnabled.value = enabled
    }

    fun setGoodreadsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GOODREADS_ENABLED, enabled).apply()
        _goodreadsEnabled.value = enabled
    }

    fun setAutoPromptTrackerSyncOnFinish(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_PROMPT_TRACKER_ON_FINISH, enabled).apply()
        _autoPromptTrackerSyncOnFinish.value = enabled
    }

    fun setStatsChartType(chartType: StatsChartType) {
        prefs.edit().putString(KEY_STATS_CHART_TYPE, chartType.name).apply()
        _statsChartType.value = chartType
    }

    /**
     * Records the currently open book ID when the user enters the Reader, or `null` when
     * the user navigates back to the Library.
     */
    fun setLastOpenBookId(bookId: Long?) {
        prefs.edit().putLong(KEY_LAST_OPEN_BOOK_ID, bookId ?: -1L).apply()
    }

    /**
     * Returns the book ID to automatically reopen in the Reader on cold launch if
     * [reopenLastBookOnStartup] is enabled and the user was in the Reader when the app closed.
     */
    fun getStartupReaderBookId(): Long? {
        if (!_reopenLastBookOnStartup.value) return null
        val id = prefs.getLong(KEY_LAST_OPEN_BOOK_ID, -1L)
        return if (id > 0L) id else null
    }

    /**
     * Loads the cached library snapshot (`books` and `shelves`) synchronously for zero-latency
     * initial rendering while Room queries refresh in the background.
     */
    fun loadCachedLibrarySnapshot(): CachedLibrarySnapshot? {
        inMemoryLibrarySnapshot?.let { return it }
        val raw = prefs.getString(KEY_CACHED_LIBRARY_SNAPSHOT_JSON, null) ?: return null
        val decoded = runCatching { json.decodeFromString<CachedLibrarySnapshot>(raw) }.getOrNull()
        if (decoded != null) {
            inMemoryLibrarySnapshot = decoded
        }
        return decoded
    }

    /**
     * Updates the cached library snapshot in memory and in [SharedPreferences].
     */
    fun saveCachedLibrarySnapshot(books: List<BookItem>, shelves: List<Shelf>) {
        val snapshot = CachedLibrarySnapshot(books = books, shelves = shelves)
        inMemoryLibrarySnapshot = snapshot
        runCatching {
            prefs.edit().putString(KEY_CACHED_LIBRARY_SNAPSHOT_JSON, json.encodeToString(snapshot)).apply()
        }
    }

    /**
     * Clears the in-memory and persisted library snapshot (e.g. after a backup restore)
     * so stale cached reading progress cannot overwrite freshly restored Room data.
     */
    fun clearCachedLibrarySnapshot() {
        inMemoryLibrarySnapshot = null
        prefs.edit().remove(KEY_CACHED_LIBRARY_SNAPSHOT_JSON).apply()
    }

    fun notifyBackupRestored() {
        clearCachedLibrarySnapshot()
        backupRestoreGeneration.incrementAndGet()
    }

    fun currentBackupRestoreGeneration(): Long = backupRestoreGeneration.get()

    companion object {
        @Volatile
        private var inMemoryLibrarySnapshot: CachedLibrarySnapshot? = null

        private val backupRestoreGeneration = java.util.concurrent.atomic.AtomicLong(0L)

        private const val PREFS_NAME = "librilux_preferences"
        private const val KEY_LIBRARY_TREE_URI = "library_tree_uri"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_VIEW_MODE = "library_view_mode"
        private const val KEY_SORT_FIELD = "library_sort_field"
        private const val KEY_SORT_ORDER = "library_sort_order"
        private const val KEY_GROUP_BY_SERIES = "library_group_by_series"
        private const val KEY_REOPEN_LAST_BOOK_ON_STARTUP = "reopen_last_book_on_startup"
        private const val KEY_LAST_OPEN_BOOK_ID = "last_open_book_id"
        private const val KEY_READER_SETTINGS_JSON = "reader_settings_json"
        private const val KEY_CACHED_LIBRARY_SNAPSHOT_JSON = "cached_library_snapshot_json"
        private const val KEY_BACKUP_DIRECTORY_URI = "backup_directory_uri"
        private const val KEY_BACKUP_FREQUENCY = "backup_frequency"
        private const val KEY_BACKUP_MAX_RETAINED = "backup_max_retained_files"
        private const val KEY_LAST_BACKUP_TIMESTAMP = "last_backup_timestamp"
        private const val KEY_LAST_AUTO_BACKUP_TIMESTAMP = "last_auto_backup_timestamp"
        private const val KEY_LAST_BACKUP_SUMMARY = "last_backup_summary"
        private const val KEY_LAST_BACKUP_ERROR = "last_backup_error"
        private const val KEY_OPDS_SERVER_URL = "opds_server_url"
        private const val KEY_OPDS_USERNAME = "opds_username"
        private const val KEY_OPDS_PASSWORD = "opds_password"
        private const val KEY_SHELFMARK_URL = "shelfmark_url"
        private const val KEY_SHELFMARK_API_KEY = "shelfmark_api_key"
        private const val KEY_STORYGRAPH_ENABLED = "storygraph_enabled"
        private const val KEY_GOODREADS_ENABLED = "goodreads_enabled"
        private const val KEY_AUTO_PROMPT_TRACKER_ON_FINISH = "auto_prompt_tracker_on_finish"
        private const val KEY_STATS_CHART_TYPE = "stats_chart_type"
    }
}
