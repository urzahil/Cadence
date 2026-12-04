package com.cadence.podcast.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.cadence.podcast.data.local.DownloadState
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.playback.PlaybackUiState
import com.cadence.podcast.ui.util.FormatUtils

@Composable
fun PodcastArtwork(
    url: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Podcasts,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.55f),
            modifier = Modifier.size(28.dp)
        )
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun EpisodeCard(
    item: EpisodeWithPodcast,
    isCurrentEpisode: Boolean,
    isPlaying: Boolean,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onTogglePlayedClick: () -> Unit,
    onOpenPodcastClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val episode = item.episode
    val artworkUrl = episode.artworkUrl.ifBlank { item.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (isCurrentEpisode && isPlaying) 14.dp else 24.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "episodePlayCorner"
    )

    ElevatedCard(
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onPlayClick)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PodcastArtwork(
                    url = artworkUrl,
                    contentDescription = item.podcast.title,
                    cornerRadius = 16.dp,
                    modifier = Modifier
                        .size(56.dp)
                        .let { mod ->
                            if (onOpenPodcastClick != null) mod.clickable(onClick = onOpenPodcastClick) else mod
                        }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.podcast.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (episode.isPlayed) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    val metaText = buildString {
                        val date = FormatUtils.formatDateShort(episode.publishedAtEpochMs)
                        if (date.isNotBlank()) append(date)
                        if (episode.durationMs > 0) {
                            if (isNotEmpty()) append(" • ")
                            append(FormatUtils.formatDuration(episode.durationMs))
                        }
                        if (episode.downloadState == DownloadState.DOWNLOADED) {
                            if (isNotEmpty()) append(" • ")
                            append("Offline")
                        }
                    }
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FilledIconButton(
                    onClick = onPlayClick,
                    shape = RoundedCornerShape(playCorner),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (isCurrentEpisode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (isCurrentEpisode) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    ),
                    modifier = Modifier.size(46.dp)
                ) {
                    Icon(
                        imageVector = if (isCurrentEpisode && isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isCurrentEpisode && isPlaying) "Pause" else "Play"
                    )
                }
            }

            if (episode.positionMs > 0 && episode.durationMs > 0 && !episode.isPlayed) {
                Spacer(Modifier.height(10.dp))
                val progress = (episode.positionMs.toFloat() / episode.durationMs.toFloat()).coerceIn(0f, 1f)
                LinearWavyProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    amplitude = { if (isCurrentEpisode && isPlaying) 1f else 0f }
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (episode.downloadState) {
                        DownloadState.NONE, DownloadState.FAILED -> {
                            AssistChip(
                                onClick = onDownloadClick,
                                label = {
                                    Text(if (episode.downloadState == DownloadState.FAILED) "Retry Download" else "Download")
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            )
                        }
                        DownloadState.DOWNLOADING -> {
                            AssistChip(
                                onClick = onCancelDownloadClick,
                                label = {
                                    val pct = (episode.downloadProgress * 100).toInt()
                                    Text("Downloading $pct%")
                                },
                                leadingIcon = {
                                    CircularProgressIndicator(
                                        progress = { episode.downloadProgress },
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Cancel",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                        DownloadState.DOWNLOADED -> {
                            AssistChip(
                                onClick = onDeleteDownloadClick,
                                label = { Text("Downloaded") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.DownloadDone,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete download",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }

                IconButton(onClick = onTogglePlayedClick) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = if (episode.isPlayed) "Mark unplayed" else "Mark played",
                        tint = if (episode.isPlayed) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    onTogglePlayPause: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    val current = playbackState.currentEpisode ?: return
    val artworkUrl = current.episode.artworkUrl.ifBlank { current.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 12.dp else 22.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "miniPlayCorner"
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onOpenNowPlaying)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PodcastArtwork(
                    url = artworkUrl,
                    contentDescription = current.podcast.title,
                    cornerRadius = 14.dp,
                    modifier = Modifier.size(46.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = current.episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (playbackState.isOfflinePlayback) Icons.Rounded.DownloadDone else Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = current.podcast.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    shape = RoundedCornerShape(playCorner),
                    modifier = Modifier.size(44.dp)
                ) {
                    if (playbackState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause" else "Play"
                        )
                    }
                }
            }
            LinearWavyProgressIndicator(
                progress = { playbackState.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                amplitude = { if (playbackState.isPlaying) 1f else 0f }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowPlayingSheet(
    playbackState: PlaybackUiState,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit
) {
    val current = playbackState.currentEpisode ?: return
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubProgress by remember { mutableFloatStateOf(playbackState.progress) }
    val sliderState = remember { SliderState(value = playbackState.progress) }

    LaunchedEffect(playbackState.progress, isScrubbing) {
        if (!isScrubbing) {
            sliderState.value = playbackState.progress
        }
    }

    val displayedProgress = if (isScrubbing) scrubProgress else playbackState.progress
    val displayedPositionMs = if (isScrubbing) {
        (scrubProgress * playbackState.durationMs).toLong()
    } else {
        playbackState.positionMs
    }

    val bigButtonCorner by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 24.dp else 40.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "bigPlayCorner"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PodcastArtwork(
                url = current.episode.artworkUrl.ifBlank { current.podcast.artworkUrl },
                contentDescription = current.podcast.title,
                cornerRadius = 28.dp,
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .aspectRatio(1f)
            )

            Spacer(Modifier.height(22.dp))

            Text(
                text = current.podcast.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = current.episode.title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(18.dp))

            LinearWavyProgressIndicator(
                progress = { displayedProgress },
                modifier = Modifier.fillMaxWidth(),
                amplitude = { if (playbackState.isPlaying && !isScrubbing) 1f else 0f }
            )
            Slider(
                state = sliderState,
                onValueChange = {
                    isScrubbing = true
                    scrubProgress = it
                    sliderState.value = it
                },
                onValueChangeFinished = {
                    isScrubbing = false
                    onSeekTo((scrubProgress * playbackState.durationMs).toLong())
                },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = FormatUtils.formatDuration(displayedPositionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (playbackState.isOfflinePlayback) "Playing offline" else "Streaming",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = FormatUtils.formatDuration(playbackState.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(20.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                FilledTonalIconButton(
                    onClick = onSkipBackward,
                    shape = CircleShape,
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Replay10,
                        contentDescription = "Skip back 15s",
                        modifier = Modifier.size(28.dp)
                    )
                }

                FilledIconButton(
                    onClick = onTogglePlayPause,
                    shape = RoundedCornerShape(bigButtonCorner),
                    modifier = Modifier.size(width = 88.dp, height = 76.dp)
                ) {
                    if (playbackState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 3.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(38.dp)
                        )
                    }
                }

                FilledTonalIconButton(
                    onClick = onSkipForward,
                    shape = CircleShape,
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Forward30,
                        contentDescription = "Skip forward 30s",
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
                speeds.forEach { speed ->
                    val selected = kotlin.math.abs(playbackState.playbackSpeed - speed) < 0.05f
                    FilterChip(
                        selected = selected,
                        onClick = { onSpeedSelected(speed) },
                        label = { Text("${speed}x") }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                if (current.episode.downloadState == DownloadState.DOWNLOADED) {
                    AssistChip(
                        onClick = { onDeleteDownload(current.episode) },
                        label = { Text("Remove offline copy") },
                        leadingIcon = {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                        }
                    )
                } else {
                    AssistChip(
                        onClick = { onDownloadEpisode(current.episode) },
                        label = { Text("Download for offline") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                        }
                    )
                }
            }

            if (current.episode.description.isNotBlank()) {
                Spacer(Modifier.height(20.dp))
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Show Notes",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = current.episode.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
