package com.librilux.app.ui.integrations

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.librilux.app.data.integrations.OpdsAcquisitionLink
import com.librilux.app.data.integrations.OpdsBreadcrumb
import com.librilux.app.data.integrations.OpdsClient
import com.librilux.app.data.integrations.OpdsNavigationItem
import com.librilux.app.data.integrations.OpdsPublicationItem
import com.librilux.app.data.integrations.ShelfMarkAndTrackersManager
import com.librilux.app.data.integrations.ShelfMarkRequestItem
import com.librilux.app.data.integrations.TrackerReadingStatus
import com.librilux.app.ui.theme.DotMatrixDivider
import com.librilux.app.ui.theme.IndustrialButton
import com.librilux.app.ui.theme.IndustrialConfirmDialog
import com.librilux.app.ui.theme.LibriluxTheme
import com.librilux.app.ui.theme.LogoPlaceholder
import com.librilux.app.ui.theme.PhosphorGreen
import com.librilux.app.ui.theme.TechnicalBadge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun OpdsAndIntegrationsScreen(
    uiState: IntegrationsUiState,
    viewModel: IntegrationsViewModel,
    onBackToLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLocalBookById: (Long) -> Unit
) {
    val colors = LibriluxTheme.colors
    val context = LocalContext.current

    var showOpdsConfigModal by remember { mutableStateOf(false) }
    var showShelfMarkConfigModal by remember { mutableStateOf(false) }

    // CSV Import & Export SAF Launchers
    val importCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importTrackerCsv(uri)
        }
    }

    val exportStoryGraphLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportTrackerCsv(uri, forStoryGraph = true)
        }
    }

    val exportGoodreadsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportTrackerCsv(uri, forStoryGraph = false)
        }
    }

    BackHandler {
        if (uiState.activeTab == IntegrationsTab.OPDS && viewModel.navigateBreadcrumbUp()) {
            // Handled by stepping up in OPDS catalog breadcrumbs
        } else {
            onBackToLibrary()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        // Top Industrial Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LogoPlaceholder()

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IndustrialButton(
                        text = "CFG",
                        onClick = onOpenSettings,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    )
                    IndustrialButton(
                        text = "LIBRARY",
                        isPrimary = true,
                        onClick = onBackToLibrary,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // 3-Tab Switcher: OPDS Catalog | ShelfMark | Trackers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IntegrationsTab.entries.forEach { tab ->
                    val selected = uiState.activeTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (selected) colors.accentOrange else colors.surfaceElevated,
                                RoundedCornerShape(2.dp)
                            )
                            .border(
                                1.dp,
                                if (selected) colors.accentOrange else colors.gridLine,
                                RoundedCornerShape(2.dp)
                            )
                            .clickable { viewModel.selectTab(tab) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label.uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) Color.White else colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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

        // Status Banner (Download progress, CSV import summary, or errors)
        if (!uiState.statusMessage.isNullOrBlank()) {
            val bannerColor = if (uiState.isStatusError) colors.accentRed else colors.accentOrange
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bannerColor.copy(alpha = 0.14f))
                    .border(1.dp, bannerColor)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = uiState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "DISMISS",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = bannerColor,
                    modifier = Modifier.clickable { viewModel.clearStatusMessage() }
                )
            }
        }

        // Main Tab Content
        when (uiState.activeTab) {
            IntegrationsTab.OPDS -> {
                OpdsCatalogTabContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    onOpenServerConfig = { showOpdsConfigModal = true },
                    onOpenLocalBookById = onOpenLocalBookById
                )
            }
            IntegrationsTab.SHELFMARK -> {
                ShelfMarkTabContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    onOpenServerConfig = { showShelfMarkConfigModal = true },
                    onOpenExternalUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    }
                )
            }
            IntegrationsTab.TRACKERS -> {
                TrackersTabContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    onImportCsv = {
                        importCsvLauncher.launch(
                            arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")
                        )
                    },
                    onExportStoryGraphCsv = {
                        exportStoryGraphLauncher.launch(
                            ShelfMarkAndTrackersManager.defaultCsvExportFileName(forStoryGraph = true)
                        )
                    },
                    onExportGoodreadsCsv = {
                        exportGoodreadsLauncher.launch(
                            ShelfMarkAndTrackersManager.defaultCsvExportFileName(forStoryGraph = false)
                        )
                    },
                    onOpenExternalUrl = { url ->
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    }
                )
            }
        }
    }

    if (showOpdsConfigModal) {
        OpdsConnectionConfigDialog(
            initialUrl = uiState.opdsServerUrl,
            initialUsername = uiState.opdsUsername,
            initialPassword = uiState.opdsPassword,
            onDismiss = { showOpdsConfigModal = false },
            onSave = { url, user, pass ->
                viewModel.saveOpdsConnectionSettings(url, user, pass)
                showOpdsConfigModal = false
            }
        )
    }

    if (showShelfMarkConfigModal) {
        ShelfMarkConnectionConfigDialog(
            initialUrl = uiState.shelfMarkUrl,
            initialApiKey = uiState.shelfMarkApiKey,
            onDismiss = { showShelfMarkConfigModal = false },
            onSave = { url, key ->
                viewModel.saveShelfMarkSettings(url, key)
                showShelfMarkConfigModal = false
            }
        )
    }
}

