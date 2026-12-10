package rocks.urzahil.cadence.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.playback.PlaybackPosition
import rocks.urzahil.cadence.playback.PlaybackUiState
import rocks.urzahil.cadence.ui.util.FormatUtils

/** Speeds offered by the playback-speed control, cycled in order. */
val PLAYBACK_SPEEDS = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.75f, 2.0f)

private val PressSpring = spring<Dp>(
    stiffness = Spring.StiffnessMediumLow,
    dampingRatio = Spring.DampingRatioMediumBouncy
)

@Composable
fun PodcastArtwork(
    url: String,
    contentDescription: String?,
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

/** Download / progress+cancel / downloaded+delete chip, shared by every episode surface. */
@Composable
fun DownloadChip(
    episode: EpisodeEntity,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    when (episode.downloadState) {
        DownloadState.NONE, DownloadState.FAILED -> AssistChip(
            onClick = onDownload,
            enabled = enabled,
            modifier = modifier,
            label = { Text(if (episode.downloadState == DownloadState.FAILED) "Retry download" else "Download") },
            leadingIcon = {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        )
        DownloadState.DOWNLOADING -> {
            // A negative progress means the server sent no size: show bytes so far instead.
            val sizeUnknown = episode.downloadProgress < 0f
            val pct = (episode.downloadProgress.coerceAtLeast(0f) * 100).toInt()
            val soFar = episode.fileSizeBytes.takeIf { it > 0L }?.let { FormatUtils.formatFileSize(it) }
            val label = when {
                !sizeUnknown -> "Downloading $pct%"
                soFar != null -> "Downloading… $soFar"
                else -> "Downloading…"
            }
            val description = if (sizeUnknown) {
                "Downloading${soFar?.let { ", $it so far" }.orEmpty()}. Tap to cancel."
            } else {
                "Downloading $pct percent. Tap to cancel."
            }
            AssistChip(
                onClick = onCancel,
                enabled = enabled,
                modifier = modifier.semantics { contentDescription = description },
                label = { Text(label) },
                leadingIcon = {
                    if (sizeUnknown) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        CircularProgressIndicator(
                            progress = { episode.downloadProgress },
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    }
                },
                trailingIcon = {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            )
        }
        DownloadState.DOWNLOADED -> AssistChip(
            onClick = onDelete,
            enabled = enabled,
            modifier = modifier.semantics { contentDescription = "Downloaded. Tap to delete the download." },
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
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        )
    }
}

@Composable
fun PlayedToggle(
    isPlayed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    IconToggleButton(checked = isPlayed, onCheckedChange = { onToggle() }, enabled = enabled, modifier = modifier) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = if (isPlayed) "Played. Mark as unplayed" else "Mark as played",
            tint = if (isPlayed) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
            }
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * Tapping the card calls [onClick] (open details, or toggle selection in selection mode);
 * the round button plays/pauses. [livePosition] is passed straight to [EpisodeCardProgress]
 * and never read here, so position ticks recompose that row rather than the whole card.
 */
@Composable
fun EpisodeCard(
    item: EpisodeWithPodcast,
    isCurrentEpisode: Boolean,
    isPlaying: Boolean,
    livePosition: State<PlaybackPosition>?,
    onClick: () -> Unit,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onTogglePlayedClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Show the time left instead of the episode's full length on the right of the progress bar. */
    showRemainingTime: Boolean = false,
    /** Tighter padding, smaller artwork and play button, for denser lists such as Up Next. */
    compact: Boolean = false,
    isSelected: Boolean = false,
    inSelectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onOpenPodcastClick: (() -> Unit)? = null,
    /** Shown at the end of the bottom row, e.g. a handle to drag the card to another place. */
    trailingAction: (@Composable () -> Unit)? = null
) {
    val episode = item.episode
    val artworkUrl = episode.artworkUrl.ifBlank { item.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (isCurrentEpisode && isPlaying) 14.dp else 24.dp,
        animationSpec = PressSpring,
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
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
                } else {
                    Modifier
                }
            )
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(
                onClickLabel = if (inSelectionMode) "Toggle selection" else "Open episode details",
                onLongClickLabel = if (onLongClick != null) "Select" else null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else 16.dp,
                vertical = if (compact) 6.dp else 10.dp
            )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp)
            ) {
                PodcastArtwork(
                    url = artworkUrl,
                    contentDescription = null,
                    cornerRadius = if (compact) 12.dp else 16.dp,
                    modifier = Modifier
                        .size(if (compact) 48.dp else 56.dp)
                        .then(
                            if (onOpenPodcastClick != null && !inSelectionMode) {
                                Modifier.clickable(
                                    onClickLabel = "Open ${item.podcast.title}",
                                    onClick = onOpenPodcastClick
                                )
                            } else {
                                Modifier
                            }
                        )
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.podcast.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!compact) Spacer(Modifier.height(2.dp))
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
                    Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                    Text(
                        text = episodeMetaText(episode),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (inSelectionMode) {
                    IconButton(onClick = onClick, modifier = Modifier.size(if (compact) 40.dp else 46.dp)) {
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
                        modifier = Modifier.size(if (compact) 40.dp else 46.dp)
                    ) {
                        Icon(
                            imageVector = if (isCurrentEpisode && isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isCurrentEpisode && isPlaying) {
                                "Pause ${episode.title}"
                            } else {
                                "Play ${episode.title}"
                            }
                        )
                    }
                }
            }

            EpisodeCardProgress(
                episode = episode,
                livePosition = livePosition.takeIf { isCurrentEpisode },
                isPlaying = isCurrentEpisode && isPlaying,
                showRemainingTime = showRemainingTime
            )

            Spacer(Modifier.height(if (compact) 0.dp else 6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // In selection mode a tap anywhere on the card toggles selection.
                DownloadChip(
                    episode = episode,
                    onDownload = onDownloadClick,
                    onCancel = onCancelDownloadClick,
                    onDelete = onDeleteDownloadClick,
                    enabled = !inSelectionMode
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayedToggle(
                        isPlayed = episode.isPlayed,
                        onToggle = onTogglePlayedClick,
                        enabled = !inSelectionMode
                    )
                    trailingAction?.invoke()
                }
            }
        }
    }
}

