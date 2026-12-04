package com.cadence.podcast.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.playback.PlaybackUiState
import com.cadence.podcast.ui.EpisodeFilter
import com.cadence.podcast.ui.components.EpisodeCard
import com.cadence.podcast.ui.util.FormatUtils

@Composable
fun HomeScreen(
    episodes: List<EpisodeWithPodcast>,
    selectedFilter: EpisodeFilter,
    isRefreshing: Boolean,
    lastRefreshEpochMs: Long,
    playbackState: PlaybackUiState,
    onSelectFilter: (EpisodeFilter) -> Unit,
    onRefresh: () -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    onTogglePlayed: (EpisodeEntity) -> Unit,
    onOpenPodcast: (String) -> Unit,
    onGoToLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pullState = rememberPullToRefreshState()

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text("Up Next")
                        if (lastRefreshEpochMs > 0L) {
                            Text(
                                text = "Updated ${FormatUtils.formatTimestamp(lastRefreshEpochMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh podcasts"
                        )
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
                val unplayedEpisodes = episodes.filter { !it.episode.isPlayed }
                if (unplayedEpisodes.isNotEmpty()) {
                    val totalRemainingMs = unplayedEpisodes.sumOf { item ->
                        val isCurrent = playbackState.currentEpisode?.episode?.guid == item.episode.guid
                        val dur = if (isCurrent && playbackState.durationMs > 0L) playbackState.durationMs else item.episode.durationMs
                        val pos = if (isCurrent) playbackState.positionMs else item.episode.positionMs
                        (dur - pos).coerceAtLeast(0L)
                    }
                    val countLabel = if (unplayedEpisodes.size == 1) "1 episode" else "${unplayedEpisodes.size} episodes"
                    val summaryText = if (totalRemainingMs > 0L) {
                        "$countLabel • ${FormatUtils.formatTotalDuration(totalRemainingMs)}"
                    } else {
                        countLabel
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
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
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isRefreshing) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                ContainedLoadingIndicator()
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = "Refreshing feeds & gPodder...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Podcasts,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(56.dp)
                                )
                                Text(
                                    text = if (selectedFilter == EpisodeFilter.ALL) {
                                        "No episodes yet"
                                    } else {
                                        "No ${selectedFilter.label.lowercase()} episodes"
                                    },
                                    style = MaterialTheme.typography.headlineSmall
                                )
                                Text(
                                    text = "Add a podcast RSS feed, import an OPML file, or connect your gPodder server to get started.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                if (selectedFilter == EpisodeFilter.ALL) {
                                    Button(onClick = onGoToLibrary) {
                                        Icon(Icons.Rounded.Add, contentDescription = null)
                                        Spacer(Modifier.size(8.dp))
                                        Text("Add Podcasts")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 112.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = episodes,
                            key = { it.episode.guid }
                        ) { item ->
                            val isCurrent = playbackState.currentEpisode?.episode?.guid == item.episode.guid
                            EpisodeCard(
                                item = item,
                                isCurrentEpisode = isCurrent,
                                isPlaying = playbackState.isPlaying,
                                currentPositionMs = if (isCurrent) playbackState.positionMs else item.episode.positionMs,
                                currentDurationMs = if (isCurrent) playbackState.durationMs else item.episode.durationMs,
                                onPlayClick = { onPlayEpisode(item) },
                                onDownloadClick = { onDownloadEpisode(item.episode) },
                                onCancelDownloadClick = { onCancelDownload(item.episode.guid) },
                                onDeleteDownloadClick = { onDeleteDownload(item.episode) },
                                onTogglePlayedClick = { onTogglePlayed(item.episode) },
                                onOpenPodcastClick = { onOpenPodcast(item.podcast.feedUrl) }
                            )
                        }
                    }
                }
            }
        }
    }
}
