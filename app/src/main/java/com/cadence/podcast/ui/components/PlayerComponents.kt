package com.cadence.podcast.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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

@OptIn(ExperimentalFoundationApi::class)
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
    currentPositionMs: Long = item.episode.positionMs,
    currentDurationMs: Long = item.episode.durationMs,
    isSelected: Boolean = false,
    inSelectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onOpenPodcastClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val episode = item.episode
    val effectivePosMs = if (isCurrentEpisode) currentPositionMs else episode.positionMs
    val effectiveDurMs = if (isCurrentEpisode && currentDurationMs > 0L) currentDurationMs else episode.durationMs
    val artworkUrl = episode.artworkUrl.ifBlank { item.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (isCurrentEpisode && isPlaying) 14.dp else 24.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "episodePlayCorner"
    )

    ElevatedCard(
        shape = MaterialTheme.shapes.large,
        colors = if (isSelected) {
            CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            )
        } else {
            CardDefaults.elevatedCardColors()
        },
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.large
                    )
                } else {
                    Modifier
                }
            )
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClick = onPlayClick,
                onLongClick = onLongClick
            )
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
                    val context = LocalContext.current
                    val metaText = buildString {
                        val date = FormatUtils.formatDateShort(context, episode.publishedAtEpochMs)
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

                if (inSelectionMode) {
                    IconButton(
                        onClick = onPlayClick,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "Selected" else "Not selected",
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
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
            }

            if (effectivePosMs > 0 && effectiveDurMs > 0 && !episode.isPlayed) {
                Spacer(Modifier.height(10.dp))
                val progress = (effectivePosMs.toFloat() / effectiveDurMs.toFloat()).coerceIn(0f, 1f)
                val remainingMs = (effectiveDurMs - effectivePosMs).coerceAtLeast(0L)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${FormatUtils.formatDuration(effectivePosMs)} played",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${FormatUtils.formatDuration(remainingMs)} left",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(4.dp))
                LinearWavyProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    stopSize = 0.dp,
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
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val current = playbackState.currentEpisode ?: return
    val artworkUrl = current.episode.artworkUrl.ifBlank { current.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 12.dp else 22.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "miniPlayCorner"
    )

    key(current.episode.guid) {
        val dismissState = rememberSwipeToDismissBoxState()
        LaunchedEffect(dismissState.currentValue) {
            if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                onDismiss()
            }
        }

        SwipeToDismissBox(
            state = dismissState,
            modifier = modifier,
            backgroundContent = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f))
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                        Alignment.CenterEnd
                    } else {
                        Alignment.CenterStart
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = "Stop and dismiss",
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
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
                        stopSize = 0.dp,
                        amplitude = { if (playbackState.isPlaying) 1f else 0f }
                    )
                }
            }
        }
    }
}

@Composable
fun NowPlayingSheet(
    playbackState: PlaybackUiState,
    skipBackwardSec: Int,
    skipForwardSec: Int,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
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
                track = { state ->
                    SliderDefaults.Track(
                        sliderState = state,
                        drawStopIndicator = null
                    )
                },
                modifier = Modifier.fillMaxWidth()
            )

            val isDownloaded = playbackState.isOfflinePlayback ||
                current.episode.downloadState == DownloadState.DOWNLOADED

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = FormatUtils.formatDuration(displayedPositionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isDownloaded) {
                    Text(
                        text = "Streaming",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledTonalIconButton(
                        onClick = onSkipBackward,
                        shape = CircleShape,
                        modifier = Modifier.size(56.dp)
                    ) {
                        val backIcon = when (skipBackwardSec) {
                            5 -> Icons.Rounded.Replay5
                            10 -> Icons.Rounded.Replay10
                            30 -> Icons.Rounded.Replay30
                            else -> Icons.Rounded.FastRewind
                        }
                        Icon(
                            imageVector = backIcon,
                            contentDescription = "Skip back ${skipBackwardSec}s",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "-${skipBackwardSec}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledTonalIconButton(
                        onClick = onSkipForward,
                        shape = CircleShape,
                        modifier = Modifier.size(56.dp)
                    ) {
                        val forwardIcon = when (skipForwardSec) {
                            5 -> Icons.Rounded.Forward5
                            10 -> Icons.Rounded.Forward10
                            30 -> Icons.Rounded.Forward30
                            else -> Icons.Rounded.FastForward
                        }
                        Icon(
                            imageVector = forwardIcon,
                            contentDescription = "Skip forward ${skipForwardSec}s",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "+${skipForwardSec}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!isDownloaded) {
                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    when (current.episode.downloadState) {
                        DownloadState.DOWNLOADING -> {
                            AssistChip(
                                onClick = { onCancelDownload(current.episode.guid) },
                                label = {
                                    val pct = (current.episode.downloadProgress * 100).toInt()
                                    Text("Downloading $pct%")
                                },
                                leadingIcon = {
                                    CircularProgressIndicator(
                                        progress = { current.episode.downloadProgress },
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
                        else -> {
                            AssistChip(
                                onClick = { onDownloadEpisode(current.episode) },
                                label = {
                                    Text(if (current.episode.downloadState == DownloadState.FAILED) "Retry Download" else "Download")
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
                    }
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
