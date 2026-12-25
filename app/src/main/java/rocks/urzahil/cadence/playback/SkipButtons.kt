package rocks.urzahil.cadence.playback

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand

/**
 * The buttons Android Auto, the notification and the lock screen show around play/pause:
 * skip back and skip forward where previous and next would be, and next episode as an extra.
 *
 * The skips are the app's own commands rather than the player's seek back and forward: those
 * are unavailable while an episode loads, and previous and next would take their places.
 */
@OptIn(UnstableApi::class)
internal object SkipButtons {

    val SKIP_BACK = SessionCommand("rocks.urzahil.cadence.SKIP_BACK", Bundle.EMPTY)
    val SKIP_FORWARD = SessionCommand("rocks.urzahil.cadence.SKIP_FORWARD", Bundle.EMPTY)

    /** The icons carry no number, as Media3 has them only for some of the intervals on offer. */
    fun create(backMs: Long, forwardMs: Long): List<CommandButton> = listOf(
        CommandButton.Builder(CommandButton.ICON_SKIP_BACK)
            .setSessionCommand(SKIP_BACK)
            .setDisplayName("Skip back ${backMs / 1000} seconds")
            .setSlots(CommandButton.SLOT_BACK)
            .build(),
        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD)
            .setSessionCommand(SKIP_FORWARD)
            .setDisplayName("Skip forward ${forwardMs / 1000} seconds")
            .setSlots(CommandButton.SLOT_FORWARD)
            .build(),
        CommandButton.Builder(CommandButton.ICON_NEXT)
            .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .setDisplayName("Next episode")
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
    )
}
