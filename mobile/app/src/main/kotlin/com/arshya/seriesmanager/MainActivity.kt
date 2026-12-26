package com.arshya.seriesmanager

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.arshya.seriesmanager.data.model.DownloadStatus
import com.arshya.seriesmanager.ui.SeriesManagerViewModel
import com.arshya.seriesmanager.ui.screens.AddMediaScreen
import com.arshya.seriesmanager.ui.screens.DownloadsScreen
import com.arshya.seriesmanager.ui.screens.LibraryScreen
import com.arshya.seriesmanager.ui.screens.SettingsScreen
import com.arshya.seriesmanager.ui.theme.BgPrimary
import com.arshya.seriesmanager.ui.theme.BgSurface
import com.arshya.seriesmanager.ui.theme.SeriesManagerTheme
import kotlinx.coroutines.flow.collectLatest

private enum class AppTab(
    val label: String,
    val icon: ImageVector,
) {
    ADD("Add", Icons.Rounded.AddLink),
    DOWNLOADS("Downloads", Icons.Rounded.Download),
    LIBRARY("Library", Icons.Rounded.VideoLibrary),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SeriesManagerTheme {
                SeriesManagerRoot()
            }
        }
    }
}

@Composable
private fun SeriesManagerRoot(
    viewModel: SeriesManagerViewModel = viewModel(),
) {
    val context = LocalContext.current
    var currentTab by rememberSaveable { mutableStateOf(AppTab.ADD) }
    val snackbarHostState = remember { SnackbarHostState() }

    val addState by viewModel.addState.collectAsState()
    val searchState by viewModel.searchState.collectAsState()
    val library by viewModel.library.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val isImporting by viewModel.isImportingLocal.collectAsState()
    val updateInfo by viewModel.updateInfo.collectAsState()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsState()
    val isDownloadingUpdate by viewModel.isDownloadingUpdate.collectAsState()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        viewModel.snackbarEvents.collectLatest { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val activeDownloadCount = remember(downloads) {
        downloads.count {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
    }

    Scaffold(
        containerColor = BgPrimary,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = BgSurface) {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        label = { Text(tab.label) },
                        icon = {
                            if (tab == AppTab.DOWNLOADS && activeDownloadCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text(activeDownloadCount.toString()) }
                                    },
                                ) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (currentTab) {
                AppTab.ADD -> AddMediaScreen(
                    state = addState,
                    searchState = searchState,
                    onUrlChange = viewModel::updateUrlInput,
                    onEpisodeCountChange = viewModel::updateEpisodeCountInput,
                    onManualSeasonChange = viewModel::updateManualSeasonInput,
                    onEpisodeStartChange = viewModel::updateEpisodeStartInput,
                    onEpisodeEndChange = viewModel::updateEpisodeEndInput,
                    onToggleZeroPad = viewModel::toggleZeroPad,
                    onManualMediaTypeChange = viewModel::updateManualMediaType,
                    onToggleAniList = viewModel::toggleUseAniList,
                    onAnalyze = viewModel::analyzeUrl,
                    onToggleEpisode = viewModel::toggleEpisodeSelected,
                    onSelectAll = viewModel::setAllEpisodesSelected,
                    onSearchMetadata = viewModel::searchMetadata,
                    onSelectSearchMatch = viewModel::applySearchMatchToAnalysis,
                    onApplyManualMetadata = viewModel::applyManualToAnalysis,
                    onClearSearch = viewModel::clearMetadataSearch,
                    onSaveAndDownload = {
                        viewModel.saveAnalyzedMedia(enqueueDownloads = true)
                        currentTab = AppTab.DOWNLOADS
                    },
                    onSaveOnly = {
                        viewModel.saveAnalyzedMedia(enqueueDownloads = false)
                        currentTab = AppTab.LIBRARY
                    },
                )

                AppTab.DOWNLOADS -> DownloadsScreen(
                    tasks = downloads,
                    onPause = viewModel::pauseDownload,
                    onResume = viewModel::resumeDownload,
                    onRetry = viewModel::retryDownload,
                    onCancel = viewModel::cancelDownload,
                    onDelete = viewModel::deleteDownloadTask,
                )

                AppTab.LIBRARY -> LibraryScreen(
                    items = library,
                    isImporting = isImporting,
                    searchState = searchState,
                    onImportFolder = viewModel::importLocalFolder,
                    onSearchMetadata = viewModel::searchMetadata,
                    onSelectSearchMatch = viewModel::applySearchMatchToLibraryItem,
                    onUpdateManualMetadata = viewModel::updateLibraryItemManual,
                    onClearSearch = viewModel::clearMetadataSearch,
                    onDownloadEpisode = viewModel::enqueueEpisodeDownload,
                    onDownloadMissing = viewModel::enqueueMissingEpisodes,
                    onDeleteItem = viewModel::deleteLibraryItem,
                )

                AppTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    updateInfo = updateInfo,
                    isCheckingUpdate = isCheckingUpdate,
                    isDownloadingUpdate = isDownloadingUpdate,
                    onCheckUpdate = viewModel::checkForUpdate,
                    onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                    onSave = viewModel::saveSettings,
                )
            }
        }
    }
}