/**
 * The card's progress row, shown only once there is progress to show.
 *
 * [livePosition] is read here and nowhere else. A `Column` content lambda is inline, so it is
 * not a recomposition scope of its own: reading the position in the card's own body restarted
 * the whole card — artwork, text, chips and all — on every tick of the position, twice a
 * second, for the episode being played. Reading it inside this function restarts only this row.
 */
@Composable
private fun EpisodeCardProgress(
    episode: EpisodeEntity,
    livePosition: State<PlaybackPosition>?,
    isPlaying: Boolean,
    showRemainingTime: Boolean
) {
    val position = if (livePosition != null) {
        val live = livePosition.value
        PlaybackPosition(
            positionMs = live.positionMs,
            durationMs = live.durationMs.takeIf { it > 0L } ?: episode.durationMs
        )
    } else {
        PlaybackPosition(episode.positionMs, episode.durationMs)
    }
    if (position.positionMs > 0 && position.durationMs > 0 && !episode.isPlayed) {
        Spacer(Modifier.height(6.dp))
        EpisodeProgress(
            position = position,
            animate = isPlaying,
            showRemainingTime = showRemainingTime
        )
    }
}

/**
 * Elapsed time on the left and, on the right, either the episode's full length or the time
 * left, as [showRemainingTime] says. The time left carries a leading minus, like the Now Playing
 * sheet's.
 */
