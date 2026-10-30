package com.librilux.app.data.local

import android.content.Context
import android.content.SharedPreferences
import com.librilux.app.domain.model.BookItem
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.ReaderSettings
import com.librilux.app.domain.model.ReaderThemeMode
import com.librilux.app.domain.model.Shelf
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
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

    companion object {
        @Volatile
        private var inMemoryLibrarySnapshot: CachedLibrarySnapshot? = null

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
    }
}
