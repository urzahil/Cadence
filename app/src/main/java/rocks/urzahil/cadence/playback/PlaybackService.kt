package rocks.urzahil.cadence.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import rocks.urzahil.cadence.CadenceApplication
import rocks.urzahil.cadence.MainActivity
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

    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val player = object : ForwardingPlayer(exoPlayer) {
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
                seekBackMs = prefs.skipBackwardSec * 1000L
                seekForwardMs = prefs.skipForwardSec * 1000L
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

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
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
