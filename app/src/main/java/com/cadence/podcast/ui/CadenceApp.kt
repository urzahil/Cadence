package com.cadence.podcast.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cadence.podcast.ui.components.MiniPlayerBar
import com.cadence.podcast.ui.components.NowPlayingSheet
import com.cadence.podcast.ui.screens.HomeScreen
import com.cadence.podcast.ui.screens.LibraryScreen
import com.cadence.podcast.ui.screens.PodcastDetailScreen
import com.cadence.podcast.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

private enum class TopDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    HOME("home", "Up Next", Icons.Rounded.Headphones),
    LIBRARY("library", "Podcasts", Icons.Rounded.Podcasts),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings)
}

@Composable
fun CadenceApp(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val episodes by viewModel.filteredEpisodes.collectAsStateWithLifecycle()
    val allEpisodes by viewModel.allEpisodes.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val podcasts by viewModel.podcasts.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val gPodderConfig by viewModel.gPodderConfig.collectAsStateWithLifecycle()
    val playbackPreferences by viewModel.playbackPreferences.collectAsStateWithLifecycle()
    val lastRefreshEpochMs by viewModel.lastFeedRefreshEpochMs.collectAsStateWithLifecycle()
    val downloadedBytes by viewModel.downloadedBytes.collectAsStateWithLifecycle()

    var showNowPlaying by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                viewModel.importOpml(stream)
            }
        }
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-opml")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val xml = viewModel.exportOpml()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(xml.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    snackbarHostState.showSnackbar("Exported OPML subscriptions")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("Export failed: ${err.message}")
                }
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                if (playbackState.currentEpisode != null) {
                    MiniPlayerBar(
                        playbackState = playbackState,
                        onTogglePlayPause = { viewModel.playbackController.togglePlayPause() },
                        onOpenNowPlaying = { showNowPlaying = true },
                        onDismiss = {
                            showNowPlaying = false
                            viewModel.playbackController.stopAndClear()
                        }
                    )
                }
                val barColor = MaterialTheme.colorScheme.primaryContainer
                    .copy(alpha = 0.28f)
                    .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
                Surface(
                    color = barColor,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .height(58.dp)
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopDestination.entries.forEach { destination ->
                            val selected = currentRoute == destination.route
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        navController.navigate(destination.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                            }
                                        )
                                        .padding(horizontal = 16.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = destination.icon,
                                        contentDescription = destination.label,
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = destination.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopDestination.HOME.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            composable(TopDestination.HOME.route) {
                HomeScreen(
                    episodes = episodes,
                    selectedFilter = selectedFilter,
                    isRefreshing = isRefreshing,
                    lastRefreshEpochMs = lastRefreshEpochMs,
                    playbackState = playbackState,
                    onSelectFilter = viewModel::setFilter,
                    onRefresh = { viewModel.refreshAll(isStartup = false) },
                    onPlayEpisode = viewModel::playOrToggle,
                    onDownloadEpisode = viewModel::downloadEpisode,
                    onCancelDownload = viewModel::cancelDownload,
                    onDeleteDownload = viewModel::deleteDownload,
                    onTogglePlayed = viewModel::togglePlayed,
                    onOpenPodcast = { feedUrl ->
                        navController.navigate("podcast/${Uri.encode(feedUrl)}")
                    },
                    onGoToLibrary = {
                        navController.navigate(TopDestination.LIBRARY.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }

            composable(TopDestination.LIBRARY.route) {
                LibraryScreen(
                    podcasts = podcasts,
                    isRefreshing = isRefreshing,
                    isBusy = isBusy,
                    onRefresh = { viewModel.refreshAll(isStartup = false) },
                    onSubscribeFeed = viewModel::subscribeToFeed,
                    onOpenPodcast = { feedUrl ->
                        navController.navigate("podcast/${Uri.encode(feedUrl)}")
                    }
                )
            }

            composable(TopDestination.SETTINGS.route) {
                SettingsScreen(
                    gPodderConfig = gPodderConfig,
                    playbackPreferences = playbackPreferences,
                    lastFeedRefreshEpochMs = lastRefreshEpochMs,
                    downloadedBytes = downloadedBytes,
                    isRefreshing = isRefreshing,
                    isBusy = isBusy,
                    onSetSkipBackward = viewModel::setSkipBackwardSec,
                    onSetSkipForward = viewModel::setSkipForwardSec,
                    onSetAutoDownloadNewEpisodes = viewModel::setAutoDownloadNewEpisodes,
                    onSetAutoDownloadWifiOnly = viewModel::setAutoDownloadWifiOnly,
                    onSetAutoDeletePlayedDownloads = viewModel::setAutoDeletePlayedDownloads,
                    onSetAutoDeletePlayedHours = viewModel::setAutoDeletePlayedHours,
                    onConnectGPodder = viewModel::connectGPodder,
                    onDisconnectGPodder = viewModel::disconnectGPodder,
                    onSyncNow = { viewModel.refreshAll(isStartup = false) },
                    onImportOpml = {
                        importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                    },
                    onExportOpml = {
                        exportOpmlLauncher.launch("cadence-podcasts.opml")
                    },
                    onClearAllDownloads = viewModel::clearAllDownloads
                )
            }

            composable(
                route = "podcast/{feedUrl}",
                arguments = listOf(navArgument("feedUrl") { type = NavType.StringType })
            ) { entry ->
                val feedUrl = Uri.decode(entry.arguments?.getString("feedUrl").orEmpty())
                val podcast by viewModel.observePodcast(feedUrl).collectAsStateWithLifecycle(initialValue = null)
                val podcastEpisodes by viewModel.observeEpisodesForPodcast(feedUrl)
                    .collectAsStateWithLifecycle(initialValue = emptyList())

                PodcastDetailScreen(
                    podcast = podcast,
                    episodes = podcastEpisodes,
                    playbackState = playbackState,
                    onBack = { navController.popBackStack() },
                    onUnsubscribe = {
                        viewModel.unsubscribeFromFeed(feedUrl) {
                            navController.popBackStack()
                        }
                    },
                    onPlayEpisode = viewModel::playOrToggle,
                    onDownloadEpisode = viewModel::downloadEpisode,
                    onCancelDownload = viewModel::cancelDownload,
                    onDeleteDownload = viewModel::deleteDownload,
                    onTogglePlayed = viewModel::togglePlayed,
                    onMarkEpisodesRead = { selected ->
                        viewModel.markEpisodesPlayed(selected, isPlayed = true)
                    }
                )
            }
        }
    }

    if (showNowPlaying && playbackState.currentEpisode != null) {
        val liveCurrent = allEpisodes.firstOrNull {
            it.episode.guid == playbackState.currentEpisode?.episode?.guid
        } ?: playbackState.currentEpisode
        NowPlayingSheet(
            playbackState = playbackState.copy(currentEpisode = liveCurrent),
            skipBackwardSec = playbackPreferences.skipBackwardSec,
            skipForwardSec = playbackPreferences.skipForwardSec,
            onDismiss = { showNowPlaying = false },
            onTogglePlayPause = { viewModel.playbackController.togglePlayPause() },
            onSeekTo = { viewModel.playbackController.seekTo(it) },
            onSkipBackward = { viewModel.playbackController.skipBackward(playbackPreferences.skipBackwardSec) },
            onSkipForward = { viewModel.playbackController.skipForward(playbackPreferences.skipForwardSec) },
            onDownloadEpisode = viewModel::downloadEpisode,
            onCancelDownload = viewModel::cancelDownload,
            onDeleteDownload = viewModel::deleteDownload
        )
    }
}
