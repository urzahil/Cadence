package rocks.urzahil.cadence.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import rocks.urzahil.cadence.CadenceApplication
import rocks.urzahil.cadence.MainActivity
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.network.CADENCE_USER_AGENT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/**
 * Foreground Media3 playback service.
 * Keeps audio playing when the screen is off or the app is minimized,
 * and stops itself cleanly if the user swipes the app away while not playing.
 *
 * It is also a media library ([MediaLibraryService]): Android Auto browses Up Next and the
 * shows through it (see [MediaLibraryTree]) and starts episodes from there.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaLibrarySession? = null
    private lateinit var tree: MediaLibraryTree

    // Updated from the user's settings, so notification, lock-screen and headset
    // skip buttons use the same intervals as the in-app controls.
    @Volatile private var seekBackMs = 30_000L
    @Volatile private var seekForwardMs = 10_000L

    // Listeners registered on the forwarding player (the media session among them), told when
    // the skip intervals change so the notification and lock screen pick them up at once.
    private val playerListeners = mutableListOf<Player.Listener>()

    override fun onCreate() {
        super.onCreate()
        val container = (application as CadenceApplication).container
        tree = MediaLibraryTree(this, container.repository)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        // Many podcast hosts and tracking prefixes redirect http:// enclosures to https://.
        // The default HTTP data source refuses redirects that change protocol, which made those
        // episodes download fine (OkHttp follows them) but fail to stream.
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(CADENCE_USER_AGENT)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpDataSourceFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            // Keeps Wi-Fi and the CPU awake while streaming with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val player = object : ForwardingPlayer(exoPlayer) {
            override fun addListener(listener: Player.Listener) {
                super.addListener(listener)
                playerListeners += listener
            }

            override fun removeListener(listener: Player.Listener) {
                super.removeListener(listener)
                playerListeners -= listener
            }

            override fun getSeekBackIncrement(): Long = seekBackMs
            override fun getSeekForwardIncrement(): Long = seekForwardMs

            override fun seekBack() {
                seekTo((currentPosition - seekBackMs).coerceAtLeast(0L))
            }

            override fun seekForward() {
                val target = currentPosition + seekForwardMs
                val total = getDuration()
                seekTo(if (total != C.TIME_UNSET) target.coerceAtMost(total) else target)
            }
        }

        serviceScope.launch {
            var first = true
            container.syncPreferences.playbackPreferences.collect { prefs ->
                // A fresh player plays at 1x. The app sets the saved speed when it starts an
                // episode; this covers episodes started from the car before the app ever has.
                if (first && exoPlayer.mediaItemCount == 0) exoPlayer.setPlaybackSpeed(prefs.playbackSpeed)
                first = false
                val back = prefs.skipBackwardSec * 1000L
                val forward = prefs.skipForwardSec * 1000L
                val backChanged = back != seekBackMs
                val forwardChanged = forward != seekForwardMs
                seekBackMs = back
                seekForwardMs = forward
                // The controller queues Up Next behind the episode playing, whatever this
                // setting says, so the lock screen's Next button always has somewhere to go.
                // With auto-play off the player stops at the end of each episode instead of
                // running into the next; pressing play moves on.
                exoPlayer.setPauseAtEndOfMediaItems(!prefs.autoPlayNext)
                // Collected on the main thread, which is the player's application thread.
                playerListeners.toList().forEach { listener ->
                    if (backChanged) listener.onSeekBackIncrementChanged(back)
                    if (forwardChanged) listener.onSeekForwardIncrementChanged(forward)
                }
                if (backChanged || forwardChanged) {
                    mediaSession?.setMediaButtonPreferences(SkipButtons.create(back, forward))
                }
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(sessionActivityPendingIntent)
            .setMediaButtonPreferences(SkipButtons.create(seekBackMs, seekForwardMs))
            .build()
        mediaSession = session
        notifyBrowsersOfChanges(session)

        // The app's PlaybackController saves progress, marks episodes played, uploads to
        // gPodder and keeps Up Next queued behind the episode playing. It follows the player
        // as a controller of this session, so connect it whoever started the service: when
        // playback is started from Android Auto the app's screens may never have opened.
        container.playbackController.connect()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    /**
     * Tells subscribed browsers (Android Auto) to reload a tab when what it lists changes.
     * Only the lists' membership, and in Up Next what is downloaded, is compared, so saving
     * progress every few seconds doesn't make the car reload them.
     */
    private fun notifyBrowsersOfChanges(session: MediaLibrarySession) {
        val repository = (application as CadenceApplication).container.repository
        serviceScope.launch {
            repository.observeUpNext()
                .map { list -> list.map { it.episode.guid to (it.episode.downloadState == DownloadState.DOWNLOADED) } }
                .distinctUntilChanged()
                .drop(1)
                .collect { session.notifyChildrenChanged(MediaLibraryTree.UP_NEXT_ID, it.size, null) }
        }
        serviceScope.launch {
            repository.observeSubscribedPodcasts()
                .map { list -> list.map { it.feedUrl to it.title } }
                .distinctUntilChanged()
                .drop(1)
                .collect { session.notifyChildrenChanged(MediaLibraryTree.SHOWS_ID, it.size, null) }
        }
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        /**
         * Media3's defaults (apps the system doesn't trust can look but not control), plus the
         * skip buttons' commands for those that may control playback.
         */
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.isTrusted) {
                result.setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                        .add(SkipButtons.SKIP_BACK)
                        .add(SkipButtons.SKIP_FORWARD)
                        .build()
                )
            }
            return Futures.immediateFuture(result.build())
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand) {
                SkipButtons.SKIP_BACK -> session.player.seekBack()
                SkipButtons.SKIP_FORWARD -> session.player.seekForward()
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
            LibraryResult.ofItem(tree.root(), LibraryParams.Builder().setExtras(tree.rootExtras).build())
        )

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val children = tree.children(parentId, browser.packageName)
                ?: return@future LibraryResult.ofError<ImmutableList<MediaItem>>(SessionError.ERROR_BAD_VALUE)
            val paged = if (page >= 0 && pageSize in 1 until Int.MAX_VALUE) {
                val from = page.toLong() * pageSize
                if (from >= children.size) emptyList() else children.drop(from.toInt()).take(pageSize)
            } else {
                children
            }
            LibraryResult.ofItemList(paged, params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
            tree.item(mediaId, browser.packageName)
                ?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        /**
         * Items from the app arrive ready to play. Items from a browser such as Android Auto
         * carry only the episode's key (or a voice search), so they're looked up here.
         */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> = serviceScope.future {
            mediaItems.mapNotNull { item ->
                if (item.localConfiguration != null) item else tree.playableItem(guidFor(item) ?: return@mapNotNull null)
            }
        }

        /**
         * An episode picked in the car replaces what is playing. It starts where it was left,
         * with Up Next queued behind it, as it would from the app. The app's own requests,
         * which already say what to queue and where to start, go through unchanged.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaItemsWithStartPosition> {
            if (mediaItems.all { it.localConfiguration != null }) {
                return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            }
            return serviceScope.future {
                val picked = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
                val guid = picked?.let { guidFor(it) }
                    ?: throw UnsupportedOperationException("Nothing to play for this request")
                // Save the episode being replaced while the player still holds its position.
                // Waited for, so a re-picked episode starts from the position just saved.
                val playbackController = (application as CadenceApplication).container.playbackController
                playbackController.saveProgress()
                playbackController.awaitPendingSave()
                tree.queueStartingWith(guid)
                    ?: throw UnsupportedOperationException("Episode can't be played")
            }
        }

        /** The episode an item from a browser asks for: its key, or the best match for a voice search. */
        private suspend fun guidFor(item: MediaItem): String? =
            item.mediaId.takeIf { it.isNotBlank() }
                ?: tree.search(item.requestMetadata.searchQuery)
    }

    /**
     * Swiping the app away keeps the service alive only while something is actually going to
     * play. `playWhenReady` alone isn't enough: it stays true once an episode has played to its
     * end, which used to leave the service running with nothing to play.
     *
     * [pauseAllPlayersAndStopSelf] rather than [stopSelf]: it also takes the service out of the
     * foreground, which the service must do here, or the system restarts it.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepPlaying = player != null &&
            player.playWhenReady &&
            player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED
        if (!keepPlaying) pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
