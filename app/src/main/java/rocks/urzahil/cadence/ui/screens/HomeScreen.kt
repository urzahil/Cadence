package rocks.urzahil.cadence.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.playback.PlaybackPosition
import rocks.urzahil.cadence.playback.PlaybackUiState
import rocks.urzahil.cadence.ui.EpisodeFilter
import rocks.urzahil.cadence.ui.components.EpisodeCard
import rocks.urzahil.cadence.ui.util.FormatUtils

@Composable
fun HomeScreen(
    episodes: List<EpisodeWithPodcast>,
    selectedFilter: EpisodeFilter,
    isRefreshing: Boolean,
    lastRefreshEpochMs: Long,
    playbackState: PlaybackUiState,
    playbackPosition: State<PlaybackPosition>,
    onSelectFilter: (EpisodeFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenEpisode: (String) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    onTogglePlayed: (EpisodeEntity) -> Unit,
    onOpenPodcast: (String) -> Unit,
    onGoToLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pullState = rememberPullToRefreshState()
    val currentGuid = playbackState.currentEpisode?.episode?.guid

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text(
                            text = "Up Next",
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (lastRefreshEpochMs > 0L) {
                            Text(
                                text = "Updated ${FormatUtils.formatTimestamp(context, lastRefreshEpochMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            state = pullState,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (episodes.isNotEmpty()) {
                    UpNextSummary(
                        episodes = episodes,
                        currentGuid = currentGuid,
                        playbackPosition = playbackPosition
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EpisodeFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { onSelectFilter(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }

                if (episodes.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isRefreshing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                ContainedLoadingIndicator()
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = "Refreshing feeds & gPodder...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            selectedFilter == EpisodeFilter.DOWNLOADED -> EmptyState(
                                icon = { Icon(Icons.Rounded.DownloadDone, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp)) },
                                title = "No downloaded episodes",
                                body = "Episodes you download for offline listening appear here."
                            )
                            else -> EmptyState(
                                icon = { Icon(Icons.Rounded.Podcasts, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp)) },
                                title = "You're all caught up",
                                body = "New episodes from your shows appear here. Add a podcast RSS feed, import an OPML file, or connect your gPodder server to get started.",
                                action = {
                                    Button(onClick = onGoToLibrary) {
                                        Icon(Icons.Rounded.Add, contentDescription = null)
                                        Spacer(Modifier.size(8.dp))
                                        Text("Add Podcasts")
                                    }
                                }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(items = episodes, key = { it.episode.guid }) { item ->
                            val isCurrent = currentGuid == item.episode.guid
                            EpisodeCard(
                                item = item,
                                isCurrentEpisode = isCurrent,
                                isPlaying = playbackState.isPlaying,
                                livePosition = if (isCurrent) playbackPosition else null,
                                onClick = { onOpenEpisode(item.episode.guid) },
                                onPlayClick = { onPlayEpisode(item) },
                                onDownloadClick = { onDownloadEpisode(item.episode) },
                                onCancelDownloadClick = { onCancelDownload(item.episode.guid) },
                                onDeleteDownloadClick = { onDeleteDownload(item.episode) },
                                onTogglePlayedClick = { onTogglePlayed(item.episode) },
                                onOpenPodcastClick = { onOpenPodcast(item.podcast.feedUrl) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Isolated so position ticks only recompose this line, not the whole list. */
@Composable
private fun UpNextSummary(
    episodes: List<EpisodeWithPodcast>,
    currentGuid: String?,
    playbackPosition: State<PlaybackPosition>
) {
    // The list is summed only when it changes; each position tick then costs O(1), and the
    // text recomposes only when the formatted label changes (about once a minute).
    val current = remember(episodes, currentGuid) {
        episodes.firstOrNull { it.episode.guid == currentGuid }?.episode
    }
    val othersRemainingMs = remember(episodes, currentGuid) {
        episodes.sumOf { item ->
            if (item.episode.guid == currentGuid) 0L
            else (item.episode.durationMs - item.episode.positionMs).coerceAtLeast(0L)
        }
    }
    val label by remember(episodes, current, othersRemainingMs) {
        derivedStateOf {
            val currentRemainingMs = current?.let { episode ->
                val live = playbackPosition.value
                val dur = if (live.durationMs > 0L) live.durationMs else episode.durationMs
                (dur - live.positionMs).coerceAtLeast(0L)
            } ?: 0L
            val totalRemainingMs = othersRemainingMs + currentRemainingMs
            val countLabel = if (episodes.size == 1) "1 episode" else "${episodes.size} episodes"
            if (totalRemainingMs > 0L) {
                "$countLabel • ${FormatUtils.formatTotalDuration(totalRemainingMs)}"
            } else {
                countLabel
            }
        }
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
    )
}

@Composable
internal fun EmptyState(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        icon()
        Text(text = title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        action?.invoke()
    }
}
