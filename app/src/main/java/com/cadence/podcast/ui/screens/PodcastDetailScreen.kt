package com.cadence.podcast.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.data.local.PodcastEntity
import com.cadence.podcast.playback.PlaybackUiState
import com.cadence.podcast.ui.components.EpisodeCard
import com.cadence.podcast.ui.components.PodcastArtwork

@Composable
fun PodcastDetailScreen(
    podcast: PodcastEntity?,
    episodes: List<EpisodeWithPodcast>,
    playbackState: PlaybackUiState,
    onBack: () -> Unit,
    onUnsubscribe: () -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    onTogglePlayed: (EpisodeEntity) -> Unit,
    onMarkEpisodesRead: (List<EpisodeEntity>) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedGuids by remember { mutableStateOf(emptySet<String>()) }
    val inSelectionMode = selectedGuids.isNotEmpty()

    BackHandler(enabled = inSelectionMode) {
        selectedGuids = emptySet()
    }

    fun toggleSelection(guid: String) {
        selectedGuids = if (guid in selectedGuids) {
            selectedGuids - guid
        } else {
            selectedGuids + guid
        }
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = if (inSelectionMode) {
                            "${selectedGuids.size} selected"
                        } else {
                            podcast?.title.orEmpty()
                        },
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (inSelectionMode) {
                                selectedGuids = emptySet()
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (inSelectionMode) {
                                Icons.Rounded.Close
                            } else {
                                Icons.AutoMirrored.Rounded.ArrowBack
                            },
                            contentDescription = if (inSelectionMode) "Clear selection" else "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 128.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
            if (podcast != null) {
                item(key = "header") {
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PodcastArtwork(
                                    url = podcast.artworkUrl,
                                    contentDescription = podcast.title,
                                    cornerRadius = 22.dp,
                                    modifier = Modifier.size(92.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = podcast.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (podcast.author.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = podcast.author,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(onClick = onUnsubscribe) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.size(6.dp))
                                        Text("Unsubscribe")
                                    }
                                }
                            }
                            if (podcast.description.isNotBlank()) {
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = podcast.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            items(items = episodes, key = { it.episode.guid }) { item ->
                val isCurrent = playbackState.currentEpisode?.episode?.guid == item.episode.guid
                val isSelected = item.episode.guid in selectedGuids
                EpisodeCard(
                    item = item,
                    isCurrentEpisode = isCurrent,
                    isPlaying = playbackState.isPlaying,
                    currentPositionMs = if (isCurrent) playbackState.positionMs else item.episode.positionMs,
                    currentDurationMs = if (isCurrent) playbackState.durationMs else item.episode.durationMs,
                    isSelected = isSelected,
                    inSelectionMode = inSelectionMode,
                    onPlayClick = {
                        if (inSelectionMode) {
                            toggleSelection(item.episode.guid)
                        } else {
                            onPlayEpisode(item)
                        }
                    },
                    onLongClick = {
                        selectedGuids = selectedGuids + item.episode.guid
                    },
                    onDownloadClick = { onDownloadEpisode(item.episode) },
                    onCancelDownloadClick = { onCancelDownload(item.episode.guid) },
                    onDeleteDownloadClick = { onDeleteDownload(item.episode) },
                    onTogglePlayedClick = { onTogglePlayed(item.episode) }
                )
            }
        }

            AnimatedVisibility(
                visible = inSelectionMode,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val selectedEpisodes = episodes
                                    .filter { it.episode.guid in selectedGuids }
                                    .map { it.episode }
                                onMarkEpisodesRead(selectedEpisodes)
                                selectedGuids = emptySet()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(6.dp))
                            Text("Mark played")
                        }

                        FilledTonalButton(
                            onClick = {
                                val firstIdx = episodes.indexOfFirst { it.episode.guid in selectedGuids }
                                if (firstIdx >= 0) {
                                    val olderGuids = episodes.drop(firstIdx).map { it.episode.guid }.toSet()
                                    selectedGuids = selectedGuids + olderGuids
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(6.dp))
                            Text("Select older")
                        }
                    }
                }
            }
        }
    }
}
