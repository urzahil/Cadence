package rocks.urzahil.cadence.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import rocks.urzahil.cadence.CadenceApplication
import rocks.urzahil.cadence.MainActivity
import rocks.urzahil.cadence.data.network.CADENCE_USER_AGENT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Media3 playback service.
 * Keeps audio playing when the screen is off or the app is minimized,
 * and stops itself cleanly if the user swipes the app away while not playing.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null

    // Updated from the user's settings, so notification, lock-screen and headset
    // skip buttons use the same intervals as the in-app controls.
    @Volatile private var seekBackMs = 30_000L
    @Volatile private var seekForwardMs = 10_000L

    // Listeners registered on the forwarding player (the media session among them), told when
    // the skip intervals change so the notification and lock screen pick them up at once.
    private val playerListeners = mutableListOf<Player.Listener>()

    override fun onCreate() {
        super.onCreate()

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
            (application as CadenceApplication).container.syncPreferences.playbackPreferences.collect { prefs ->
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

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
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