// ============================================================================
// TAB 1: OPDS 1.2 / 2.0 CATALOG BROWSER & DOWNLOADER
// ============================================================================

@Composable
private fun OpdsCatalogTabContent(
    uiState: IntegrationsUiState,
    viewModel: IntegrationsViewModel,
    onOpenServerConfig: () -> Unit,
    onOpenLocalBookById: (Long) -> Unit
) {
    val colors = LibriluxTheme.colors

    Column(modifier = Modifier.fillMaxSize()) {
        // Search & Action Controls Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IndustrialInputBox(
                    value = uiState.opdsSearchQuery,
                    onValueChange = viewModel::updateOpdsSearchQuery,
                    placeholder = "Search OPDS catalog...",
                    modifier = Modifier.weight(1f),
                    imeAction = ImeAction.Search,
                    onImeAction = { viewModel.executeOpdsSearch() }
                )
                IndustrialButton(
                    text = "FIND",
                    isPrimary = true,
                    onClick = { viewModel.executeOpdsSearch() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
                )
                IndustrialButton(
                    text = "SERVER",
                    onClick = onOpenServerConfig,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                )
                IndustrialButton(
                    text = "SYNC",
                    onClick = { viewModel.loadRootCatalog() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                )
            }

            // Breadcrumbs trail
            if (uiState.breadcrumbs.isNotEmpty()) {
                OpdsBreadcrumbBar(
                    breadcrumbs = uiState.breadcrumbs,
                    onSelectBreadcrumb = viewModel::navigateToBreadcrumb
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.gridLine)
        )

        when {
            uiState.opdsServerUrl.isBlank() -> {
                OpdsQuickSetupCard(
                    onSaveConnection = { url, user, pass ->
                        viewModel.saveOpdsConnectionSettings(url, user, pass)
                    }
                )
            }

            uiState.isLoadingFeed -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = colors.accentOrange,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "Loading OPDS feed...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted
                        )
                    }
                }
            }

            uiState.opdsErrorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface, RoundedCornerShape(2.dp))
                            .border(1.dp, colors.accentRed, RoundedCornerShape(2.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Connection Issue",
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.inkPrimary
                            )
                            TechnicalBadge(text = "OPDS", alert = true)
                        }
                        Text(
                            text = uiState.opdsErrorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IndustrialButton(
                                text = "Retry",
                                isPrimary = true,
                                onClick = { viewModel.loadRootCatalog() }
                            )
                            IndustrialButton(
                                text = "Edit Server Settings",
                                onClick = onOpenServerConfig
                            )
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Navigation subsections (Catalogs, Shelves, Authors, Series)
                    if (uiState.navigationItems.isNotEmpty()) {
                        item {
                            Text(
                                text = "CATEGORIES (${uiState.navigationItems.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkMuted
                            )
                        }
                        items(
                            items = uiState.navigationItems,
                            key = { "nav_${it.id}_${it.href}" }
                        ) { navItem ->
                            OpdsNavigationRow(
                                item = navItem,
                                onClick = { viewModel.openNavigationItem(navItem) }
                            )
                        }
                    }

                    // Publications (Downloadable Books)
                    if (uiState.publications.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "BOOKS (${uiState.publications.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkMuted
                            )
                        }
                        items(
                            items = uiState.publications,
                            key = { "pub_${it.id}_${it.title}_${it.author}" }
                        ) { pub ->
                            val matchingLocalId = viewModel.findMatchingLocalBookId(pub)
                            OpdsPublicationCard(
                                pub = pub,
                                username = uiState.opdsUsername,
                                password = uiState.opdsPassword,
                                matchingLocalBookId = matchingLocalId,
                                downloadingKeys = uiState.downloadingKeys,
                                downloadedBytesByKey = uiState.downloadedBytesByKey,
                                onDownloadFormat = { link ->
                                    viewModel.downloadOpdsPublication(pub, link)
                                },
                                onOpenSubsection = {
                                    viewModel.openPublicationSubsection(pub)
                                },
                                onOpenLocalBook = { bookId ->
                                    onOpenLocalBookById(bookId)
                                }
                            )
                        }
                    }

                    // Empty feed or search result fallback with ShelfMark shortcut
                    if (uiState.navigationItems.isEmpty() && uiState.publications.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surface, RoundedCornerShape(2.dp))
                                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "No books found in this feed.",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.inkPrimary
                                )
                                if (uiState.opdsSearchQuery.isNotBlank()) {
                                    Text(
                                        text = "Can't find \"${uiState.opdsSearchQuery}\" in your catalog? Request it via ShelfMark.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkMuted
                                    )
                                    IndustrialButton(
                                        text = "Request \"${uiState.opdsSearchQuery}\" on ShelfMark",
                                        isPrimary = true,
                                        onClick = {
                                            viewModel.prefillAndOpenShelfMarkRequest(
                                                title = uiState.opdsSearchQuery
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Pagination ("Load More")
                    if (!uiState.nextPageUrl.isNullOrBlank()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                IndustrialButton(
                                    text = if (uiState.isLoadingMore) "Loading More..." else "Load Next Page",
                                    isPrimary = true,
                                    enabled = !uiState.isLoadingMore,
                                    onClick = { viewModel.loadNextPage() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpdsBreadcrumbBar(
    breadcrumbs: List<OpdsBreadcrumb>,
    onSelectBreadcrumb: (Int) -> Unit
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        breadcrumbs.forEachIndexed { index, crumb ->
            val isLast = index == breadcrumbs.lastIndex
            Text(
                text = crumb.title.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal
                ),
                color = if (isLast) colors.accentOrange else colors.inkMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(2.dp))
                    .clickable(enabled = !isLast) { onSelectBreadcrumb(index) }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
            if (!isLast) {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.gridLine
                )
            }
        }
    }
}

@Composable
private fun OpdsNavigationRow(
    item: OpdsNavigationItem,
    onClick: () -> Unit
) {
    val colors = LibriluxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary
            )
            if (!item.subtitle.isNullOrBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        TechnicalBadge(text = "OPEN ->")
    }
}

@Composable
private fun OpdsPublicationCard(
    pub: OpdsPublicationItem,
    username: String,
    password: String,
    matchingLocalBookId: Long?,
    downloadingKeys: Set<String>,
    downloadedBytesByKey: Map<String, Long>,
    onDownloadFormat: (OpdsAcquisitionLink) -> Unit,
    onOpenSubsection: () -> Unit,
    onOpenLocalBook: (Long) -> Unit
) {
    val colors = LibriluxTheme.colors
    var expandedSummary by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            // Remote OPDS Cover Thumbnail (strictly in-memory LruCache)
            OpdsRemoteCoverThumbnail(
                coverUrl = pub.coverUrl,
                title = pub.title,
                username = username,
                password = password,
                modifier = Modifier
                    .width(66.dp)
                    .height(96.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (matchingLocalBookId != null) {
                        Box(
                            modifier = Modifier
                                .background(PhosphorGreen.copy(alpha = 0.16f), RoundedCornerShape(2.dp))
                                .border(1.dp, PhosphorGreen, RoundedCornerShape(2.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "IN LIBRARY",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp
                                ),
                                color = PhosphorGreen
                            )
                        }
                    }

                    if (!pub.seriesName.isNullOrBlank()) {
                        val idxStr = pub.seriesIndex?.let {
                            if (it % 1.0 == 0.0) "#${it.toInt()}" else "#$it"
                        } ?: ""
                        TechnicalBadge(
                            text = "${pub.seriesName} $idxStr".trim(),
                            accent = true
                        )
                    }
                }

                Text(
                    text = pub.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = pub.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!pub.releaseDate.isNullOrBlank()) {
                    Text(
                        text = pub.releaseDate,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = colors.inkMuted
                    )
                }

                if (!pub.summary.isNullOrBlank()) {
                    Text(
                        text = pub.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted,
                        maxLines = if (expandedSummary) 12 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { expandedSummary = !expandedSummary }
                    )
                }
            }
        }

        DotMatrixDivider()

        // Download / Open Action Buttons Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (matchingLocalBookId != null) {
                IndustrialButton(
                    text = "Open in Reader",
                    isPrimary = true,
                    onClick = { onOpenLocalBook(matchingLocalBookId) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            pub.acquisitions.forEach { link ->
                val key = "${pub.id}|${link.format.name}"
                val isDownloading = key in downloadingKeys
                val bytesCopied = downloadedBytesByKey[key] ?: 0L
                val kbLabel = if (bytesCopied > 0L) {
                    val mb = bytesCopied / (1024f * 1024f)
                    if (mb >= 1f) "%.1f MB".format(Locale.US, mb) else "${bytesCopied / 1024} KB"
                } else ""

                IndustrialButton(
                    text = if (isDownloading) {
                        "DL $kbLabel".trim()
                    } else {
                        "+ ${link.label}"
                    },
                    isPrimary = matchingLocalBookId == null && link == pub.acquisitions.firstOrNull(),
                    enabled = !isDownloading,
                    onClick = { onDownloadFormat(link) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (pub.acquisitions.isEmpty() && pub.subsectionHref != null) {
                IndustrialButton(
                    text = "View Details ->",
                    onClick = onOpenSubsection,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun OpdsRemoteCoverThumbnail(
    coverUrl: String?,
    title: String,
    username: String,
    password: String,
    modifier: Modifier = Modifier
) {
    val colors = LibriluxTheme.colors
    var bitmap by remember(coverUrl) {
        mutableStateOf(coverUrl?.let { OpdsClient.getCachedCoverBitmap(it) })
    }

    LaunchedEffect(coverUrl, username, password) {
        if (bitmap == null && !coverUrl.isNullOrBlank()) {
            bitmap = OpdsClient.fetchCoverBitmap(coverUrl, username, password)
        }
    }

    Box(
        modifier = modifier
            .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "OPDS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.sp
                    ),
                    color = colors.accentOrange
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun OpdsQuickSetupCard(
    onSaveConnection: (url: String, username: String, password: String) -> Unit
) {
    val colors = LibriluxTheme.colors
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Connect OPDS Catalog",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary
            )
            TechnicalBadge(text = "OPDS 1.2 / 2.0", accent = true)
        }

        Text(
            text = "Connect to Calibre-Web, Kavita, Komga, or any OPDS catalog. Books download directly into <LibraryRoot>/<Author>/<Title>/ inside your Book Storage Directory.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkMuted
        )

        DotMatrixDivider()

        Text(
            text = "Server URL (e.g. http://192.168.1.50:8083/opds)",
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkMuted
        )
        IndustrialInputBox(
            value = url,
            onValueChange = { url = it },
            placeholder = "http://calibre-web.local:8083/opds"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Username (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "Username"
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Password (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "Password",
                    isPassword = true
                )
            }
        }

        IndustrialButton(
            text = "Connect Catalog",
            isPrimary = true,
            enabled = url.isNotBlank(),
            onClick = { onSaveConnection(url, username, password) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ============================================================================
// TAB 2: SHELFMARK BOOK REQUESTS
// ============================================================================

@Composable
private fun ShelfMarkTabContent(
    uiState: IntegrationsUiState,
    viewModel: IntegrationsViewModel,
    onOpenServerConfig: () -> Unit,
    onOpenExternalUrl: (String) -> Unit
) {
    val colors = LibriluxTheme.colors
    val formats = listOf("EPUB", "AZW3", "MOBI", "PDF")
    var requestPendingDelete by remember { mutableStateOf<ShelfMarkRequestItem?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Server status bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ShelfMark Endpoint",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkMuted
                    )
                    Text(
                        text = uiState.shelfMarkUrl.ifBlank { "Not configured — tap Server to set URL" },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (uiState.shelfMarkUrl.isBlank()) colors.accentOrange else colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                IndustrialButton(
                    text = "SERVER",
                    onClick = onOpenServerConfig,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Request A Book Form
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Request a Book",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    TechnicalBadge(text = "SHELFMARK", accent = true)
                }

                DotMatrixDivider()

                Text(
                    text = "Book Title *",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = uiState.requestDraftTitle,
                    onValueChange = { viewModel.updateShelfMarkDraft(title = it) },
                    placeholder = "Enter book title"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Author",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted
                        )
                        IndustrialInputBox(
                            value = uiState.requestDraftAuthor,
                            onValueChange = { viewModel.updateShelfMarkDraft(author = it) },
                            placeholder = "Author name"
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "ISBN / Goodreads ID",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkMuted
                        )
                        IndustrialInputBox(
                            value = uiState.requestDraftIsbn,
                            onValueChange = { viewModel.updateShelfMarkDraft(isbn = it) },
                            placeholder = "Optional"
                        )
                    }
                }

                Text(
                    text = "Preferred Format",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    formats.forEach { fmt ->
                        val selected = uiState.requestDraftFormat.equals(fmt, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (selected) colors.accentOrange else colors.surfaceElevated,
                                    RoundedCornerShape(2.dp)
                                )
                                .border(
                                    1.dp,
                                    if (selected) colors.accentOrange else colors.gridLine,
                                    RoundedCornerShape(2.dp)
                                )
                                .clickable { viewModel.updateShelfMarkDraft(format = fmt) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = fmt,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) Color.White else colors.inkPrimary
                            )
                        }
                    }
                }

                Text(
                    text = "Notes (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = uiState.requestDraftNotes,
                    onValueChange = { viewModel.updateShelfMarkDraft(notes = it) },
                    placeholder = "Edition preference, series info, etc."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialButton(
                        text = if (uiState.isSubmittingRequest) "Submitting..." else "Submit Book Request",
                        isPrimary = true,
                        enabled = !uiState.isSubmittingRequest && uiState.requestDraftTitle.isNotBlank(),
                        onClick = { viewModel.submitShelfMarkRequest() },
                        modifier = Modifier.weight(1f)
                    )
                    if (uiState.shelfMarkUrl.isNotBlank()) {
                        IndustrialButton(
                            text = "Open Web UI ↗",
                            onClick = {
                                val q = "${uiState.requestDraftTitle} ${uiState.requestDraftAuthor}".trim()
                                val webUrl = ShelfMarkAndTrackersManager.buildShelfMarkWebUrl(
                                    uiState.shelfMarkUrl,
                                    q
                                )
                                if (webUrl.isNotBlank()) onOpenExternalUrl(webUrl)
                            }
                        )
                    }
                }
            }
        }

        // Request History
        if (uiState.shelfMarkHistory.isNotEmpty()) {
            item {
                Text(
                    text = "REQUEST HISTORY (${uiState.shelfMarkHistory.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
            }
            items(
                items = uiState.shelfMarkHistory,
                key = { it.id }
            ) { req ->
                ShelfMarkHistoryRow(
                    item = req,
                    onDelete = { requestPendingDelete = req }
                )
            }
        }
    }

    val pendingReq = requestPendingDelete
    if (pendingReq != null) {
        IndustrialConfirmDialog(
            title = "Delete Request",
            message = "Remove this request from your local history? This cannot be undone.",
            confirmLabel = "Delete",
            onDismiss = { requestPendingDelete = null },
            onConfirm = {
                viewModel.deleteShelfMarkRequestHistoryItem(pendingReq.id)
                requestPendingDelete = null
            },
            previewContent = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
                        .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TechnicalBadge(text = pendingReq.preferredFormat, accent = true)
                            TechnicalBadge(text = pendingReq.status)
                        }
                        Text(
                            text = pendingReq.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.inkPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (pendingReq.author.isNotBlank()) {
                            Text(
                                text = pendingReq.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun ShelfMarkHistoryRow(
    item: ShelfMarkRequestItem,
    onDelete: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val dateStr = remember(item.requestedAt) {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(item.requestedAt))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TechnicalBadge(text = item.preferredFormat, accent = true)
                TechnicalBadge(text = item.status)
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.inkMuted
                )
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.inkPrimary
            )
            Text(
                text = item.author,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted
            )
            if (item.notes.isNotBlank()) {
                Text(
                    text = item.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted
                )
            }
        }

        IndustrialButton(
            text = "DEL",
            onClick = onDelete,
            isDestructive = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

// ============================================================================
// TAB 3: STORYGRAPH & GOODREADS TRACKERS (CSV IMPORT/EXPORT + PER-BOOK SYNC)
// ============================================================================

@Composable
private fun TrackersTabContent(
    uiState: IntegrationsUiState,
    viewModel: IntegrationsViewModel,
    onImportCsv: () -> Unit,
    onExportStoryGraphCsv: () -> Unit,
    onExportGoodreadsCsv: () -> Unit,
    onOpenExternalUrl: (String) -> Unit
) {
    val colors = LibriluxTheme.colors

    val filteredBooks = remember(
        uiState.localTrackerBooks,
        uiState.trackerFilterQuery,
        uiState.trackerStatusFilter
    ) {
        val q = uiState.trackerFilterQuery.trim()
        uiState.localTrackerBooks.filter { item ->
            val matchesStatus = uiState.trackerStatusFilter == null || item.status == uiState.trackerStatusFilter
            val matchesQuery = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.author.contains(q, ignoreCase = true) ||
                (item.seriesName?.contains(q, ignoreCase = true) == true)
            matchesStatus && matchesQuery
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // CSV Import & Export Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "StoryGraph & Goodreads Sync",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.inkPrimary
                    )
                    TechnicalBadge(text = "CSV SYNC", accent = true)
                }

                Text(
                    text = "Import your Goodreads or StoryGraph CSV export to sync read statuses, star ratings, reviews, and custom shelves with your local books. Export your Librilux reading progress back to either platform at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted
                )

                DotMatrixDivider()

                IndustrialButton(
                    text = if (uiState.isProcessingCsv) "Processing CSV..." else "Import Goodreads / StoryGraph CSV",
                    isPrimary = true,
                    enabled = !uiState.isProcessingCsv,
                    onClick = onImportCsv,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IndustrialButton(
                        text = "Export StoryGraph CSV",
                        enabled = !uiState.isProcessingCsv,
                        onClick = onExportStoryGraphCsv,
                        modifier = Modifier.weight(1f)
                    )
                    IndustrialButton(
                        text = "Export Goodreads CSV",
                        enabled = !uiState.isProcessingCsv,
                        onClick = onExportGoodreadsCsv,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Filter & Search Header for Local Books
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, RoundedCornerShape(2.dp))
                    .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "LIBRARY READING STATUS & RATINGS (${filteredBooks.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )

                IndustrialInputBox(
                    value = uiState.trackerFilterQuery,
                    onValueChange = viewModel::updateTrackerFilterQuery,
                    placeholder = "Filter library books..."
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val statuses: List<Pair<String, TrackerReadingStatus?>> = listOf(
                        "ALL" to null,
                        "TO READ" to TrackerReadingStatus.TO_READ,
                        "READING" to TrackerReadingStatus.CURRENTLY_READING,
                        "READ" to TrackerReadingStatus.READ
                    )
                    statuses.forEach { (label, statusVal) ->
                        val selected = uiState.trackerStatusFilter == statusVal
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (selected) colors.accentOrange else colors.surfaceElevated,
                                    RoundedCornerShape(2.dp)
                                )
                                .border(
                                    1.dp,
                                    if (selected) colors.accentOrange else colors.gridLine,
                                    RoundedCornerShape(2.dp)
                                )
                                .clickable { viewModel.updateTrackerStatusFilter(statusVal) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) Color.White else colors.inkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Per-Book Status, Star Rating, and External Tracker Links
        items(
            items = filteredBooks,
            key = { "tracker_book_${it.bookId}" }
        ) { item ->
            TrackerBookRowCard(
                item = item,
                onStatusSelected = { newStatus ->
                    viewModel.updateBookTrackerStatusAndRating(
                        bookId = item.bookId,
                        status = newStatus,
                        starRating = item.starRating,
                        reviewText = item.reviewText
                    )
                },
                onRatingSelected = { newRating ->
                    viewModel.updateBookTrackerStatusAndRating(
                        bookId = item.bookId,
                        status = item.status,
                        starRating = newRating,
                        reviewText = item.reviewText
                    )
                },
                onOpenStoryGraph = {
                    onOpenExternalUrl(
                        ShelfMarkAndTrackersManager.buildStoryGraphSearchUrl(item.title, item.author)
                    )
                },
                onOpenGoodreads = {
                    onOpenExternalUrl(
                        ShelfMarkAndTrackersManager.buildGoodreadsSearchUrl(item.title, item.author)
                    )
                }
            )
        }
    }
}

@Composable
private fun TrackerBookRowCard(
    item: LocalTrackerBookItem,
    onStatusSelected: (TrackerReadingStatus) -> Unit,
    onRatingSelected: (Float) -> Unit,
    onOpenStoryGraph: () -> Unit,
    onOpenGoodreads: () -> Unit
) {
    val colors = LibriluxTheme.colors
    val currentStars = (item.starRating ?: 0f).toInt().coerceIn(0, 5)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TechnicalBadge(
                text = "${item.progressPercent.toInt()}%",
                accent = item.progressPercent > 0f
            )
        }

        // Status chips + 5-star rating bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TrackerReadingStatus.entries.forEach { st ->
                    val active = item.status == st
                    val shortLabel = when (st) {
                        TrackerReadingStatus.TO_READ -> "TO READ"
                        TrackerReadingStatus.CURRENTLY_READING -> "READING"
                        TrackerReadingStatus.READ -> "READ"
                    }
                    Box(
                        modifier = Modifier
                            .background(
                                if (active) colors.accentOrange else colors.surfaceElevated,
                                RoundedCornerShape(2.dp)
                            )
                            .border(
                                1.dp,
                                if (active) colors.accentOrange else colors.gridLine,
                                RoundedCornerShape(2.dp)
                            )
                            .clickable { onStatusSelected(st) }
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = shortLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 9.sp
                            ),
                            color = if (active) Color.White else colors.inkMuted
                        )
                    }
                }
            }

            // Star Rating Selector (1..5 stars)
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (star in 1..5) {
                    val filled = star <= currentStars
                    Text(
                        text = if (filled) "★" else "☆",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (filled) colors.accentOrange else colors.inkMuted,
                        modifier = Modifier
                            .clickable { onRatingSelected(star.toFloat()) }
                            .padding(horizontal = 2.dp)
                    )
                }
            }
        }

        // Quick web lookup links
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "STORYGRAPH ↗",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.inkMuted,
                modifier = Modifier
                    .clickable(onClick = onOpenStoryGraph)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "GOODREADS ↗",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.inkMuted,
                modifier = Modifier
                    .clickable(onClick = onOpenGoodreads)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

// ============================================================================
// SERVER CONFIGURATION DIALOGS & SHARED INPUT FIELD
// ============================================================================

@Composable
private fun OpdsConnectionConfigDialog(
    initialUrl: String,
    initialUsername: String,
    initialPassword: String,
    onDismiss: () -> Unit,
    onSave: (url: String, username: String, password: String) -> Unit
) {
    val colors = LibriluxTheme.colors
    var url by remember { mutableStateOf(initialUrl) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf(initialPassword) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(2.dp),
            border = BorderStroke(1.dp, colors.gridLine)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "OPDS Catalog Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )
                DotMatrixDivider()

                Text(
                    text = "OPDS Feed URL",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "http://192.168.1.50:8083/opds"
                )

                Text(
                    text = "Username (HTTP Basic Auth)",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "Optional"
                )

                Text(
                    text = "Password",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "Optional",
                    isPassword = true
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
                        text = "Save & Connect",
                        isPrimary = true,
                        onClick = { onSave(url, username, password) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfMarkConnectionConfigDialog(
    initialUrl: String,
    initialApiKey: String,
    onDismiss: () -> Unit,
    onSave: (url: String, apiKey: String) -> Unit
) {
    val colors = LibriluxTheme.colors
    var url by remember { mutableStateOf(initialUrl) }
    var apiKey by remember { mutableStateOf(initialApiKey) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(2.dp),
            border = BorderStroke(1.dp, colors.gridLine)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "ShelfMark Server Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.inkPrimary
                )
                DotMatrixDivider()

                Text(
                    text = "ShelfMark Server URL",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "http://192.168.1.50:5055"
                )

                Text(
                    text = "API Key / Token (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkMuted
                )
                IndustrialInputBox(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    placeholder = "Bearer or X-Api-Key token",
                    isPassword = true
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
                        text = "Save",
                        isPrimary = true,
                        onClick = { onSave(url, apiKey) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun IndustrialInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null
) {
    val colors = LibriluxTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated, RoundedCornerShape(2.dp))
            .border(1.dp, colors.gridLine, RoundedCornerShape(2.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkMuted.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.accentOrange),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onSearch = { onImeAction?.invoke() },
                onDone = { onImeAction?.invoke() }
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

