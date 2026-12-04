package com.cadence.podcast.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cadence.podcast.data.local.DownloadState
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.data.local.PodcastEntity
import com.cadence.podcast.data.preferences.GPodderConfig
import com.cadence.podcast.data.preferences.PlaybackPreferences
import com.cadence.podcast.data.repository.PodcastRepository
import com.cadence.podcast.playback.PlaybackController
import com.cadence.podcast.playback.PlaybackUiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

enum class EpisodeFilter(val label: String) {
    ALL("All"),
    DOWNLOADED("Downloaded")
}

class MainViewModel(
    private val repository: PodcastRepository,
    val playbackController: PlaybackController
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(EpisodeFilter.ALL)
    val selectedFilter: StateFlow<EpisodeFilter> = _selectedFilter.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    val playbackState: StateFlow<PlaybackUiState> = playbackController.state

    val podcasts: StateFlow<List<PodcastEntity>> = repository.observeSubscribedPodcasts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allEpisodes: StateFlow<List<EpisodeWithPodcast>> = repository.observeRecentEpisodes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredEpisodes: StateFlow<List<EpisodeWithPodcast>> = combine(
        allEpisodes,
        _selectedFilter
    ) { episodes, filter ->
        val unplayedOnly = episodes
            .filter { !it.episode.isPlayed }
            .sortedBy { it.episode.publishedAtEpochMs }
        when (filter) {
            EpisodeFilter.ALL -> unplayedOnly
            EpisodeFilter.DOWNLOADED -> unplayedOnly.filter { it.episode.downloadState == DownloadState.DOWNLOADED }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val gPodderConfig: StateFlow<GPodderConfig> = repository.syncPreferences.gPodderConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GPodderConfig())

    val playbackPreferences: StateFlow<PlaybackPreferences> = repository.syncPreferences.playbackPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlaybackPreferences())

    val lastFeedRefreshEpochMs: StateFlow<Long> = repository.syncPreferences.lastFeedRefreshEpochMs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val downloadedBytes: StateFlow<Long> = repository.observeDownloadedBytes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    init {
        playbackController.connect()
        triggerStartupRefreshIfNeeded()
    }

    /**
     * Runs once per app process launch. Zero background OS jobs when the app is closed.
     */
    private fun triggerStartupRefreshIfNeeded() {
        if (hasRunStartupRefresh.compareAndSet(false, true)) {
            refreshAll(isStartup = true)
        }
    }

    fun setFilter(filter: EpisodeFilter) {
        _selectedFilter.value = filter
    }

    fun setSkipBackwardSec(seconds: Int) {
        viewModelScope.launch {
            repository.syncPreferences.setSkipBackwardSec(seconds)
        }
    }

    fun setSkipForwardSec(seconds: Int) {
        viewModelScope.launch {
            repository.syncPreferences.setSkipForwardSec(seconds)
        }
    }

    fun setAutoDownloadNewEpisodes(enabled: Boolean) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDownloadNewEpisodes(enabled)
        }
    }

    fun setAutoDownloadWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDownloadWifiOnly(enabled)
        }
    }

    fun setAutoDeletePlayedDownloads(enabled: Boolean) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDeletePlayedDownloads(enabled)
            if (enabled) {
                repository.cleanupOldPlayedDownloads()
            }
        }
    }

    fun setAutoDeletePlayedHours(hours: Int) {
        viewModelScope.launch {
            repository.syncPreferences.setAutoDeletePlayedHours(hours)
            repository.cleanupOldPlayedDownloads()
        }
    }

    fun observePodcast(feedUrl: String): Flow<PodcastEntity?> = repository.observePodcast(feedUrl)

    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>> =
        repository.observeEpisodesForPodcast(feedUrl)

    fun refreshAll(isStartup: Boolean = false) {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            runCatching {
                repository.refreshAll()
            }.onSuccess { summary ->
                if (!isStartup) {
                    val msg = buildString {
                        if (summary.gPodderSynced) append("gPodder synced • ")
                        if (summary.gPodderError != null) append("gPodder error: ${summary.gPodderError} • ")
                        append("${summary.feedsRefreshed} feed(s) updated")
                        if (summary.feedErrors > 0) append(" (${summary.feedErrors} failed)")
                    }
                    _messages.tryEmit(msg)
                } else if (summary.gPodderError != null) {
                    _messages.tryEmit("Startup sync warning: ${summary.gPodderError}")
                }
            }.onFailure { err ->
                _messages.tryEmit("Refresh failed: ${err.message ?: "Unknown error"}")
            }
            _isRefreshing.value = false
        }
    }

    fun subscribeToFeed(feedUrl: String, onSuccess: () -> Unit = {}) {
        if (feedUrl.isBlank()) return
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                repository.subscribeToFeed(feedUrl)
            }.onSuccess { podcast ->
                _messages.tryEmit("Subscribed to ${podcast.title}")
                onSuccess()
            }.onFailure { err ->
                _messages.tryEmit("Could not add feed: ${err.message ?: "Invalid RSS URL"}")
            }
            _isBusy.value = false
        }
    }

    fun unsubscribeFromFeed(feedUrl: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.unsubscribeFromFeed(feedUrl)
            _messages.tryEmit("Unsubscribed from show")
            onDone()
        }
    }

    fun importOpml(inputStream: InputStream) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                repository.importOpml(inputStream)
            }.onSuccess { count ->
                _messages.tryEmit("Imported $count podcast(s) from OPML")
            }.onFailure { err ->
                _messages.tryEmit("OPML import failed: ${err.message ?: "Invalid file"}")
            }
            _isBusy.value = false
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

    fun downloadEpisode(episode: EpisodeEntity) {
        repository.downloadEpisode(episode)
    }

    fun cancelDownload(guid: String) {
        repository.cancelDownload(guid)
    }

    fun deleteDownload(episode: EpisodeEntity) {
        viewModelScope.launch {
            repository.deleteDownload(episode)
            _messages.tryEmit("Deleted local download")
        }
    }

    fun clearAllDownloads() {
        viewModelScope.launch {
            repository.clearAllDownloads()
            _messages.tryEmit("Cleared all downloaded episodes")
        }
    }

    fun togglePlayed(episode: EpisodeEntity) {
        viewModelScope.launch {
            repository.setEpisodePlayed(episode, !episode.isPlayed)
        }
    }

    fun markEpisodesPlayed(episodes: List<EpisodeEntity>, isPlayed: Boolean) {
        if (episodes.isEmpty()) return
        viewModelScope.launch {
            episodes.forEach { episode ->
                repository.setEpisodePlayed(episode, isPlayed)
            }
            val label = if (isPlayed) "played" else "unplayed"
            _messages.tryEmit("Marked ${episodes.size} episode(s) as $label")
        }
    }

    fun connectGPodder(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                repository.testAndSaveGPodderConfig(serverUrl, username, password, deviceId)
            }.onSuccess {
                _messages.tryEmit("Connected to gPodder server! Syncing now...")
                refreshAll(isStartup = false)
            }.onFailure { err ->
                _messages.tryEmit(err.message ?: "Could not connect to gPodder server")
            }
            _isBusy.value = false
        }
    }

    fun disconnectGPodder() {
        viewModelScope.launch {
            repository.disconnectGPodder()
            _messages.tryEmit("Disconnected from gPodder")
        }
    }

    companion object {
        private val hasRunStartupRefresh = AtomicBoolean(false)

        fun factory(
            repository: PodcastRepository,
            playbackController: PlaybackController
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(repository, playbackController) as T
            }
        }
    }
}
