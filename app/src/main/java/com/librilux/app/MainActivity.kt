package com.librilux.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.librilux.app.ui.library.LibraryScreen
import com.librilux.app.ui.library.LibraryViewModel
import com.librilux.app.ui.placeholders.OpdsStagePlaceholderScreen
import com.librilux.app.ui.placeholders.ReaderStagePlaceholderScreen
import com.librilux.app.ui.placeholders.SettingsStagePlaceholderScreen
import com.librilux.app.ui.theme.LibriluxTheme

private sealed interface AppDestination {
    data object Library : AppDestination
    data class Reader(val bookId: Long) : AppDestination
    data object Settings : AppDestination
    data object OpdsCatalog : AppDestination
}

class MainActivity : ComponentActivity() {

    private val libraryViewModel: LibraryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val uiState by libraryViewModel.uiState.collectAsState()
            var destination by remember { mutableStateOf<AppDestination>(AppDestination.Library) }

            LibriluxTheme(darkTheme = uiState.isDarkMode) {
                when (val currentDest = destination) {
                    is AppDestination.Library -> {
                        LibraryScreen(
                            uiState = uiState,
                            viewModel = libraryViewModel,
                            onOpenReader = { book ->
                                destination = AppDestination.Reader(book.id)
                            },
                            onOpenSettings = {
                                destination = AppDestination.Settings
                            },
                            onOpenOpdsCatalog = {
                                destination = AppDestination.OpdsCatalog
                            }
                        )
                    }

                    is AppDestination.Reader -> {
                        val activeBook = (uiState.displayedBooks + uiState.activeSeriesBooks)
                            .firstOrNull { it.id == currentDest.bookId }

                        if (activeBook == null) {
                            destination = AppDestination.Library
                        } else {
                            ReaderStagePlaceholderScreen(
                                book = activeBook,
                                onUpdateProgress = { pct ->
                                    libraryViewModel.updateBookProgress(activeBook, pct)
                                },
                                onBackToLibrary = {
                                    destination = AppDestination.Library
                                }
                            )
                        }
                    }

                    is AppDestination.Settings -> {
                        SettingsStagePlaceholderScreen(
                            libraryTreeUri = uiState.libraryTreeUri,
                            isDarkMode = uiState.isDarkMode,
                            onToggleDarkMode = { libraryViewModel.toggleDarkMode() },
                            onBackToLibrary = {
                                destination = AppDestination.Library
                            }
                        )
                    }

                    is AppDestination.OpdsCatalog -> {
                        OpdsStagePlaceholderScreen(
                            onBackToLibrary = {
                                destination = AppDestination.Library
                            }
                        )
                    }
                }
            }
        }
    }
}

