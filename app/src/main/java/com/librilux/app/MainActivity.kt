package com.librilux.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.librilux.app.domain.model.BookItem
import com.librilux.app.ui.integrations.IntegrationsTab
import com.librilux.app.ui.integrations.IntegrationsViewModel
import com.librilux.app.ui.integrations.OpdsAndIntegrationsScreen
import com.librilux.app.ui.library.LibraryScreen
import com.librilux.app.ui.library.LibraryViewModel
import com.librilux.app.ui.reader.ReaderScreen
import com.librilux.app.ui.reader.ReaderViewModel
import com.librilux.app.ui.settings.SettingsScreen
import com.librilux.app.ui.settings.SettingsViewModel
import com.librilux.app.ui.stats.StatisticsScreen
import com.librilux.app.ui.stats.StatisticsViewModel
import com.librilux.app.ui.theme.LibriluxTheme

private sealed interface AppDestination {
    data object Library : AppDestination
    data class Reader(val bookId: Long) : AppDestination
    data class Statistics(val returnToBookId: Long? = null) : AppDestination
    data object Settings : AppDestination
    data object OpdsCatalog : AppDestination
}

class MainActivity : ComponentActivity() {

    private val libraryViewModel: LibraryViewModel by viewModels()
    private val readerViewModel: ReaderViewModel by viewModels()
    private val statisticsViewModel: StatisticsViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()
    private val integrationsViewModel: IntegrationsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            // Touch LibraryViewModel eagerly on startup so its StateFlow (SharingStarted.Eagerly)
            // warms the cached library snapshot & preloads the most recent book in the background
            remember { libraryViewModel.uiState }

            val startupBookId = remember { readerViewModel.preferences.getStartupReaderBookId() }
            var destination by remember {
                mutableStateOf<AppDestination>(
                    if (startupBookId != null) AppDestination.Reader(startupBookId) else AppDestination.Library
                )
            }

            remember(startupBookId) {
                if (startupBookId != null) {
                    readerViewModel.openBookByIdOnStartup(
                        bookId = startupBookId,
                        onMissingBook = { destination = AppDestination.Library }
                    )
                }
                true
            }

            when (destination) {
                is AppDestination.Reader -> {
                    // Isolate Reader state observation from Library state so page turns never trigger Library recompositions
                    val readerState by readerViewModel.uiState.collectAsState()
                    ReaderScreen(
                        uiState = readerState,
                        viewModel = readerViewModel,
                        onBackToLibrary = {
                            readerViewModel.onExitReaderToLibrary()
                            destination = AppDestination.Library
                        },
                        onOpenStats = {
                            val currentBookId = readerState.book?.id ?: (destination as? AppDestination.Reader)?.bookId
                            destination = AppDestination.Statistics(returnToBookId = currentBookId)
                        },
                        onOpenNextBookInSeries = { nextBook ->
                            val currentLibraryState = libraryViewModel.uiState.value
                            val allKnown = (currentLibraryState.displayedBooks +
                                currentLibraryState.activeSeriesBooks +
                                currentLibraryState.seriesGroups.flatMap { it.books } +
                                currentLibraryState.standaloneBooksInGroupedMode)
                                .distinctBy { it.id }
                            readerViewModel.openBook(nextBook, allKnown)
                            destination = AppDestination.Reader(nextBook.id)
                        }
                    )
                }

                else -> {
                    val libraryState by libraryViewModel.uiState.collectAsState()
                    val allKnownBooks: List<BookItem> = remember(
                        libraryState.displayedBooks,
                        libraryState.activeSeriesBooks,
                        libraryState.seriesGroups,
                        libraryState.standaloneBooksInGroupedMode
                    ) {
                        (libraryState.displayedBooks +
                            libraryState.activeSeriesBooks +
                            libraryState.seriesGroups.flatMap { it.books } +
                            libraryState.standaloneBooksInGroupedMode)
                            .distinctBy { it.id }
                    }

                    LibriluxTheme(darkTheme = libraryState.isDarkMode) {
                        when (destination) {
                            is AppDestination.Library -> {
                                LibraryScreen(
                                    uiState = libraryState,
                                    viewModel = libraryViewModel,
                                    onOpenReader = { book ->
                                        readerViewModel.openBook(book, allKnownBooks)
                                        destination = AppDestination.Reader(book.id)
                                    },
                                    onOpenStatistics = {
                                        destination = AppDestination.Statistics()
                                    },
                                    onOpenSettings = {
                                        destination = AppDestination.Settings
                                    },
                                    onOpenOpdsCatalog = {
                                        destination = AppDestination.OpdsCatalog
                                    }
                                )
                            }

                            is AppDestination.Statistics -> {
                                val statsDest = destination as AppDestination.Statistics
                                val statsState by statisticsViewModel.uiState.collectAsState()
                                StatisticsScreen(
                                    uiState = statsState,
                                    viewModel = statisticsViewModel,
                                    backLabel = if (statsDest.returnToBookId != null) "← Reader" else "← Library",
                                    onBackToLibrary = {
                                        val returnBookId = statsDest.returnToBookId
                                        destination = if (returnBookId != null) {
                                            AppDestination.Reader(returnBookId)
                                        } else {
                                            AppDestination.Library
                                        }
                                    }
                                )
                            }

                            is AppDestination.Settings -> {
                                val settingsState by settingsViewModel.uiState.collectAsState()
                                SettingsScreen(
                                    uiState = settingsState,
                                    viewModel = settingsViewModel,
                                    libraryViewModel = libraryViewModel,
                                    onBackToLibrary = {
                                        destination = AppDestination.Library
                                    },
                                    onOpenOpdsCatalog = {
                                        integrationsViewModel.selectTab(IntegrationsTab.OPDS)
                                        destination = AppDestination.OpdsCatalog
                                    },
                                    onOpenShelfMark = {
                                        integrationsViewModel.selectTab(IntegrationsTab.SHELFMARK)
                                        destination = AppDestination.OpdsCatalog
                                    },
                                    onOpenTrackers = {
                                        integrationsViewModel.selectTab(IntegrationsTab.TRACKERS)
                                        destination = AppDestination.OpdsCatalog
                                    }
                                )
                            }

                            is AppDestination.OpdsCatalog -> {
                                val integrationsState by integrationsViewModel.uiState.collectAsState()
                                OpdsAndIntegrationsScreen(
                                    uiState = integrationsState,
                                    viewModel = integrationsViewModel,
                                    onBackToLibrary = {
                                        destination = AppDestination.Library
                                    },
                                    onOpenSettings = {
                                        destination = AppDestination.Settings
                                    },
                                    onOpenLocalBookById = { bookId ->
                                        val book = allKnownBooks.firstOrNull { it.id == bookId }
                                        if (book != null) {
                                            readerViewModel.openBook(book, allKnownBooks)
                                            destination = AppDestination.Reader(book.id)
                                        }
                                    }
                                )
                            }

                            is AppDestination.Reader -> Unit
                        }
                    }
                }
            }
        }
    }
}
