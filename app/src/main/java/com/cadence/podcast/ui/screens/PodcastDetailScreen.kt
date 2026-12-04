package com.cadence.podcast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = podcast?.title.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 112.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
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
                EpisodeCard(
                    item = item,
                    isCurrentEpisode = playbackState.currentEpisode?.episode?.guid == item.episode.guid,
                    isPlaying = playbackState.isPlaying,
                    onPlayClick = { onPlayEpisode(item) },
                    onDownloadClick = { onDownloadEpisode(item.episode) },
                    onCancelDownloadClick = { onCancelDownload(item.episode.guid) },
                    onDeleteDownloadClick = { onDeleteDownload(item.episode) },
                    onTogglePlayedClick = { onTogglePlayed(item.episode) }
                )
            }
        }
    }
}
