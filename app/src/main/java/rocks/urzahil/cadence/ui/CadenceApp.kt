package rocks.urzahil.cadence.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.ui.components.ConfirmDialog
import rocks.urzahil.cadence.ui.components.MiniPlayerBar
import rocks.urzahil.cadence.ui.components.NowPlayingSheet
import rocks.urzahil.cadence.ui.screens.EpisodeDetailScreen
import rocks.urzahil.cadence.ui.screens.HomeScreen
import rocks.urzahil.cadence.ui.screens.LibraryScreen
import rocks.urzahil.cadence.ui.screens.PodcastDetailScreen
import rocks.urzahil.cadence.ui.screens.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TopDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    HOME("home", "Up Next", Icons.Rounded.Headphones),
    LIBRARY("library", "Podcasts", Icons.Rounded.Podcasts),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings)
}

private const val PODCAST_ROUTE = "podcast/{feedUrl}"
private const val EPISODE_ROUTE = "episode/{guid}"

// Navigation decodes arguments itself, so they are encoded here and never decoded again.
private fun podcastRoute(feedUrl: String) = "podcast/${Uri.encode(feedUrl)}"
private fun episodeRoute(guid: String) = "episode/${Uri.encode(guid)}"

// Screen transitions. Navigation's default is a 700 ms crossfade both ways, which feels slow going back:
// the screen returned to (the Podcasts grid, say) is rebuilt with all its artwork while it fades in.
// Material's shared-axis and fade-through patterns are shorter, and the same length in both directions.
private const val SLIDE_MS = 300
private const val FADE_OUT_MS = 90
private const val FADE_IN_MS = 210

private val topRoutes = TopDestination.entries.mapTo(HashSet()) { it.route }

private fun NavBackStackEntry.isTopLevel() = destination.route in topRoutes

private typealias NavTransitionScope = AnimatedContentTransitionScope<NavBackStackEntry>

// Switching tabs (or going back to the first tab): a quick fade-through, no direction implied.
private fun fadeThroughIn(): EnterTransition =
    fadeIn(tween(FADE_IN_MS, delayMillis = FADE_OUT_MS, easing = LinearOutSlowInEasing))

private fun fadeThroughOut(): ExitTransition = fadeOut(tween(FADE_OUT_MS, easing = LinearEasing))

// Opening a show or an episode, and going back from one: a short slide along the reading direction.
private fun NavTransitionScope.sharedAxisIn(towards: SlideDirection): EnterTransition =
    slideIntoContainer(towards, tween(SLIDE_MS, easing = FastOutSlowInEasing)) { it / 10 } + fadeThroughIn()

private fun NavTransitionScope.sharedAxisOut(towards: SlideDirection): ExitTransition =
    slideOutOfContainer(towards, tween(SLIDE_MS, easing = FastOutSlowInEasing)) { it / 10 } + fadeThroughOut()

private fun NavTransitionScope.enterScreen(): EnterTransition =
    if (targetState.isTopLevel()) fadeThroughIn() else sharedAxisIn(SlideDirection.Start)

private fun NavTransitionScope.exitScreen(): ExitTransition =
    if (targetState.isTopLevel()) fadeThroughOut() else sharedAxisOut(SlideDirection.Start)

private fun NavTransitionScope.popEnterScreen(): EnterTransition =
    if (initialState.isTopLevel()) fadeThroughIn() else sharedAxisIn(SlideDirection.End)

private fun NavTransitionScope.popExitScreen(): ExitTransition =
    if (initialState.isTopLevel()) fadeThroughOut() else sharedAxisOut(SlideDirection.End)

// The back gesture (predictive back) doesn't use the pop transitions above: Navigation seeks a separate pair
// with the swipe, and its defaults are springs, a 0.7 scale with no fade on the page being closed. The finger
// only moves the spring's quick start, so after release the page sits nearly still through the spring's long
// tail and then vanishes. These are tweens of the same 300 ms as a tap, so they follow the finger evenly and
// finish within what's left of 300 ms once the finger lifts; the page fades out instead of popping away.
private const val PREDICTIVE_BACK_SCALE = 0.9f

