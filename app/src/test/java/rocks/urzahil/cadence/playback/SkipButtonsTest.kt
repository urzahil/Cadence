package rocks.urzahil.cadence.playback

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import rocks.urzahil.cadence.CadenceApplication

/** Checks the buttons the playback service offers around play/pause, and what they do. */
@RunWith(RobolectricTestRunner::class)
class SkipButtonsTest {

    private lateinit var app: CadenceApplication
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController

    @Before
    fun setUp() {
        // Robolectric can't connect the app's own controller to the service by binding to it.
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        service = Robolectric.buildService(PlaybackService::class.java).create()
        service.get().onBind(Intent("android.media.browse.MediaBrowserService"))
        session = service.get().sessions.single()

        val connecting = MediaController.Builder(app, session.token).buildAsync()
        waitFor { connecting.isDone }
        controller = connecting.get()
    }

    @After
    fun tearDown() {
        controller.release()
        service.destroy()
    }

    @Test
    fun `skips take the places of previous and next, with next episode as an extra`() {
        // Not prepared: the skips must hold their places before an episode has loaded, too.
        session.player.setMediaItems(listOf(item("a"), item("b"), item("c")), 1, 60_000L)
        waitFor { buttons().size == 3 && buttons().all { it.isEnabled } }

        assertEquals(
            listOf(CommandButton.ICON_SKIP_BACK, CommandButton.ICON_SKIP_FORWARD, CommandButton.ICON_NEXT),
            buttons().map { it.icon }
        )
        assertEquals(
            listOf(CommandButton.SLOT_BACK, CommandButton.SLOT_FORWARD, CommandButton.SLOT_OVERFLOW),
            buttons().map { it.slots.get(0) }
        )
    }

    @Test
    fun `labels and skips follow the intervals set in the app`() {
        runBlocking {
            app.container.syncPreferences.setSkipBackwardSec(20)
            app.container.syncPreferences.setSkipForwardSec(45)
        }
        waitFor {
            buttons().map { it.displayName.toString() }.take(2) ==
                listOf("Skip back 20 seconds", "Skip forward 45 seconds")
        }

        session.player.setMediaItems(listOf(item("a"), item("b")), 0, 60_000L)
        press(0)
        waitFor { session.player.currentPosition == 40_000L }
        press(1)
        waitFor { session.player.currentPosition == 85_000L }
    }

    private fun item(id: String) =
        MediaItem.Builder().setMediaId(id).setUri("https://a.example/$id.mp3").build()

    private fun buttons(): List<CommandButton> = controller.mediaButtonPreferences

    private fun press(index: Int) {
        controller.sendCustomCommand(buttons()[index].sessionCommand!!, Bundle.EMPTY)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("Timed out", condition())
    }
}
