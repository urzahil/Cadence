package rocks.urzahil.cadence.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Podcasts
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.playback.PlaybackPosition
import rocks.urzahil.cadence.playback.PlaybackUiState
import rocks.urzahil.cadence.ui.EpisodeFilter
import rocks.urzahil.cadence.ui.components.EpisodeCard
import rocks.urzahil.cadence.ui.components.SelectionActionBar
import rocks.urzahil.cadence.ui.util.FormatUtils
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun HomeScreen(
    episodes: List<EpisodeWithPodcast>,
    selectedFilter: EpisodeFilter,
    isRefreshing: Boolean,
    lastRefreshEpochMs: Long,
    playbackState: PlaybackUiState,
    playbackPosition: State<PlaybackPosition>,
    hasCustomOrder: Boolean,
    showRemainingTime: Boolean,
    onSelectFilter: (EpisodeFilter) -> Unit,
    onRefresh: () -> Unit,
    onReorder: (List<String>) -> Unit,
    onResetOrder: () -> Unit,
    onOpenEpisode: (String) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onDownloadEpisode: (EpisodeEntity) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteDownload: (EpisodeEntity) -> Unit,
    onTogglePlayed: (EpisodeEntity) -> Unit,
    onMarkEpisodesPlayed: (List<EpisodeEntity>) -> Unit,
    onOpenPodcast: (String) -> Unit,
    onGoToLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pullState = rememberPullToRefreshState()
    val currentGuid = playbackState.currentEpisode?.episode?.guid
    val haptics = LocalHapticFeedback.current

    var selectedGuids by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val inSelectionMode = selectedGuids.isNotEmpty()

    BackHandler(enabled = inSelectionMode) {
        selectedGuids = emptySet()
    }

    fun toggleSelection(guid: String) {
        selectedGuids = if (guid in selectedGuids) selectedGuids - guid else selectedGuids + guid
    }

    // Drop selections whose episode left the list (it finished, was marked played elsewhere,
    // or the filter hides it), so the count and the bulk action only cover what is shown.
    LaunchedEffect(episodes) {
        val shown = episodes.mapTo(HashSet()) { it.episode.guid }
        if (!shown.containsAll(selectedGuids)) selectedGuids = selectedGuids intersect shown
    }

    // The order being dragged, held here until the database reports it back, so the list
    // doesn't jump to the old order between the drop and the save. Items stay live meanwhile.
    var pendingOrder by remember { mutableStateOf<List<String>?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    val shownEpisodes = remember(episodes, pendingOrder) {
        val order = pendingOrder ?: return@remember episodes
        val byGuid = episodes.associateBy { it.episode.guid }
        val ordered = order.toSet()
        order.mapNotNull(byGuid::get) + episodes.filter { it.episode.guid !in ordered }
    }
    LaunchedEffect(episodes, isDragging) {
        val order = pendingOrder ?: return@LaunchedEffect
        if (isDragging) return@LaunchedEffect
        val guids = episodes.map { it.episode.guid }
        // Saved, or the list changed under us (an episode finished, a filter changed...).
        if (guids == order || guids.toSet() != order.toSet()) pendingOrder = null
    }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val current = (pendingOrder ?: shownEpisodes.map { it.episode.guid }).toMutableList()
        val fromIndex = current.indexOf(from.key)
        val toIndex = current.indexOf(to.key)
        if (fromIndex >= 0 && toIndex >= 0) {
            current.add(toIndex, current.removeAt(fromIndex))
            pendingOrder = current
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    // For TalkBack's "Move up" / "Move down": no dragging, saved at once.
    fun moveBy(guid: String, offset: Int) {
        val current = shownEpisodes.map { it.episode.guid }.toMutableList()
        val index = current.indexOf(guid)
        val target = index + offset
        if (index < 0 || target !in current.indices) return
        current.add(target, current.removeAt(index))
        pendingOrder = current
        onReorder(current)
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text(
                            text = if (inSelectionMode) "${selectedGuids.size} selected" else "Up Next",
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (!inSelectionMode && lastRefreshEpochMs > 0L) {
                            Text(
                                text = "Updated ${FormatUtils.formatTimestamp(context, lastRefreshEpochMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (inSelectionMode) {
                        IconButton(onClick = { selectedGuids = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear selection")
                        }
                    }
                },
                actions = {
                    if (hasCustomOrder && !inSelectionMode) {
                        IconButton(onClick = onResetOrder) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Sort,
                                contentDescription = "Sort oldest first"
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
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 4.dp,
                                // Leave room for the floating selection bar only while it is shown.
                                bottom = if (inSelectionMode) 96.dp else 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(items = shownEpisodes, key = { it.episode.guid }) { item ->
                                val isCurrent = currentGuid == item.episode.guid
                                ReorderableItem(reorderState, key = item.episode.guid) { dragging ->
                                    EpisodeCard(
                                        item = item,
                                        isCurrentEpisode = isCurrent,
                                        isPlaying = playbackState.isPlaying,
                                        livePosition = if (isCurrent) playbackPosition else null,
                                        showRemainingTime = showRemainingTime,
                                        compact = true,
                                        isSelected = item.episode.guid in selectedGuids,
                                        inSelectionMode = inSelectionMode,
                                        onClick = {
                                            if (inSelectionMode) {
                                                toggleSelection(item.episode.guid)
                                            } else {
                                                onOpenEpisode(item.episode.guid)
                                            }
                                        },
                                        onLongClick = { selectedGuids = selectedGuids + item.episode.guid },
                                        onPlayClick = { onPlayEpisode(item) },
                                        onDownloadClick = { onDownloadEpisode(item.episode) },
                                        onCancelDownloadClick = { onCancelDownload(item.episode.guid) },
                                        onDeleteDownloadClick = { onDeleteDownload(item.episode) },
                                        onTogglePlayedClick = { onTogglePlayed(item.episode) },
                                        onOpenPodcastClick = { onOpenPodcast(item.podcast.feedUrl) },
                                        trailingAction = {
                                            // No dragging while selecting: a tap on the card toggles it.
                                            if (!inSelectionMode) IconButton(
                                                onClick = {},
                                                modifier = Modifier
                                                    .draggableHandle(
                                                        onDragStarted = {
                                                            isDragging = true
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        },
                                                        onDragStopped = {
                                                            isDragging = false
                                                            // Dropping an item back where it came
                                                            // from is not a reorder: saving it
                                                            // would switch Up Next to a custom
                                                            // order and offer to reset it, for a
                                                            // list that never changed.
                                                            val dbOrder = episodes.map { e -> e.episode.guid }
                                                            pendingOrder
                                                                ?.takeIf { it != dbOrder }
                                                                ?.let(onReorder)
                                                        }
                                                    )
                                                    .semantics {
                                                        customActions = listOf(
                                                            CustomAccessibilityAction("Move up") {
                                                                moveBy(item.episode.guid, -1)
                                                                true
                                                            },
                                                            CustomAccessibilityAction("Move down") {
                                                                moveBy(item.episode.guid, 1)
                                                                true
                                                            }
                                                        )
                                                    }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DragHandle,
                                                    contentDescription = "Reorder ${item.episode.title}",
                                                    tint = if (dragging) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        SelectionActionBar(
                            visible = inSelectionMode,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            Button(
                                onClick = {
                                    onMarkEpisodesPlayed(
                                        shownEpisodes.filter { it.episode.guid in selectedGuids }.map { it.episode }
                                    )
                                    selectedGuids = emptySet()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Mark played")
                            }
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
