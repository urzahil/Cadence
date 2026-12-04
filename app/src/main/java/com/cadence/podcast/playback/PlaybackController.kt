package com.cadence.podcast.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cadence.podcast.data.local.DownloadState
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.data.repository.PodcastRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackUiState(
    val currentEpisode: EpisodeWithPodcast? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isOfflinePlayback: Boolean = false
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

class PlaybackController(
    private val context: Context,
    private val repository: PodcastRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaController: MediaController? = null
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var lastSavedPositionMs = 0L

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTicker()
            } else {
                stopPositionTicker()
                persistProgress(queueGPodderAction = true)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            val duration = controller?.duration?.takeIf { it > 0L } ?: _state.value.durationMs
            _state.update { it.copy(isBuffering = buffering, durationMs = duration) }
            if (playbackState == Player.STATE_ENDED) {
                persistProgress(queueGPodderAction = true)
            }
        }
    }

    fun connect() {
        if (mediaController != null) return
        scope.launch {
            runCatching {
                val sessionToken = SessionToken(
                    context,
                    ComponentName(context, PlaybackService::class.java)
                )
                val controller = MediaController.Builder(context, sessionToken)
                    .buildAsync()
                    .await()
                mediaController = controller
                controller.addListener(playerListener)
                syncFromController(controller)
            }
        }
    }

    fun playEpisode(item: EpisodeWithPodcast) {
        scope.launch {
            if (mediaController == null) {
                connect()
                delay(150)
            }
            val controller = mediaController ?: return@launch

            val localFile = item.episode.localFilePath?.let { File(it) }
            val useLocal = item.episode.downloadState == DownloadState.DOWNLOADED &&
                localFile != null && localFile.exists()

            val mediaUri = if (useLocal) {
                Uri.fromFile(localFile)
            } else {
                Uri.parse(item.episode.audioUrl)
            }

            val artworkUri = item.episode.artworkUrl.ifBlank { item.podcast.artworkUrl }
                .takeIf { it.isNotBlank() }
                ?.let { Uri.parse(it) }

            val metadata = MediaMetadata.Builder()
                .setTitle(item.episode.title)
                .setArtist(item.podcast.title)
                .setAlbumTitle(item.podcast.title)
                .apply {
                    if (artworkUri != null) setArtworkUri(artworkUri)
                }
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(item.episode.guid)
                .setUri(mediaUri)
                .setMediaMetadata(metadata)
                .build()

            val resumePosition = if (item.episode.isPlayed) 0L else item.episode.positionMs
            lastSavedPositionMs = resumePosition

            _state.update {
                it.copy(
                    currentEpisode = item,
                    positionMs = resumePosition,
                    durationMs = item.episode.durationMs,
                    isOfflinePlayback = useLocal,
                    isBuffering = !useLocal
                )
            }

            controller.setMediaItem(mediaItem, resumePosition)
            controller.setPlaybackSpeed(_state.value.playbackSpeed)
            controller.prepare()
            controller.play()
        }
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            controller.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        controller.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
        persistProgress(queueGPodderAction = true)
    }

    fun skipBackward(seconds: Int = 30) {
        val controller = mediaController ?: return
        seekTo((controller.currentPosition - seconds * 1000L).coerceAtLeast(0L))
    }

    fun skipForward(seconds: Int = 10) {
        val controller = mediaController ?: return
        val maxDuration = controller.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        seekTo((controller.currentPosition + seconds * 1000L).coerceAtMost(maxDuration))
    }

    fun stopAndClear() {
        stopPositionTicker()
        persistProgress(queueGPodderAction = true)
        mediaController?.let { controller ->
            controller.stop()
            controller.clearMediaItems()
        }
        _state.value = PlaybackUiState()
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        mediaController?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
        scope.launch {
            repository.syncPreferences.setPlaybackSpeed(clamped)
        }
    }

    private suspend fun syncFromController(controller: MediaController) {
        val currentMediaId = controller.currentMediaItem?.mediaId ?: return
        val episodeWithPodcast = repository.getEpisodeWithPodcast(currentMediaId) ?: return
        val duration = controller.duration.takeIf { it > 0L } ?: episodeWithPodcast.episode.durationMs
        _state.update {
            it.copy(
                currentEpisode = episodeWithPodcast,
                isPlaying = controller.isPlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                playbackSpeed = controller.playbackParameters.speed,
                isOfflinePlayback = episodeWithPodcast.episode.downloadState == DownloadState.DOWNLOADED
            )
        }
        if (controller.isPlaying) {
            startPositionTicker()
        }
    }

    private fun startPositionTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    if (kotlin.math.abs(pos - lastSavedPositionMs) >= 10_000L) {
                        lastSavedPositionMs = pos
                        persistProgress(queueGPodderAction = false)
                    }
                }
                delay(500L)
            }
        }
    }

    private fun stopPositionTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun persistProgress(queueGPodderAction: Boolean) {
        val current = _state.value.currentEpisode?.episode ?: return
        val pos = mediaController?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs
        val dur = mediaController?.duration?.takeIf { it > 0L } ?: _state.value.durationMs
        scope.launch {
            repository.recordPlaybackProgress(
                episode = current,
                positionMs = pos,
                durationMs = dur,
                queueGPodderAction = queueGPodderAction
            )
        }
    }
}
