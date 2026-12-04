package rocks.urzahil.cadence.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.preferences.PodcastListLayout
import rocks.urzahil.cadence.ui.components.PodcastArtwork
import rocks.urzahil.cadence.ui.components.SelectionActionBar

@Composable
fun LibraryScreen(
    podcasts: List<PodcastEntity>,
    layout: PodcastListLayout,
    isRefreshing: Boolean,
    isBusy: Boolean,
    onRefresh: () -> Unit,
    onSubscribeFeed: (url: String, onResult: (error: String?) -> Unit) -> Unit,
    onOpenPodcast: (String) -> Unit,
    onMarkPodcastsPlayed: (feedUrls: List<String>) -> Unit,
    onChangeLayout: (PodcastListLayout) -> Unit,
    modifier: Modifier = Modifier
) {
    val pullState = rememberPullToRefreshState()
    var showAddDialog by remember { mutableStateOf(false) }
    var selectedFeeds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val inSelectionMode = selectedFeeds.isNotEmpty()

    // Drop selections whose show was unsubscribed meanwhile.
    LaunchedEffect(podcasts) {
        val subscribed = podcasts.mapTo(HashSet()) { it.feedUrl }
        if (!subscribed.containsAll(selectedFeeds)) selectedFeeds = selectedFeeds intersect subscribed
    }

    BackHandler(enabled = inSelectionMode) {
        selectedFeeds = emptySet()
    }

    fun toggleSelection(feedUrl: String) {
        selectedFeeds = if (feedUrl in selectedFeeds) selectedFeeds - feedUrl else selectedFeeds + feedUrl
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = if (inSelectionMode) "${selectedFeeds.size} selected" else "Podcasts",
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                navigationIcon = {
                    if (inSelectionMode) {
                        IconButton(onClick = { selectedFeeds = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear selection")
                        }
                    }
                },
                actions = {
                    if (!inSelectionMode && podcasts.isNotEmpty()) {
                        val showList = layout == PodcastListLayout.GRID
                        IconButton(
                            onClick = {
                                onChangeLayout(if (showList) PodcastListLayout.LIST else PodcastListLayout.GRID)
                            }
                        ) {
                            Icon(
                                imageVector = if (showList) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                                contentDescription = if (showList) "Show as list" else "Show as grid"
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (!inSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = { showAddDialog = true },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text("Add RSS") }
                )
            }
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
            if (podcasts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RssFeed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(56.dp)
                        )
                        Text(
                            text = "Your library is empty",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Paste an RSS feed URL or import an OPML file to subscribe to podcasts.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val bottomPadding = if (inSelectionMode) 96.dp else 88.dp // clears the selection bar or FAB
                val onCardClick = { feedUrl: String ->
                    if (inSelectionMode) toggleSelection(feedUrl) else onOpenPodcast(feedUrl)
                }
                val onCardLongClick = { feedUrl: String -> selectedFeeds = selectedFeeds + feedUrl }

                when (layout) {
                    PodcastListLayout.GRID -> LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        gridItems(podcasts, key = { it.feedUrl }) { podcast ->
                            PodcastCard(
                                isSelected = podcast.feedUrl in selectedFeeds,
                                inSelectionMode = inSelectionMode,
                                onClick = { onCardClick(podcast.feedUrl) },
                                onLongClick = { onCardLongClick(podcast.feedUrl) }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    PodcastArtwork(
                                        url = podcast.artworkUrl,
                                        contentDescription = null,
                                        cornerRadius = 18.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    PodcastTitleAndAuthor(podcast, titleMaxLines = 2)
                                }
                            }
                        }
                    }

                    PodcastListLayout.LIST -> LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(podcasts, key = { it.feedUrl }) { podcast ->
                            PodcastCard(
                                isSelected = podcast.feedUrl in selectedFeeds,
                                inSelectionMode = inSelectionMode,
                                onClick = { onCardClick(podcast.feedUrl) },
                                onLongClick = { onCardLongClick(podcast.feedUrl) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(8.dp)
                                ) {
                                    PodcastArtwork(
                                        url = podcast.artworkUrl,
                                        contentDescription = null,
                                        cornerRadius = 12.dp,
                                        modifier = Modifier.size(56.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        PodcastTitleAndAuthor(podcast, titleMaxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SelectionActionBar(
                visible = inSelectionMode,
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Button(
                    onClick = {
                        onMarkPodcastsPlayed(podcasts.map { it.feedUrl }.filter { it in selectedFeeds })
                        selectedFeeds = emptySet()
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

    if (showAddDialog) {
        var error by remember { mutableStateOf<String?>(null) }
        AddRssDialog(
            isBusy = isBusy,
            error = error,
            onDismiss = { if (!isBusy) showAddDialog = false },
            onConfirm = { url ->
                error = null
                onSubscribeFeed(url) { result ->
                    if (result == null) showAddDialog = false else error = result
                }
            }
        )
    }
}

/** The selectable, long-pressable card shared by the grid and list layouts. */
@Composable
private fun PodcastCard(
    isSelected: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    content: @Composable () -> Unit
) {
    ElevatedCard(
        shape = MaterialTheme.shapes.large,
        colors = if (isSelected) {
            CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            )
        } else {
            CardDefaults.elevatedCardColors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isSelected) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
                } else {
                    Modifier
                }
            )
            .clip(MaterialTheme.shapes.large)
            .semantics { selected = isSelected }
            .combinedClickable(
                onClickLabel = if (inSelectionMode) "Toggle selection" else "Open podcast",
                onLongClickLabel = "Select",
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        content()
    }
}

@Composable
private fun PodcastTitleAndAuthor(podcast: PodcastEntity, titleMaxLines: Int) {
    Text(
        text = podcast.title,
        style = MaterialTheme.typography.titleSmall,
        maxLines = titleMaxLines,
        overflow = TextOverflow.Ellipsis
    )
    if (podcast.author.isNotBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = podcast.author,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AddRssDialog(
    isBusy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var feedUrl by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { Icon(Icons.Rounded.RssFeed, contentDescription = null) },
        title = { Text("Subscribe by RSS URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter the direct RSS or Atom feed URL of the podcast you want to follow.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = feedUrl,
                    onValueChange = { feedUrl = it },
                    label = { Text("RSS Feed URL") },
                    placeholder = { Text("https://example.com/feed.xml") },
                    singleLine = true,
                    enabled = !isBusy,
                    isError = error != null,
                    supportingText = error?.let { message -> { Text(message) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (feedUrl.isNotBlank() && !isBusy) onConfirm(feedUrl) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(feedUrl) },
                enabled = feedUrl.isNotBlank() && !isBusy
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .semantics { contentDescription = "Subscribing" },
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Subscribe")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) {
                Text("Cancel")
            }
        }
    )
}
