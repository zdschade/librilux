package com.librilux.app.data.local

import android.content.Context
import android.content.SharedPreferences
import com.librilux.app.domain.model.LibraryViewMode
import com.librilux.app.domain.model.SortField
import com.librilux.app.domain.model.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight preference store backed by Android [SharedPreferences] with reactive [StateFlow]
 * streams. Avoids extra DataStore dependencies while staying fast and synchronous on startup.
 */
class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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

    fun setLibraryTreeUri(uriString: String?) {
        prefs.edit().putString(KEY_LIBRARY_TREE_URI, uriString).apply()
        _libraryTreeUri.value = uriString
    }

    fun setDarkMode(dark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_MODE, dark).apply()
        _isDarkMode.value = dark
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

    companion object {
        private const val PREFS_NAME = "librilux_preferences"
        private const val KEY_LIBRARY_TREE_URI = "library_tree_uri"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_VIEW_MODE = "library_view_mode"
        private const val KEY_SORT_FIELD = "library_sort_field"
        private const val KEY_SORT_ORDER = "library_sort_order"
        private const val KEY_GROUP_BY_SERIES = "library_group_by_series"
    }
}

