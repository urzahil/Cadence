package rocks.urzahil.cadence.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.preferences.DailyRefreshSettings
import rocks.urzahil.cadence.data.preferences.GPodderConfig
import rocks.urzahil.cadence.data.preferences.PlaybackPreferences
import rocks.urzahil.cadence.data.preferences.PodcastListLayout
import rocks.urzahil.cadence.data.refresh.DailyRefreshScheduler
import rocks.urzahil.cadence.data.repository.PodcastRepository
import rocks.urzahil.cadence.data.repository.runCatchingCancellable
import rocks.urzahil.cadence.playback.PlaybackController
import rocks.urzahil.cadence.playback.PlaybackPosition
import rocks.urzahil.cadence.playback.PlaybackUiState
import rocks.urzahil.cadence.ui.util.mergeReorderedSubset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

enum class EpisodeFilter(val label: String) {
    ALL("All"),
    DOWNLOADED("Downloaded")
}

/** A snackbar message, optionally with an action such as "Undo". */
data class UiMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

class MainViewModel(
    private val repository: PodcastRepository,
    private val playbackController: PlaybackController,
    private val dailyRefreshScheduler: DailyRefreshScheduler
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(EpisodeFilter.ALL)
    val selectedFilter: StateFlow<EpisodeFilter> = _selectedFilter.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()
    private var refreshJob: Job? = null

    // One flag per operation, so e.g. an OPML import doesn't disable the "Add RSS" dialog and
    // one operation finishing can't clear another's busy state.
    private val _isSubscribing = MutableStateFlow(false)
    val isSubscribing: StateFlow<Boolean> = _isSubscribing.asStateFlow()

    private val _isImportingOpml = MutableStateFlow(false)
    val isImportingOpml: StateFlow<Boolean> = _isImportingOpml.asStateFlow()

    private val _isConnectingGPodder = MutableStateFlow(false)
    val isConnectingGPodder: StateFlow<Boolean> = _isConnectingGPodder.asStateFlow()

    // A channel, not a SharedFlow: messages wait for a collector instead of being dropped.
    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state
    val playbackPosition: StateFlow<PlaybackPosition> = playbackController.position

    val podcasts: StateFlow<List<PodcastEntity>> = repository.observeSubscribedPodcasts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val upNextEpisodes: StateFlow<List<EpisodeWithPodcast>> = combine(
        repository.observeUpNext(),
        _selectedFilter
    ) { episodes, filter ->
        when (filter) {
            EpisodeFilter.ALL -> episodes
            EpisodeFilter.DOWNLOADED -> episodes.filter { it.episode.downloadState == DownloadState.DOWNLOADED }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether the user has put Up Next in an order of their own (offers "Sort oldest first"). */
    val hasCustomUpNextOrder: StateFlow<Boolean> = repository.observeHasUpNextOrder()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val gPodderConfig: StateFlow<GPodderConfig> = repository.syncPreferences.gPodderConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GPodderConfig())

    val playbackPreferences: StateFlow<PlaybackPreferences> = repository.syncPreferences.playbackPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlaybackPreferences())

    val podcastListLayout: StateFlow<PodcastListLayout> = repository.syncPreferences.podcastListLayout
        .stateIn(viewModelScope, SharingStarted.Eagerly, PodcastListLayout.GRID)

    val dailyRefreshSettings: StateFlow<DailyRefreshSettings> = repository.syncPreferences.dailyRefreshSettings
        .stateIn(viewModelScope, SharingStarted.Eagerly, DailyRefreshSettings())

    val lastFeedRefreshEpochMs: StateFlow<Long> = repository.syncPreferences.lastFeedRefreshEpochMs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val downloadedBytes: StateFlow<Long> = repository.observeDownloadedBytes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    init {
        playbackController.connect()
        runStartupTasksOnce()
        viewModelScope.launch {
            repository.downloadStorageFailures.collect { episode ->
                post("Not enough storage to download \"${episode.title}\". Free up some space and try again.")
            }
        }
        viewModelScope.launch {
            playbackController.errors.collect { message -> post(message) }
        }
    }

    /** Runs once per app process launch. (The daily background refresh is DailyRefreshWorker.) */
    private fun runStartupTasksOnce() {
        if (hasRunStartupTasks.compareAndSet(false, true)) {
            _isRefreshing.value = true
            val job = viewModelScope.launch {
                runCatchingCancellable { repository.runStartupMaintenance() }
                _isRefreshing.value = false
                refreshAll(isStartup = true)
                refreshJob?.join()
            }
            // If the screen goes away before startup finished (its scope is cancelled), let the
            // next ViewModel in this process run it again instead of skipping it.
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) hasRunStartupTasks.set(false)
            }
        }
    }

    private fun post(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _messages.trySend(UiMessage(text, actionLabel, onAction))
    }

    fun setFilter(filter: EpisodeFilter) {
        _selectedFilter.value = filter
    }

    fun setPodcastListLayout(layout: PodcastListLayout) {
        viewModelScope.launch { repository.syncPreferences.setPodcastListLayout(layout) }
    }

    fun setSkipBackwardSec(seconds: Int) {
        viewModelScope.launch { repository.syncPreferences.setSkipBackwardSec(seconds) }
    }

    fun setSkipForwardSec(seconds: Int) {
        viewModelScope.launch { repository.syncPreferences.setSkipForwardSec(seconds) }
    }

    fun setAutoDownloadNewEpisodes(enabled: Boolean) {
        viewModelScope.launch { repository.syncPreferences.setAutoDownloadNewEpisodes(enabled) }
    }

    fun setAutoDownloadUnmeteredOnly(enabled: Boolean) {
        viewModelScope.launch { repository.syncPreferences.setAutoDownloadUnmeteredOnly(enabled) }
    }

    fun setAutoPlayNext(enabled: Boolean) {
        viewModelScope.launch { repository.syncPreferences.setAutoPlayNext(enabled) }
    }

    fun setShowRemainingTime(enabled: Boolean) {
        viewModelScope.launch { repository.syncPreferences.setShowRemainingTime(enabled) }
    }

    /**
     * Saves the order the user dragged the shown Up Next episodes into. With a filter on, only
     * part of Up Next is shown: the hidden episodes keep their places around the moved ones.
     */
    fun reorderUpNext(shownGuids: List<String>) {
        viewModelScope.launch {
            val fullOrder = repository.getUpNext().map { it.episode.guid }
            repository.setUpNextOrder(mergeReorderedSubset(fullOrder, shownGuids))
        }
    }

    /** Puts Up Next back to oldest first, with Undo. */
    fun resetUpNextOrder() {
        viewModelScope.launch {
            val previous = repository.getUpNext().map { it.episode.guid }
            repository.clearUpNextOrder()
            post("Up Next sorted oldest first", actionLabel = "Undo") {
                viewModelScope.launch { repository.setUpNextOrder(previous) }
            }
        }
    }

    fun setAutoDeletePlayedDownloads(enabled: Boolean) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDeletePlayedDownloads(enabled)
            if (enabled) repository.cleanupOldPlayedDownloads()
        }
    }

    fun setAutoDeletePlayedHours(hours: Int) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDeletePlayedHours(hours)
            repository.cleanupOldPlayedDownloads()
        }
    }

    fun setDailyRefreshEnabled(enabled: Boolean) =
        updateDailyRefresh { repository.syncPreferences.setDailyRefreshEnabled(enabled) }

    fun setDailyRefreshTime(hour: Int, minute: Int) =
        updateDailyRefresh { repository.syncPreferences.setDailyRefreshTime(hour, minute) }

    fun setDailyRefreshUnmeteredOnly(enabled: Boolean) =
        updateDailyRefresh { repository.syncPreferences.setDailyRefreshUnmeteredOnly(enabled) }

    fun setDailyRefreshChargingOnly(enabled: Boolean) =
        updateDailyRefresh { repository.syncPreferences.setDailyRefreshChargingOnly(enabled) }

    /** Saves a daily refresh setting, then re-queues the job with the stored settings. */
    private fun updateDailyRefresh(save: suspend () -> Unit) {
        viewModelScope.launch {
            save()
            dailyRefreshScheduler.reschedule(repository.syncPreferences.getDailyRefreshSettings())
        }
    }

    fun observePodcast(feedUrl: String): Flow<PodcastEntity?> = repository.observePodcast(feedUrl)

    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>> =
        repository.observeEpisodesForPodcast(feedUrl)

    fun observeEpisode(guid: String): Flow<EpisodeWithPodcast?> = repository.observeEpisode(guid)

    /**
     * Called whenever the app comes back to the foreground. Refreshes quietly, but only if the
     * last refresh is older than [FOREGROUND_REFRESH_MIN_INTERVAL_MS], so quick app switches,
     * rotations and the launch itself (already covered by the startup refresh) cost nothing.
     */
    fun onAppForegrounded() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            val lastRefresh = repository.syncPreferences.lastFeedRefreshEpochMs.first()
            if (System.currentTimeMillis() - lastRefresh >= FOREGROUND_REFRESH_MIN_INTERVAL_MS) {
                refreshAll(isStartup = true)
            }
        }
    }

    fun refreshAll(isStartup: Boolean = false) {
        // Checked and set synchronously so two quick calls can't both start a refresh.
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        refreshJob = viewModelScope.launch {
            runCatchingCancellable {
                repository.refreshAll()
            }.onSuccess { summary ->
                if (!isStartup) {
                    val msg = buildString {
                        if (summary.gPodderSynced) append("gPodder synced • ")
                        if (summary.gPodderError != null) append("${summary.gPodderError} • ")
                        append("${summary.feedsRefreshed} feed(s) updated")
                        if (summary.feedErrors > 0) append(" (${summary.feedErrors} failed)")
                    }
                    post(msg)
                } else if (summary.gPodderError != null) {
                    post("Sync warning: ${summary.gPodderError}")
                }
            }.onFailure { err ->
                post("Refresh failed: ${err.message ?: "Unknown error"}")
            }
            _isRefreshing.value = false
        }
    }

    /** [onResult] receives null on success or an error message to show next to the input. */
    fun subscribeToFeed(feedUrl: String, onResult: (String?) -> Unit) {
        if (feedUrl.isBlank()) return
        viewModelScope.launch {
            _isSubscribing.value = true
            runCatchingCancellable {
                repository.subscribeToFeed(feedUrl)
            }.onSuccess { podcast ->
                post("Subscribed to ${podcast.title}")
                onResult(null)
            }.onFailure { err ->
                onResult("Could not add feed: ${err.message ?: "Invalid RSS URL"}")
            }
            _isSubscribing.value = false
        }
    }

    fun unsubscribeFromFeed(feedUrl: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            // Unsubscribing deletes the show's episodes, so stop first: that saves the position
            // while the row is still there, and leaves nothing playing that has no episode.
            if (playbackState.value.currentEpisode?.episode?.podcastFeedUrl == feedUrl) {
                playbackController.stopAndClear()
                playbackController.awaitPendingSave()
            }
            // Unguarded, a failure here (deleting a download, writing the row) reached
            // viewModelScope uncaught and took the app down.
            runCatchingCancellable { repository.unsubscribeFromFeed(feedUrl) }
                .onSuccess {
                    post("Unsubscribed from show")
                    // Only now: leaving the screen would hide the failure.
                    onDone()
                }
                .onFailure { err -> post("Could not unsubscribe: ${err.message ?: "unknown error"}") }
        }
    }

    fun importOpml(uri: Uri) {
        viewModelScope.launch {
            _isImportingOpml.value = true
            runCatchingCancellable {
                repository.importOpml(uri)
            }.onSuccess { result ->
                val failed = if (result.failed > 0) ", ${result.failed} failed" else ""
                post("Imported ${result.imported} podcast(s) from OPML$failed")
            }.onFailure { err ->
                post("OPML import failed: ${err.message ?: "Invalid file"}")
            }
            _isImportingOpml.value = false
        }
    }

    suspend fun exportOpml(): String = repository.exportOpml()

    fun playOrToggle(item: EpisodeWithPodcast) {
        val current = playbackState.value.currentEpisode
        if (current?.episode?.guid == item.episode.guid) {
            playbackController.togglePlayPause()
        } else {
            playbackController.playEpisode(item)
        }
    }

    fun togglePlayPause() = playbackController.togglePlayPause()
    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)
    fun skipBackward() = playbackController.skipBackward(playbackPreferences.value.skipBackwardSec)
    fun skipForward() = playbackController.skipForward(playbackPreferences.value.skipForwardSec)
    fun stopPlayback() = playbackController.stopAndClear()
    fun setPlaybackSpeed(speed: Float) = playbackController.setPlaybackSpeed(speed)

    fun downloadEpisode(episode: EpisodeEntity) {
        repository.downloadEpisode(episode)
    }

    fun cancelDownload(guid: String) {
        repository.cancelDownload(guid)
    }

    fun deleteDownload(episode: EpisodeEntity) {
        viewModelScope.launch {
            repository.deleteDownload(episode)
            post("Deleted local download")
        }
    }

    fun clearAllDownloads() {
        viewModelScope.launch {
            repository.clearAllDownloads()
            post("Cleared all downloaded episodes")
        }
    }

    fun togglePlayed(episode: EpisodeEntity) {
        markEpisodesPlayed(listOf(episode), !episode.isPlayed)
    }

    /** Marks every unplayed episode of the given shows as played, with Undo. */
    fun markPodcastsPlayed(feedUrls: List<String>) {
        if (feedUrls.isEmpty()) return
        viewModelScope.launch {
            val unplayed = repository.getUnplayedEpisodes(feedUrls)
            if (unplayed.isEmpty()) {
                post("No unplayed episodes")
            } else {
                markEpisodesPlayed(unplayed, isPlayed = true)
            }
        }
    }

    /** Marks episodes played/unplayed and offers an Undo that restores each one's previous state. */
    fun markEpisodesPlayed(episodes: List<EpisodeEntity>, isPlayed: Boolean) {
        if (episodes.isEmpty()) return
        viewModelScope.launch {
            // Captured fresh from the database, position included: Undo must give back
            // listening progress, not just the played flag (marking resets the position).
            val previous = repository.getPlayStates(episodes.map { it.guid })
            repository.setEpisodesPlayed(episodes.map { it.guid }, isPlayed)
            val label = if (isPlayed) "played" else "unplayed"
            val text = if (episodes.size == 1) "Marked as $label" else "Marked ${episodes.size} episodes as $label"
            post(text, actionLabel = "Undo") {
                // Only the episodes whose state actually changed need reverting.
                val changed = previous.filter { it.isPlayed != isPlayed }
                viewModelScope.launch { repository.restorePlayStates(changed) }
            }
        }
    }

    fun connectGPodder(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String,
        onConnected: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isConnectingGPodder.value = true
            runCatchingCancellable {
                repository.testAndSaveGPodderConfig(serverUrl, username, password, deviceId)
            }.onSuccess {
                onConnected()
                post("Connected to gPodder server! Syncing now...")
                refreshAll(isStartup = false)
            }.onFailure { err ->
                post(err.message ?: "Could not connect to gPodder server")
            }
            _isConnectingGPodder.value = false
        }
    }

    fun disconnectGPodder() {
        viewModelScope.launch {
            repository.disconnectGPodder()
            post("Disconnected from gPodder")
        }
    }

    companion object {
        private val hasRunStartupTasks = AtomicBoolean(false)
        private const val FOREGROUND_REFRESH_MIN_INTERVAL_MS = 15 * 60 * 1000L

        fun factory(
            repository: PodcastRepository,
            playbackController: PlaybackController,
            dailyRefreshScheduler: DailyRefreshScheduler
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(repository, playbackController, dailyRefreshScheduler) as T
            }
        }
    }
}