private fun predictivePopEnterScreen(): EnterTransition =
    fadeIn(tween(SLIDE_MS, easing = LinearOutSlowInEasing))

private fun predictivePopExitScreen(): ExitTransition =
    scaleOut(tween(SLIDE_MS, easing = LinearEasing), targetScale = PREDICTIVE_BACK_SCALE) +
        fadeOut(tween(SLIDE_MS, easing = FastOutLinearInEasing))

private fun NavHostController.navigateToTab(destination: TopDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun CadenceApp(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val episodes by viewModel.upNextEpisodes.collectAsStateWithLifecycle()
    val hasCustomUpNextOrder by viewModel.hasCustomUpNextOrder.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val podcasts by viewModel.podcasts.collectAsStateWithLifecycle()
    val podcastListLayout by viewModel.podcastListLayout.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isSubscribing by viewModel.isSubscribing.collectAsStateWithLifecycle()
    val isGPodderBusy by viewModel.isConnectingGPodder.collectAsStateWithLifecycle()
    val isImportingOpml by viewModel.isImportingOpml.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    // Kept as a State object and only read by the composables that display it,
    // so the twice-a-second position ticks don't recompose the whole app.
    val playbackPosition = viewModel.playbackPosition.collectAsStateWithLifecycle()
    val gPodderConfig by viewModel.gPodderConfig.collectAsStateWithLifecycle()
    val playbackPreferences by viewModel.playbackPreferences.collectAsStateWithLifecycle()
    val dailyRefreshSettings by viewModel.dailyRefreshSettings.collectAsStateWithLifecycle()
    val lastRefreshEpochMs by viewModel.lastFeedRefreshEpochMs.collectAsStateWithLifecycle()
    val downloadedBytes by viewModel.downloadedBytes.collectAsStateWithLifecycle()

    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteDownload by remember { mutableStateOf<EpisodeEntity?>(null) }
    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            val result = snackbarHostState.showSnackbar(
                message = message.text,
                actionLabel = message.actionLabel,
                withDismissAction = message.actionLabel != null,
                duration = if (message.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) message.onAction?.invoke()
        }
    }

    // The media notification needs POST_NOTIFICATIONS on Android 13+; ask on first play,
    // when the reason is obvious, instead of at launch.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* playback works either way; the notification shows when granted */ }

    val playEpisode: (EpisodeWithPodcast) -> Unit = { item ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotificationPermission &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askedNotificationPermission = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.playOrToggle(item)
    }
    val requestDeleteDownload: (EpisodeEntity) -> Unit = { pendingDeleteDownload = it }

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        // The ViewModel opens the stream itself, inside its own coroutine.
        if (uri != null) viewModel.importOpml(uri)
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-opml")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val xml = viewModel.exportOpml()
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(xml.toByteArray(Charsets.UTF_8))
                        } ?: error("Could not open the destination file")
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
    val routeTab = TopDestination.entries.firstOrNull { it.route == currentRoute }
    // Detail screens keep the tab they were opened from highlighted.
    var lastTab by rememberSaveable { mutableStateOf(TopDestination.HOME) }
    LaunchedEffect(routeTab) { if (routeTab != null) lastTab = routeTab }
    val selectedTab = routeTab ?: lastTab

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                if (playbackState.currentEpisode != null) {
                    MiniPlayerBar(
                        playbackState = playbackState,
                        position = playbackPosition,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onOpenNowPlaying = { showNowPlaying = true },
                        onDismiss = {
                            showNowPlaying = false
                            viewModel.stopPlayback()
                        }
                    )
                }
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                        .copy(alpha = 0.28f)
                        .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    TopDestination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = selectedTab == destination,
                            onClick = {
                                if (selectedTab == destination) {
                                    // Re-selecting a tab returns to its root.
                                    if (!navController.popBackStack(destination.route, inclusive = false)) {
                                        navController.navigateToTab(destination)
                                    }
                                } else {
                                    navController.navigateToTab(destination)
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = { Text(destination.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopDestination.HOME.route,
            enterTransition = { enterScreen() },
            exitTransition = { exitScreen() },
            popEnterTransition = { popEnterScreen() },
            popExitTransition = { popExitScreen() },
            predictivePopEnterTransition = { predictivePopEnterScreen() },
            predictivePopExitTransition = { predictivePopExitScreen() },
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
                    playbackPosition = playbackPosition,
                    hasCustomOrder = hasCustomUpNextOrder,
                    showRemainingTime = playbackPreferences.showRemainingTime,
                    onSelectFilter = viewModel::setFilter,
                    onRefresh = { viewModel.refreshAll(isStartup = false) },
                    onReorder = viewModel::reorderUpNext,
                    onResetOrder = viewModel::resetUpNextOrder,
                    onOpenEpisode = { navController.navigate(episodeRoute(it)) },
                    onPlayEpisode = playEpisode,
                    onDownloadEpisode = viewModel::downloadEpisode,
                    onCancelDownload = viewModel::cancelDownload,
                    onDeleteDownload = requestDeleteDownload,
                    onTogglePlayed = viewModel::togglePlayed,
                    onMarkEpisodesPlayed = { selected -> viewModel.markEpisodesPlayed(selected, isPlayed = true) },
                    onOpenPodcast = { navController.navigate(podcastRoute(it)) },
                    onGoToLibrary = { navController.navigateToTab(TopDestination.LIBRARY) }
                )
            }

            composable(TopDestination.LIBRARY.route) {
                LibraryScreen(
                    podcasts = podcasts,
                    layout = podcastListLayout,
                    isRefreshing = isRefreshing,
                    isBusy = isSubscribing,
                    onRefresh = { viewModel.refreshAll(isStartup = false) },
                    onSubscribeFeed = viewModel::subscribeToFeed,
                    onOpenPodcast = { navController.navigate(podcastRoute(it)) },
                    onMarkPodcastsPlayed = viewModel::markPodcastsPlayed,
                    onChangeLayout = viewModel::setPodcastListLayout
                )
            }

            composable(TopDestination.SETTINGS.route) {
                SettingsScreen(
                    gPodderConfig = gPodderConfig,
                    playbackPreferences = playbackPreferences,
                    dailyRefreshSettings = dailyRefreshSettings,
                    downloadedBytes = downloadedBytes,
                    isRefreshing = isRefreshing,
                    isGPodderBusy = isGPodderBusy,
                    isImportingOpml = isImportingOpml,
                    onSetSkipBackward = viewModel::setSkipBackwardSec,
                    onSetSkipForward = viewModel::setSkipForwardSec,
                    onSetAutoPlayNext = viewModel::setAutoPlayNext,
                    onSetShowRemainingTime = viewModel::setShowRemainingTime,
                    onSetAutoDownloadNewEpisodes = viewModel::setAutoDownloadNewEpisodes,
                    onSetAutoDownloadUnmeteredOnly = viewModel::setAutoDownloadUnmeteredOnly,
                    onSetAutoDeletePlayedDownloads = viewModel::setAutoDeletePlayedDownloads,
                    onSetAutoDeletePlayedHours = viewModel::setAutoDeletePlayedHours,
                    onSetDailyRefreshEnabled = viewModel::setDailyRefreshEnabled,
                    onSetDailyRefreshTime = viewModel::setDailyRefreshTime,
                    onSetDailyRefreshUnmeteredOnly = viewModel::setDailyRefreshUnmeteredOnly,
                    onSetDailyRefreshChargingOnly = viewModel::setDailyRefreshChargingOnly,
                    onConnectGPodder = viewModel::connectGPodder,
                    onDisconnectGPodder = viewModel::disconnectGPodder,
                    onSyncNow = { viewModel.refreshAll(isStartup = false) },
                    onImportOpml = {
                        importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                    },
                    onExportOpml = { exportOpmlLauncher.launch("cadence-podcasts.opml") },
                    onClearAllDownloads = viewModel::clearAllDownloads
                )
            }

            composable(
                route = PODCAST_ROUTE,
                arguments = listOf(navArgument("feedUrl") { type = NavType.StringType })
            ) { entry ->
                val feedUrl = entry.arguments?.getString("feedUrl").orEmpty()
                // Remembered per feed: a new Flow on every recomposition would re-query the DB.
                val podcastFlow = remember(feedUrl) { viewModel.observePodcast(feedUrl) }
                val episodesFlow = remember(feedUrl) { viewModel.observeEpisodesForPodcast(feedUrl) }
                val podcast by podcastFlow.collectAsStateWithLifecycle(initialValue = null)
                val podcastEpisodes by episodesFlow.collectAsStateWithLifecycle(initialValue = emptyList())

                PodcastDetailScreen(
                    podcast = podcast,
                    episodes = podcastEpisodes,
                    playbackState = playbackState,
                    playbackPosition = playbackPosition,
                    showRemainingTime = playbackPreferences.showRemainingTime,
                    onBack = { navController.popBackStack() },
                    onUnsubscribe = {
                        viewModel.unsubscribeFromFeed(feedUrl) { navController.popBackStack() }
                    },
                    onOpenEpisode = { navController.navigate(episodeRoute(it)) },
                    onPlayEpisode = playEpisode,
                    onDownloadEpisode = viewModel::downloadEpisode,
                    onCancelDownload = viewModel::cancelDownload,
                    onDeleteDownload = requestDeleteDownload,
                    onTogglePlayed = viewModel::togglePlayed,
                    onMarkEpisodesPlayed = { selected -> viewModel.markEpisodesPlayed(selected, isPlayed = true) }
                )
            }

            composable(
                route = EPISODE_ROUTE,
                arguments = listOf(navArgument("guid") { type = NavType.StringType })
            ) { entry ->
                val guid = entry.arguments?.getString("guid").orEmpty()
                val episodeFlow = remember(guid) { viewModel.observeEpisode(guid) }
                val item by episodeFlow.collectAsStateWithLifecycle(initialValue = null)

                EpisodeDetailScreen(
                    item = item,
                    playbackState = playbackState,
                    playbackPosition = playbackPosition,
                    showRemainingTime = playbackPreferences.showRemainingTime,
                    onBack = { navController.popBackStack() },
                    onOpenPodcast = { navController.navigate(podcastRoute(it)) },
                    onPlayEpisode = playEpisode,
                    onDownloadEpisode = viewModel::downloadEpisode,
                    onCancelDownload = viewModel::cancelDownload,
                    onDeleteDownload = requestDeleteDownload,
                    onTogglePlayed = viewModel::togglePlayed
                )
            }
        }
    }

    if (showNowPlaying && playbackState.currentEpisode != null) {
        NowPlayingSheet(
            playbackState = playbackState,
            position = playbackPosition,
            skipBackwardSec = playbackPreferences.skipBackwardSec,
            skipForwardSec = playbackPreferences.skipForwardSec,
            showRemainingTime = playbackPreferences.showRemainingTime,
            onDismiss = { showNowPlaying = false },
            onTogglePlayPause = viewModel::togglePlayPause,
            onSeekTo = viewModel::seekTo,
            onSkipBackward = viewModel::skipBackward,
            onSkipForward = viewModel::skipForward,
            onSetSpeed = viewModel::setPlaybackSpeed,
            onDownloadEpisode = viewModel::downloadEpisode,
            onCancelDownload = viewModel::cancelDownload,
            onDeleteDownload = requestDeleteDownload,
            snackbarHostState = snackbarHostState
        )
    }

    pendingDeleteDownload?.let { episode ->
        ConfirmDialog(
            title = "Delete download?",
            text = "\"${episode.title}\" will be removed from this device. You can still stream it.",
            confirmLabel = "Delete",
            onConfirm = { viewModel.deleteDownload(episode) },
            onDismiss = { pendingDeleteDownload = null }
        )
    }
}
