package rocks.urzahil.cadence.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.data.preferences.PlaybackPreferences
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.data.repository.PodcastRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/** Everything about playback except the position, which changes every tick (see [PlaybackPosition]). */
data class PlaybackUiState(
    /** Kept live from the database, so download/played state shown in the player is current. */
    val currentEpisode: EpisodeWithPodcast? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val isOfflinePlayback: Boolean = false
)

data class PlaybackPosition(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

class PlaybackController(
    private val context: Context,
    private val repository: PodcastRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerDeferred: Deferred<MediaController>? = null
    private var mediaController: MediaController? = null
    private var tickerJob: Job? = null

    /** The in-flight [startEpisode]; see [playEpisode]. */
    private var startEpisodeJob: Job? = null

    /** The last progress save; see [awaitPendingSave]. */
    private var persistJob: Job? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _position = MutableStateFlow(PlaybackPosition())
    val position: StateFlow<PlaybackPosition> = _position.asStateFlow()

    private val _errors = MutableSharedFlow<String>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** User-facing playback failures (stream unreachable, unsupported file, ...). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val currentGuid = MutableStateFlow<String?>(null)

    private var lastSavedPositionMs = 0L

    /** Position where the current listening session started (gPodder `started`). */
    private var sessionStartMs = 0L

    /** The "play next episode automatically" setting, kept current. */
    private var autoPlayNext = PlaybackPreferences().autoPlayNext

    /** Up Next as last seen while an episode plays (guids, first to last), for auto-play. */
    private var upNextGuids: List<String> = emptyList()

    /** What follows the current episode in Up Next; see [UpNextFollower]. */
    private var follower: UpNextFollower? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                sessionStartMs = mediaController?.currentPosition?.coerceAtLeast(0L) ?: sessionStartMs
                startPositionTicker()
            } else {
                stopPositionTicker()
                persistCurrent(queueGPodderAction = true)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val duration = mediaController?.duration?.takeIf { it > 0L } ?: _position.value.durationMs
            _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
            _position.update { it.copy(durationMs = duration) }
            if (playbackState == Player.STATE_ENDED) {
                // The player reached the end of the file, so the episode is played however the
                // position compares with the duration the feed or the header claims.
                persistCurrent(queueGPodderAction = true, force = true, markPlayed = true)
                playNextAfterEnded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(isBuffering = false) }
            // Pressing play again retries: the session prepares an idle player before playing.
            _errors.tryEmit(describePlaybackError(error))
        }

        // Seeks from the notification, lock screen or a headset while paused don't run the
        // ticker, so keep the shown and saved position in step here.
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            val pos = newPosition.positionMs.coerceAtLeast(0L)
            _position.update { it.copy(positionMs = pos) }
            if (mediaController?.isPlaying != true) {
                persistCurrent(queueGPodderAction = false, overridePositionMs = pos)
                sessionStartMs = pos
            }
        }
    }

    /**
     * The service can be destroyed while the app keeps running (e.g. the system reclaims it while
     * paused). The controller is then dead, so drop it: the next command connects again.
     */
    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            onControllerDisconnected(controller)
        }
    }

    init {
        observeCurrentEpisode()
        observeUpNextForAutoPlay()
        scope.launch {
            val savedSpeed = repository.syncPreferences.getPlaybackPreferences().playbackSpeed
            if (_state.value.currentEpisode == null) {
                _state.update { it.copy(playbackSpeed = savedSpeed) }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeCurrentEpisode() {
        scope.launch {
            currentGuid
                .flatMapLatest { guid -> guid?.let { repository.observeEpisode(it) } ?: flowOf(null) }
                .collect { live ->
                    if (live == null) {
                        followFeedRename()
                    } else if (live.episode.guid == currentGuid.value) {
                        _state.update { it.copy(currentEpisode = live) }
                        if (_state.value.isOfflinePlayback && live.episode.downloadState != DownloadState.DOWNLOADED) {
                            switchToStream(live)
                        }
                    }
                }
        }
    }

    /**
     * The playing episode's row disappeared. A gPodder URL rewrite re-keys every episode of a
     * feed (keys are feed-scoped), which used to leave [currentGuid] pointing at nothing: every
     * later progress save looked up a key that no longer existed and was silently dropped.
     * The audio URL doesn't change, so it leads to the same episode under its new key.
     */
    private suspend fun followFeedRename() {
        val missingGuid = currentGuid.value ?: return
        val audioUrl = _state.value.currentEpisode?.episode?.audioUrl?.takeIf { it.isNotBlank() } ?: return
        val movedGuid = repository.getSubscribedEpisodeGuidByAudioUrl(audioUrl) ?: return
        // Something else was started while the lookup ran, or there is nothing to follow.
        if (currentGuid.value != missingGuid || movedGuid == missingGuid) return
        currentGuid.value = movedGuid
    }

    /**
     * Keeps [follower] up to date while an episode is loaded and auto-play is on. Up Next is
     * only watched then, so an idle player doesn't re-run the query on every database change.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeUpNextForAutoPlay() {
        scope.launch {
            repository.syncPreferences.playbackPreferences
                .map { it.autoPlayNext }
                .distinctUntilChanged()
                .collect { autoPlayNext = it }
        }
        scope.launch {
            combine(currentGuid, repository.syncPreferences.playbackPreferences.map { it.autoPlayNext }) { guid, enabled ->
                guid.takeIf { enabled }
            }
                .distinctUntilChanged()
                .flatMapLatest { guid ->
                    if (guid == null) {
                        emptyFlow()
                    } else {
                        repository.observeUpNext().map { list -> guid to list.map { it.episode.guid } }
                    }
                }
                .collect { (guid, guids) ->
                    // A late emission for an episode that is no longer current must not win.
                    if (guid != currentGuid.value) return@collect
                    upNextGuids = guids
                    follower = UpNextFollower.update(follower, guid, guids)
                }
        }
    }

    /**
     * Called when the current episode played to its end: with auto-play on, starts the episode
     * after it in Up Next. The service stays in the foreground for a while after playback ends,
     * so starting the next item from here works with the screen off too.
     */
    private fun playNextAfterEnded() {
        if (!autoPlayNext) return
        val endedGuid = currentGuid.value ?: return
        val nextGuid = UpNextFollower.resolveNext(follower, endedGuid, upNextGuids) ?: return
        // Tracked like a tap, so a tap landing now cancels this instead of racing it.
        startEpisodeJob?.cancel()
        startEpisodeJob = scope.launch {
            val next = repository.getEpisodeWithPodcast(nextGuid) ?: return@launch
            // Something else was started (or playback stopped) in the meantime: leave it alone.
            if (currentGuid.value != endedGuid) return@launch
            if (mediaController?.playbackState != Player.STATE_ENDED) return@launch
            startEpisode(next, saveOutgoing = false)
        }
    }

    /**
     * The download of the offline episode being played was deleted (by the user, "Clear all
     * downloads" or the played-download cleanup). Carry on from the same position over the
     * network instead of reading a file that is gone. Unsubscribing doesn't come here:
     * the show's episodes go with it, so playback is stopped first.
     */
    private fun switchToStream(item: EpisodeWithPodcast) {
        _state.update { it.copy(isOfflinePlayback = false) }
        val controller = mediaController ?: return
        if (controller.currentMediaItem?.mediaId != item.episode.guid) return
        val current = controller.currentMediaItem ?: return
        if (item.episode.audioUrl.isBlank()) {
            stopAndClear()
            return
        }
        val position = controller.currentPosition.coerceAtLeast(0L)
        val wasPlaying = controller.playWhenReady
        // The swap is not listening: without this the next save measures the "listened" span
        // from wherever the previous session started and can queue a bogus gPodder action.
        sessionStartMs = position
        lastSavedPositionMs = position
        val streamItem = current.buildUpon().setUri(Uri.parse(item.episode.audioUrl)).build()
        controller.setMediaItem(streamItem, position)
        controller.prepare()
        controller.playWhenReady = wasPlaying
        _state.update { it.copy(isBuffering = wasPlaying) }
    }

    /** Starts connecting to the playback service; safe to call repeatedly. */
    fun connect() {
        controllerAsync()
    }

    private fun controllerAsync(): Deferred<MediaController> {
        controllerDeferred?.let { existing -> if (!existing.isCancelled) return existing }
        val deferred = scope.async {
            val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val controller = MediaController.Builder(context, sessionToken)
                .setListener(controllerListener)
                .buildAsync()
                .await()
            mediaController = controller
            controller.addListener(playerListener)
            syncFromController(controller)
            controller
        }
        controllerDeferred = deferred
        return deferred
    }

    /** Waits for the controller instead of guessing with a fixed delay; null if connecting failed. */
    private suspend fun awaitController(): MediaController? =
        runCatching { controllerAsync().await() }.getOrNull()

    fun playEpisode(item: EpisodeWithPodcast) {
        // Starting an episode waits on the controller and on two database reads, so two quick
        // taps could finish out of order and leave the first-tapped episode playing. The
        // latest request wins: cancel whichever one is still on its way.
        startEpisodeJob?.cancel()
        startEpisodeJob = scope.launch { startEpisode(item, saveOutgoing = true) }
    }

    /**
     * Loads and plays [item]. [saveOutgoing] saves the episode being replaced first; auto-play
     * skips that, because the episode that just ended was already saved as played.
     */
    private suspend fun startEpisode(item: EpisodeWithPodcast, saveOutgoing: Boolean) {
        val controller = awaitController() ?: return

        // Save the outgoing episode before the player switches items.
        val previousGuid = currentGuid.value
        if (saveOutgoing && previousGuid != null && previousGuid != item.episode.guid && controller.currentMediaItem != null) {
            persist(
                guid = previousGuid,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                durationMs = controller.duration.takeIf { it > 0L } ?: _position.value.durationMs,
                queueGPodderAction = true
            )
        }

        var fresh = repository.getEpisodeWithPodcast(item.episode.guid) ?: item
        if (fresh.episode.isPlayed) {
            // Listening again: unplayed, so progress shows and is kept while it plays.
            repository.setEpisodePlayed(fresh.episode.guid, isPlayed = false)
            fresh = repository.getEpisodeWithPodcast(fresh.episode.guid) ?: fresh
        }
        val episode = fresh.episode
        val localFile = episode.localFilePath?.let { File(it) }
        val useLocal = episode.downloadState == DownloadState.DOWNLOADED && localFile?.exists() == true
        val mediaUri = if (useLocal) Uri.fromFile(localFile) else Uri.parse(episode.audioUrl)

        val artworkUri = episode.artworkUrl.ifBlank { fresh.podcast.artworkUrl }
            .takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) }

        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(fresh.podcast.title)
            .setAlbumTitle(fresh.podcast.title)
            .apply { if (artworkUri != null) setArtworkUri(artworkUri) }
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(episode.guid)
            .setUri(mediaUri)
            .setMediaMetadata(metadata)
            .build()

        val resumePosition = if (episode.isPlayed) 0L else episode.positionMs
        lastSavedPositionMs = resumePosition
        sessionStartMs = resumePosition

        currentGuid.value = episode.guid
        _state.update {
            it.copy(
                currentEpisode = fresh,
                isOfflinePlayback = useLocal,
                isBuffering = !useLocal
            )
        }
        _position.value = PlaybackPosition(positionMs = resumePosition, durationMs = episode.durationMs)

        controller.setMediaItem(mediaItem, resumePosition)
        controller.setPlaybackSpeed(_state.value.playbackSpeed)
        controller.prepare()
        controller.play()
    }

    fun togglePlayPause() {
        val controller = mediaController
        if (controller == null) {
            // Disconnected: reconnect and resume the episode from its saved position.
            _state.value.currentEpisode?.let(::playEpisode)
            return
        }
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        controller.seekTo(clamped)
        _position.update { it.copy(positionMs = clamped) }
        persistCurrent(queueGPodderAction = false, overridePositionMs = clamped)
        sessionStartMs = clamped
    }

    fun skipBackward(seconds: Int) {
        val controller = mediaController ?: return
        seekTo((controller.currentPosition - seconds * 1000L).coerceAtLeast(0L))
    }

    fun skipForward(seconds: Int) {
        val controller = mediaController ?: return
        val maxDuration = controller.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        seekTo((controller.currentPosition + seconds * 1000L).coerceAtMost(maxDuration))
    }

    /**
     * Waits for the last progress save started by this controller to reach the database. For a
     * caller that is about to delete the episode's row (unsubscribing) and wants the position
     * and the gPodder action saved first: saves are otherwise fire-and-forget.
     */
    suspend fun awaitPendingSave() {
        persistJob?.join()
    }

    fun stopAndClear() {
        stopPositionTicker()
        persistCurrent(queueGPodderAction = true)
        // Cleared first, so the onIsPlayingChanged(false) that stop() triggers doesn't save again.
        currentGuid.value = null
        mediaController?.let { controller ->
            controller.stop()
            controller.clearMediaItems()
        }
        // Keep the user's chosen speed across episodes.
        _state.value = PlaybackUiState(playbackSpeed = _state.value.playbackSpeed)
        _position.value = PlaybackPosition()
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(SyncPreferences.MIN_SPEED, SyncPreferences.MAX_SPEED)
        mediaController?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
        scope.launch { repository.syncPreferences.setPlaybackSpeed(clamped) }
    }

    private fun describePlaybackError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Couldn't reach the episode's server. Check your connection and press play to retry."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "The episode's audio file isn't available. Press play to retry."
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
            "This episode can't be streamed over an unencrypted connection."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
            "This episode's audio format can't be played."
        else -> "Playback failed (${error.errorCodeName}). Press play to retry."
    }

    private fun onControllerDisconnected(controller: MediaController) {
        if (mediaController !== controller) return
        controller.removeListener(playerListener)
        stopPositionTicker()
        mediaController = null
        controllerDeferred = null
        // The dead controller can't be queried any more, so save the last known position.
        persistCurrent(queueGPodderAction = true)
        // Keep the episode on screen so play can resume it after reconnecting.
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        controller.release()
    }

    private suspend fun syncFromController(controller: MediaController) {
        val currentMediaId = controller.currentMediaItem?.mediaId ?: return
        val episodeWithPodcast = repository.getEpisodeWithPodcast(currentMediaId) ?: return
        val duration = controller.duration.takeIf { it > 0L } ?: episodeWithPodcast.episode.durationMs
        currentGuid.value = currentMediaId
        _state.update {
            it.copy(
                currentEpisode = episodeWithPodcast,
                isPlaying = controller.isPlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                playbackSpeed = controller.playbackParameters.speed,
                isOfflinePlayback = controller.currentMediaItem?.localConfiguration?.uri?.scheme == "file"
            )
        }
        val position = controller.currentPosition.coerceAtLeast(0L)
        _position.value = PlaybackPosition(positionMs = position, durationMs = duration)
        lastSavedPositionMs = position
        sessionStartMs = position
        if (controller.isPlaying) startPositionTicker()
    }

    private fun startPositionTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0L } ?: _position.value.durationMs
                    _position.value = PlaybackPosition(positionMs = pos, durationMs = dur)
                    if (abs(pos - lastSavedPositionMs) >= 10_000L) {
                        persistCurrent(queueGPodderAction = false)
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

    /**
     * Saves progress of the current episode. A gPodder action is only queued when something
     * was actually listened to (or the episode ended), so item switches don't create noise.
     */
    private fun persistCurrent(
        queueGPodderAction: Boolean,
        force: Boolean = false,
        overridePositionMs: Long? = null,
        markPlayed: Boolean = false
    ) {
        val guid = currentGuid.value ?: return
        val pos = overridePositionMs ?: mediaController?.currentPosition?.coerceAtLeast(0L) ?: _position.value.positionMs
        val dur = mediaController?.duration?.takeIf { it > 0L } ?: _position.value.durationMs
        val listened = abs(pos - sessionStartMs) >= 1_000L
        persist(guid, pos, dur, queueGPodderAction && (listened || force), markPlayed)
    }

    private fun persist(
        guid: String,
        positionMs: Long,
        durationMs: Long,
        queueGPodderAction: Boolean,
        markPlayed: Boolean = false
    ) {
        lastSavedPositionMs = positionMs
        val started = sessionStartMs
        persistJob = scope.launch {
            repository.recordPlaybackProgress(
                guid = guid,
                positionMs = positionMs,
                durationMs = durationMs,
                startedMs = started,
                queueGPodderAction = queueGPodderAction,
                markPlayed = markPlayed
            )
        }
    }
}
