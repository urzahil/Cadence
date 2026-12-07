package rocks.urzahil.cadence.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.playback.PlaybackPosition
import rocks.urzahil.cadence.playback.PlaybackUiState
import rocks.urzahil.cadence.ui.components.DownloadChip
import rocks.urzahil.cadence.ui.components.EpisodeProgress
import rocks.urzahil.cadence.ui.components.PlayedToggle
import rocks.urzahil.cadence.ui.components.PodcastArtwork
import rocks.urzahil.cadence.ui.components.ShowNotes
import rocks.urzahil.cadence.ui.components.episodeMetaText

@Composable
fun EpisodeDetailScreen(
    item: EpisodeWithPodcast?,
    playbackState: PlaybackUiState,
    playbackPosition: State<PlaybackPosition>,
    showRemainingTime: Boolean,
    onBack: () -> Unit,
    onOpenPodcast: (String) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    onTogglePlayed: (EpisodeEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (item == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) { LoadingIndicator() }
            return@Scaffold
        }
        val episode = item.episode
        val isCurrent = playbackState.currentEpisode?.episode?.guid == episode.guid
        val isPlaying = isCurrent && playbackState.isPlaying

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PodcastArtwork(
                    url = episode.artworkUrl.ifBlank { item.podcast.artworkUrl },
                    contentDescription = null,
                    cornerRadius = 22.dp,
                    modifier = Modifier.size(104.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.podcast.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClickLabel = "Open show") {
                            onOpenPodcast(item.podcast.feedUrl)
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = episodeMetaText(episode),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            EpisodeDetailProgress(
                episode = episode,
                livePosition = playbackPosition.takeIf { isCurrent },
                isPlaying = isPlaying,
                showRemainingTime = showRemainingTime
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(onClick = { onPlayEpisode(item) }) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        when {
                            isPlaying -> "Pause"
                            isCurrent -> "Resume"
                            episode.positionMs > 0 && !episode.isPlayed -> "Resume"
                            else -> "Play"
                        }
                    )
                }
                DownloadChip(
                    episode = episode,
                    onDownload = { onDownloadEpisode(episode) },
                    onCancel = { onCancelDownload(episode.guid) },
                    onDelete = { onDeleteDownload(episode) }
                )
                Spacer(Modifier.weight(1f))
                PlayedToggle(isPlayed = episode.isPlayed, onToggle = { onTogglePlayed(episode) })
            }

            if (episode.description.isNotBlank()) {
                ShowNotes(episode.description)
            }
        }
    }
}

/**
 * The progress bar, in its own composable so that reading the live position — which ticks
 * twice a second while the episode plays — doesn't re-run the rest of the screen (artwork,
 * titles, buttons and the show notes) along with it.
 *
 * @param livePosition the player's position, or null to show the episode's saved progress.
 */
@Composable
private fun EpisodeDetailProgress(
    episode: EpisodeEntity,
    livePosition: State<PlaybackPosition>?,
    isPlaying: Boolean,
    showRemainingTime: Boolean
) {
    val position = if (livePosition != null) {
        val live = livePosition.value
        PlaybackPosition(live.positionMs, live.durationMs.takeIf { it > 0L } ?: episode.durationMs)
    } else {
        PlaybackPosition(episode.positionMs, episode.durationMs)
    }
    if (position.positionMs > 0 && position.durationMs > 0 && !episode.isPlayed) {
        EpisodeProgress(
            position = position,
            animate = isPlaying,
            showRemainingTime = showRemainingTime
        )
    }
}
