package rocks.urzahil.cadence.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import java.io.File

/**
 * How many episodes to queue behind the one playing. Up Next can hold every unplayed episode
 * of every subscribed show, the player keeps the whole list in memory, and nobody steps
 * forward through more than a handful.
 */
internal const val MAX_QUEUED_EPISODES = 50

/** The episode's artwork, falling back to its show's; null when neither has any. */
internal fun EpisodeWithPodcast.artworkUri(): Uri? =
    episode.artworkUrl.ifBlank { podcast.artworkUrl }
        .takeIf { it.isNotBlank() }
        ?.let(Uri::parse)

/** Whether [item] can be played at all: it has a stream or a downloaded file. */
internal fun isPlayable(item: EpisodeWithPodcast): Boolean =
    item.episode.audioUrl.isNotBlank() || item.episode.localFilePath != null

/**
 * The player's item for [item]: the downloaded file when there is one, else the stream.
 * Its media ID is the episode's key, which is how the app and the service find the episode
 * again whoever queued it (the app, or Android Auto).
 */
internal fun buildEpisodeMediaItem(item: EpisodeWithPodcast): MediaItem {
    val episode = item.episode
    val localFile = episode.localFilePath?.let { File(it) }
    val useLocal = episode.downloadState == DownloadState.DOWNLOADED && localFile?.exists() == true
    val mediaUri = if (useLocal) Uri.fromFile(localFile) else Uri.parse(episode.audioUrl)

    val artworkUri = item.artworkUri()
    val metadata = MediaMetadata.Builder()
        .setTitle(episode.title)
        .setArtist(item.podcast.title)
        .setAlbumTitle(item.podcast.title)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        .apply { if (artworkUri != null) setArtworkUri(artworkUri) }
        .build()

    return MediaItem.Builder()
        .setMediaId(episode.guid)
        .setUri(mediaUri)
        .setMediaMetadata(metadata)
        .build()
}

/**
 * Where [item] picks up when it starts: its saved position, or the start for an episode
 * already played (listening again starts over).
 */
internal fun resumePositionMs(item: EpisodeWithPodcast): Long =
    if (item.episode.isPlayed) 0L else item.episode.positionMs.coerceAtLeast(0L)
