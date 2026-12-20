package rocks.urzahil.cadence.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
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

    /** The in-flight [adoptQueueItem]; a user-started episode supersedes it. */
    private var adoptJob: Job? = null

    /** The episode [adoptQueueItem] is still restoring the position of; see [persistCurrent]. */
    private var adoptingGuid: String? = null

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

    /** Up Next as last seen while an episode plays, first to last; the player's queue follows it. */
    private var upNext: List<EpisodeWithPodcast> = emptyList()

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
                // The end of the queue, or the end of one episode with auto-play off, which the
                // service turns into a pause between items. Either way this episode is played,
                // however its position compares with the duration the feed claims.
                persistCurrent(queueGPodderAction = true, force = true, markPlayed = true)
                // Nothing left to play: close the player rather than leave a finished episode
                // sitting in the mini player. With auto-play off a later episode is still
                // queued, so the player stays for play to move on to it.
                if (mediaController?.hasNextMediaItem() == false) clearPlayer()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(isBuffering = false) }
            // Pressing play again retries: the session prepares an idle player before playing.
            _errors.tryEmit(describePlaybackError(error))
        }

        /**
         * Moving to another episode in the queue, or seeking inside the one playing.
         *
         * The outgoing episode is saved here because [oldPosition] is the only place its
         * position survives: by the time [onMediaItemTransition] runs, the player and the
         * ticker have both moved to the new item.
         */
        // PositionInfo.mediaItem is @UnstableApi. Spelled out rather than imported: the file
        // uses kotlin.OptIn for the coroutines markers, and the two can't share the name.
        @androidx.annotation.OptIn(UnstableApi::class)
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex) {
                val leaving = oldPosition.mediaItem?.mediaId ?: return
                // Only an episode that ran out is played. Pressing Next partway through is not.
                val ranOut = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                persist(
                    guid = leaving,
                    positionMs = oldPosition.positionMs.coerceAtLeast(0L),
                    // Not the live duration: that already belongs to the episode now playing.
                    // Zero keeps the one the outgoing episode's own row holds.
                    durationMs = 0L,
                    queueGPodderAction = true,
                    markPlayed = ranOut
                )
                return
            }
            // Seeks from the notification, lock screen or a headset while paused don't run the
            // ticker, so keep the shown and saved position in step here.
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            val pos = newPosition.positionMs.coerceAtLeast(0L)
            _position.update { it.copy(positionMs = pos) }
            if (mediaController?.isPlaying != true) {
                persistCurrent(queueGPodderAction = false, overridePositionMs = pos)
                sessionStartMs = pos
            }
        }

        /**
         * The player moved to another episode in the queue: Next or Previous, or one episode
         * running into the following one. [onPositionDiscontinuity] has saved the outgoing
         * episode; this picks the new one up.
         */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Our own setMediaItems: startEpisode has already set everything up.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
            val guid = mediaItem?.mediaId ?: return
            if (guid == currentGuid.value) return
            adoptQueueItem(guid)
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
        observeUpNextForQueue()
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
     * Keeps [upNext] and the player's queue in step while an episode is loaded. Up Next is only
     * watched then, so an idle player doesn't re-run the query on every database change.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeUpNextForQueue() {
        scope.launch {
            currentGuid
                .flatMapLatest { guid ->
                    if (guid == null) emptyFlow() else repository.observeUpNext().map { guid to it }
                }
                .collect { (guid, list) ->
                    // A late emission for an episode that is no longer current must not win.
                    if (guid != currentGuid.value) return@collect
                    upNext = list
                    follower = UpNextFollower.update(follower, guid, list.map { it.episode.guid })
                    syncQueueTail(guid)
                }
        }
    }

    /**
     * Episodes queued behind [guid] in the player, so Next on the lock screen, in the
     * notification and on headphones steps through Up Next instead of being hidden: the system
     * only draws that button when the player's own timeline has something after the current item.
     */
    private fun queueItemsAfter(guid: String): List<MediaItem> {
        val byGuid = upNext.associateBy { it.episode.guid }
        return UpNextFollower.tail(follower, guid, upNext.map { it.episode.guid })
            .asSequence()
            .mapNotNull { byGuid[it] }
            .filter { it.episode.audioUrl.isNotBlank() || it.episode.localFilePath != null }
            .take(MAX_QUEUED_EPISODES)
            .map(::buildMediaItem)
            .toList()
    }

    /**
     * Rewrites what is queued behind the playing episode after Up Next was reordered, an episode
     * was marked played, or a download finished — which changes the URI its item would play.
     * Only items after the current one are touched, so playback itself is undisturbed, and
     * episodes already finished stay in front of it for Previous to step back through.
     */
    private fun syncQueueTail(guid: String) {
        val controller = mediaController ?: return
        val index = controller.currentMediaItemIndex
        if (index < 0 || index >= controller.mediaItemCount) return
        // The player has moved on and the transition is still being handled; that will sync.
        if (controller.getMediaItemAt(index).mediaId != guid) return
        val from = index + 1
        val existing = (from until controller.mediaItemCount).map { controller.getMediaItemAt(it) }
        val desired = queueItemsAfter(guid)
        val unchanged = existing.size == desired.size &&
            existing.zip(desired).all { (old, new) ->
                old.mediaId == new.mediaId &&
                    old.localConfiguration?.uri == new.localConfiguration?.uri
            }
        if (unchanged) return
        if (existing.isNotEmpty()) controller.removeMediaItems(from, controller.mediaItemCount)
        if (desired.isNotEmpty()) controller.addMediaItems(from, desired)
    }

    /**
     * The player moved to [guid] by itself or at the user's press. Makes it the current episode
     * and resumes it where it was left: a queued item always starts at zero, because a start
     * position can only be given for the item a playlist starts on.
     */
    private fun adoptQueueItem(guid: String) {
        currentGuid.value = guid
        // Held until the position is back, so the ticker — which is reading the new item at
        // around zero while the old episode's mark is still in lastSavedPositionMs — can't
        // save that zero over the position this episode was left at.
        adoptingGuid = guid
        adoptJob?.cancel()
        adoptJob = scope.launch {
            try {
                var fresh = repository.getEpisodeWithPodcast(guid) ?: return@launch
                if (currentGuid.value != guid) return@launch
                if (fresh.episode.isPlayed) {
                    // Listening again: unplayed, so progress shows and is kept while it plays.
                    // setPlayed also zeroes the position, so stepping back to a finished episode
                    // restarts it instead of resuming at its own end and falling straight through.
                    repository.setEpisodePlayed(guid, isPlayed = false)
                    fresh = repository.getEpisodeWithPodcast(guid) ?: fresh
                    if (currentGuid.value != guid) return@launch
                }
                val controller = mediaController
                val resumePosition = if (fresh.episode.isPlayed) 0L else fresh.episode.positionMs
                lastSavedPositionMs = resumePosition
                sessionStartMs = resumePosition
                _state.update {
                    it.copy(
                        currentEpisode = fresh,
                        isOfflinePlayback = controller?.currentMediaItem?.localConfiguration?.uri?.scheme == "file"
                    )
                }
                _position.value = PlaybackPosition(resumePosition, fresh.episode.durationMs)
                if (resumePosition > 0L && controller?.currentMediaItem?.mediaId == guid) {
                    controller.seekTo(resumePosition)
                }
                syncQueueTail(guid)
            } finally {
                // Also on cancellation: a held flag would silence every later save.
                if (adoptingGuid == guid) adoptingGuid = null
            }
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
        // The queue is rebuilt around the new item. Episodes already finished, in front of the
        // current one, are dropped: this runs when a download disappears mid-episode, rarely
        // enough that losing what Previous could step back to doesn't matter.
        controller.setMediaItems(listOf(streamItem) + queueItemsAfter(item.episode.guid), 0, position)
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
        adoptJob?.cancel()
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
        val mediaItem = buildMediaItem(fresh)
        val useLocal = mediaItem.localConfiguration?.uri?.scheme == "file"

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

        // Up Next goes in behind it, so Next works. When nothing has been collected yet (the
        // first play after a cold start) the queue is just this episode; the Up Next collector
        // fills the rest in as soon as it emits for this guid.
        controller.setMediaItems(listOf(mediaItem) + queueItemsAfter(episode.guid), 0, resumePosition)
        controller.setPlaybackSpeed(_state.value.playbackSpeed)
        controller.prepare()
        controller.play()
    }

    /** The player's item for [item]: the downloaded file when there is one, else the stream. */
    private fun buildMediaItem(item: EpisodeWithPodcast): MediaItem {
        val episode = item.episode
        val localFile = episode.localFilePath?.let { File(it) }
        val useLocal = episode.downloadState == DownloadState.DOWNLOADED && localFile?.exists() == true
        val mediaUri = if (useLocal) Uri.fromFile(localFile) else Uri.parse(episode.audioUrl)

        val artworkUri = episode.artworkUrl.ifBlank { item.podcast.artworkUrl }
            .takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) }

        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(item.podcast.title)
            .setAlbumTitle(item.podcast.title)
            .apply { if (artworkUri != null) setArtworkUri(artworkUri) }
            .build()

        return MediaItem.Builder()
            .setMediaId(episode.guid)
            .setUri(mediaUri)
            .setMediaMetadata(metadata)
            .build()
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
        clearPlayer()
    }

    /**
     * Empties the player and takes the episode off screen, without saving progress: callers
     * have saved it already, and a save here would undo an episode just marked played.
     */
    private fun clearPlayer() {
        stopPositionTicker()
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
        // The last episode ran out while the app was away: nothing is left to show.
        if (controller.playbackState == Player.STATE_ENDED && !controller.hasNextMediaItem()) {
            controller.stop()
            controller.clearMediaItems()
            return
        }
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
        // The player has moved to this episode but its saved position is not back yet: saving
        // now would write the new item's zero over it.
        if (guid == adoptingGuid) return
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
        // Only for the episode playing: a save for one being left behind must not move the
        // mark the ticker measures the next save against.
        if (guid == currentGuid.value) lastSavedPositionMs = positionMs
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

    private companion object {
        /**
         * How many episodes to queue behind the one playing. Up Next can hold every unplayed
         * episode of every subscribed show, the player keeps the whole list in memory, and
         * nobody steps forward through more than a handful.
         */
        const val MAX_QUEUED_EPISODES = 50
    }
}