@Composable
fun EpisodeProgress(
    position: PlaybackPosition,
    animate: Boolean,
    showRemainingTime: Boolean = false,
    modifier: Modifier = Modifier
) {
    val remainingMs = (position.durationMs - position.positionMs).coerceAtLeast(0L)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // The times are shown bare; TalkBack still says which is which.
            Text(
                text = FormatUtils.formatDuration(position.positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics {
                    contentDescription = "${FormatUtils.formatDuration(position.positionMs)} played"
                }
            )
            val trailingMs = if (showRemainingTime) remainingMs else position.durationMs
            Text(
                text = if (showRemainingTime) {
                    "-${FormatUtils.formatDuration(trailingMs)}"
                } else {
                    FormatUtils.formatDuration(trailingMs)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics {
                    contentDescription = if (showRemainingTime) {
                        "${FormatUtils.formatDuration(trailingMs)} left"
                    } else {
                        "${FormatUtils.formatDuration(trailingMs)} long"
                    }
                }
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearWavyProgressIndicator(
            progress = { position.progress },
            modifier = Modifier.fillMaxWidth(),
            stopSize = 0.dp,
            amplitude = { if (animate) 1f else 0f }
        )
    }
}

@Composable
fun episodeMetaText(episode: EpisodeEntity): String {
    val context = LocalContext.current
    return buildString {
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
}

@Composable
fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    position: State<PlaybackPosition>,
    onTogglePlayPause: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val current = playbackState.currentEpisode ?: return
    val artworkUrl = current.episode.artworkUrl.ifBlank { current.podcast.artworkUrl }
    val playCorner by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 12.dp else 22.dp,
        animationSpec = PressSpring,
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
                        contentDescription = null,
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
                    .clickable(onClickLabel = "Open player", onClick = onOpenNowPlaying)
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
                            contentDescription = null,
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
                                    contentDescription = if (playbackState.isOfflinePlayback) "Playing offline" else "Streaming",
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
                                    modifier = Modifier
                                        .size(20.dp)
                                        .semantics { contentDescription = "Buffering" },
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
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Stop playback",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    LinearWavyProgressIndicator(
                        // Read in the lambda (draw phase), so ticks don't recompose the bar.
                        progress = { position.value.progress },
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
    position: State<PlaybackPosition>,
    skipBackwardSec: Int,
    skipForwardSec: Int,
    showRemainingTime: Boolean,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBackward: () -> Unit,
    onSkipForward: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    snackbarHostState: SnackbarHostState? = null
) {
    val current = playbackState.currentEpisode ?: return
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )

    val bigButtonCorner by animateDpAsState(
        targetValue = if (playbackState.isPlaying) 24.dp else 40.dp,
        animationSpec = PressSpring,
        label = "bigPlayCorner"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        // The sheet is its own window above the app's Scaffold, so messages are shown here too.
        Box(modifier = Modifier.fillMaxWidth()) {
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
                    contentDescription = "Artwork for ${current.podcast.title}",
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

                NowPlayingScrubber(
                    position = position,
                    episodeGuid = current.episode.guid,
                    isOfflinePlayback = playbackState.isOfflinePlayback,
                    showRemainingTime = showRemainingTime,
                    onSeekTo = onSeekTo
                )

                val isDownloaded = current.episode.downloadState == DownloadState.DOWNLOADED

                Spacer(Modifier.height(20.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    SkipButton(
                        seconds = skipBackwardSec,
                        forward = false,
                        onClick = onSkipBackward
                    )

                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        shape = RoundedCornerShape(bigButtonCorner),
                        modifier = Modifier.size(width = 88.dp, height = 76.dp)
                    ) {
                        if (playbackState.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(28.dp)
                                    .semantics { contentDescription = "Buffering" },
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

                    SkipButton(
                        seconds = skipForwardSec,
                        forward = true,
                        onClick = onSkipForward
                    )
                }

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val speedLabel = FormatUtils.formatSpeed(playbackState.playbackSpeed)
                    AssistChip(
                        onClick = { onSetSpeed(nextSpeed(playbackState.playbackSpeed)) },
                        modifier = Modifier.semantics {
                            contentDescription = "Playback speed $speedLabel. Tap to change."
                        },
                        label = { Text(speedLabel) },
                        leadingIcon = {
                            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    )
                    DownloadChip(
                        episode = current.episode,
                        onDownload = { onDownloadEpisode(current.episode) },
                        onCancel = { onCancelDownload(current.episode.guid) },
                        onDelete = { onDeleteDownload(current.episode) }
                    )
                }
                if (isDownloaded && !playbackState.isOfflinePlayback) {
                    Text(
                        text = "Downloaded — plays offline next time",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                if (current.episode.description.isNotBlank()) {
                    Spacer(Modifier.height(20.dp))
                    ShowNotes(current.episode.description)
                }
            }
            if (snackbarHostState != null) {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                )
            }
        }
    }
}

/**
 * The scrubber and its two timings.
 *
 * Its own composable because it is the only part of the sheet that reads the position, which
 * ticks twice a second: the artwork, titles, transport controls, chips and show notes around
 * it would otherwise be re-evaluated on every tick for nothing.
 */
@Composable
private fun NowPlayingScrubber(
    position: State<PlaybackPosition>,
    episodeGuid: String,
    isOfflinePlayback: Boolean,
    showRemainingTime: Boolean,
    onSeekTo: (Long) -> Unit
) {
    // Non-null while the user drags the slider; the live position is ignored meanwhile.
    // Keyed on the episode, so auto-play moving on mid-drag can't seek the next one to
    // wherever the finger happened to be.
    var scrubValue by remember(episodeGuid) { mutableStateOf<Float?>(null) }

    val live = position.value
    val durationMs = live.durationMs
    val canSeek = durationMs > 0L
    val sliderValue = scrubValue ?: live.progress
    // State-based overload: the only one that takes a custom track.
    val sliderState = remember(episodeGuid) { SliderState() }
    // In a SideEffect, not during composition: the Slider reads this snapshot state itself.
    SideEffect { sliderState.value = sliderValue }
    Slider(
        state = sliderState,
        onValueChange = { scrubValue = it },
        onValueChangeFinished = {
            scrubValue?.let { onSeekTo((it * durationMs).toLong()) }
            scrubValue = null
        },
        // Unknown duration (some streams): seeking would jump to 0:00, so disable it.
        enabled = canSeek,
        // Default track draws a stop-indicator dot at the end; drop it.
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                enabled = canSeek,
                drawStopIndicator = null
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Playback position" }
    )

    val displayedPositionMs = scrubValue?.let { (it * durationMs).toLong() } ?: live.positionMs

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = FormatUtils.formatDuration(displayedPositionMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics {
                contentDescription = "${FormatUtils.formatDuration(displayedPositionMs)} played"
            }
        )
        if (!isOfflinePlayback) {
            Text(
                text = "Streaming",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        val trailingMs = if (showRemainingTime) {
            (durationMs - displayedPositionMs).coerceAtLeast(0L)
        } else {
            durationMs
        }
        val trailingText = if (canSeek) FormatUtils.formatDuration(trailingMs) else "--:--"
        Text(
            text = if (showRemainingTime && canSeek) "-$trailingText" else trailingText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics {
                contentDescription = if (showRemainingTime) "$trailingText left" else "$trailingText long"
            }
        )
    }
}

/** Next speed in [PLAYBACK_SPEEDS], wrapping around; unknown speeds snap to the next larger one. */
fun nextSpeed(current: Float): Float =
    PLAYBACK_SPEEDS.firstOrNull { it > current + 0.001f } ?: PLAYBACK_SPEEDS.first()

@Composable
private fun SkipButton(seconds: Int, forward: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(
            onClick = onClick,
            shape = CircleShape,
            modifier = Modifier.size(56.dp)
        ) {
            val icon = if (forward) {
                when (seconds) {
                    5 -> Icons.Rounded.Forward5
                    10 -> Icons.Rounded.Forward10
                    30 -> Icons.Rounded.Forward30
                    else -> Icons.Rounded.FastForward
                }
            } else {
                when (seconds) {
                    5 -> Icons.Rounded.Replay5
                    10 -> Icons.Rounded.Replay10
                    30 -> Icons.Rounded.Replay30
                    else -> Icons.Rounded.FastRewind
                }
            }
            Icon(
                imageVector = icon,
                contentDescription = if (forward) "Skip forward $seconds seconds" else "Skip back $seconds seconds",
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (forward) "+${seconds}s" else "-${seconds}s",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ShowNotes(description: String, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = "Show Notes", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
