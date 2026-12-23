package rocks.urzahil.cadence.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.repository.PodcastRepository

/**
 * What Android Auto (and any other media browser) sees of the library: two tabs, Up Next
 * and Podcasts, and the episodes under them.
 *
 * Episodes are identified by their key, as in the player's queue, so an episode picked in the
 * car resolves to the same item the app would have queued. Browsable nodes use prefixed IDs
 * that can't be mistaken for an episode key, which always starts with the feed URL.
 */
class MediaLibraryTree(
    private val context: Context,
    private val repository: PodcastRepository
) {
    /** The root, with the hints that make Auto show both shows and episodes as compact lists. */
    fun root(): MediaItem = folder(ROOT_ID, "Cadence", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    val rootExtras: Bundle
        get() = Bundle().apply {
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST)
        }

    /**
     * The children of [parentId], for the browser in [browserPackage] (which is granted read
     * access to the artwork). Null when [parentId] names nothing.
     */
    suspend fun children(parentId: String, browserPackage: String): List<MediaItem>? = when {
        parentId == ROOT_ID -> listOf(
            folder(UP_NEXT_ID, "Up Next", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS),
            folder(SHOWS_ID, "Podcasts", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS)
        )
        parentId == UP_NEXT_ID ->
            repository.getUpNext().take(MAX_LIST_SIZE).filter(::isPlayable)
                .map { episode(it, browserPackage, inUpNext = true) }
        parentId == SHOWS_ID ->
            repository.getSubscribedPodcasts().map { show(it, browserPackage) }
        parentId.startsWith(SHOW_PREFIX) ->
            repository.getEpisodesForPodcast(parentId.removePrefix(SHOW_PREFIX), MAX_LIST_SIZE)
                .filter(::isPlayable)
                .map { episode(it, browserPackage) }
        else -> null
    }

    /** A single node by its ID: a tab, a show or an episode. */
    suspend fun item(mediaId: String, browserPackage: String): MediaItem? = when (mediaId) {
        ROOT_ID -> root()
        UP_NEXT_ID, SHOWS_ID -> children(ROOT_ID, browserPackage)?.firstOrNull { it.mediaId == mediaId }
        else -> if (mediaId.startsWith(SHOW_PREFIX)) {
            repository.getSubscribedPodcasts()
                .firstOrNull { it.feedUrl == mediaId.removePrefix(SHOW_PREFIX) }
                ?.let { show(it, browserPackage) }
        } else {
            repository.getEpisodeWithPodcast(mediaId)?.let { episode(it, browserPackage) }
        }
    }

    /** The playable item for the episode with key [mediaId]; null if there's no such episode. */
    suspend fun playableItem(mediaId: String): MediaItem? =
        repository.getEpisodeWithPodcast(mediaId)
            ?.takeIf(::isPlayable)
            ?.let(::buildEpisodeMediaItem)

    /**
     * What to play when an episode is picked in the car: that episode, from where it was left,
     * with Up Next queued behind it as the app does, so Next steps through it. Null if the
     * episode can't be played.
     */
    @OptIn(UnstableApi::class)
    suspend fun queueStartingWith(guid: String): MediaItemsWithStartPosition? {
        val start = repository.getEpisodeWithPodcast(guid)?.takeIf(::isPlayable) ?: return null
        val upNext = repository.getUpNext()
        val byGuid = upNext.associateBy { it.episode.guid }
        val tail = UpNextFollower.tail(null, guid, upNext.map { it.episode.guid })
            .asSequence()
            .mapNotNull { byGuid[it] }
            .filter(::isPlayable)
            .take(MAX_QUEUED_EPISODES)
            .map(::buildEpisodeMediaItem)
            .toList()
        return MediaItemsWithStartPosition(
            listOf(buildEpisodeMediaItem(start)) + tail,
            0,
            resumePositionMs(start)
        )
    }

    /**
     * The episode a voice request asks for ("play <show> on Cadence"). No words, or "play
     * Cadence": the top of Up Next. Otherwise the first Up Next episode whose show or title
     * matches, then the newest episode of a matching show. Null if nothing matches.
     */
    suspend fun search(query: String?): String? {
        val upNext = repository.getUpNext().filter(::isPlayable)
        val words = query?.trim().orEmpty()
        if (words.isEmpty()) return upNext.firstOrNull()?.episode?.guid
        upNext.firstOrNull {
            it.podcast.title.contains(words, ignoreCase = true) || it.episode.title.contains(words, ignoreCase = true)
        }?.let { return it.episode.guid }
        val show = repository.getSubscribedPodcasts().firstOrNull { it.title.contains(words, ignoreCase = true) }
            ?: return null
        return repository.getEpisodesForPodcast(show.feedUrl, 1).firstOrNull()?.takeIf(::isPlayable)?.episode?.guid
    }

    private fun folder(id: String, title: String, mediaType: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(mediaType)
                    .build()
            )
            .build()

    private fun show(podcast: PodcastEntity, browserPackage: String): MediaItem {
        val artwork = podcast.artworkUrl.takeIf { it.isNotBlank() }
            ?.let { ArtworkProvider.uriFor(context, Uri.parse(it), browserPackage) }
        return MediaItem.Builder()
            .setMediaId(SHOW_PREFIX + podcast.feedUrl)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(podcast.title)
                    .setArtist(podcast.author.takeIf { it.isNotBlank() })
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST)
                    .apply { if (artwork != null) setArtworkUri(artwork) }
                    .build()
            )
            .build()
    }

    /**
     * A browse entry for an episode, with how far it has been listened to. Everything [inUpNext]
     * is unplayed, so there Auto's "not played" dot is left out and downloaded episodes get its
     * download icon instead.
     */
    private fun episode(
        item: EpisodeWithPodcast,
        browserPackage: String,
        inUpNext: Boolean = false
    ): MediaItem {
        val episode = item.episode
        val artwork = item.artworkUri()?.let { ArtworkProvider.uriFor(context, it, browserPackage) }
        val extras = Bundle().apply {
            when {
                episode.isPlayed -> putInt(COMPLETION_STATUS, STATUS_FULLY_PLAYED)
                episode.positionMs > 0L -> {
                    putInt(COMPLETION_STATUS, STATUS_PARTIALLY_PLAYED)
                    if (episode.durationMs > 0L) {
                        putDouble(
                            COMPLETION_PERCENTAGE,
                            (episode.positionMs.toDouble() / episode.durationMs).coerceIn(0.0, 1.0)
                        )
                    }
                }
                !inUpNext -> putInt(COMPLETION_STATUS, STATUS_NOT_PLAYED)
            }
            if (inUpNext) {
                val downloaded = episode.downloadState == DownloadState.DOWNLOADED
                putLong(DOWNLOAD_STATUS, if (downloaded) STATUS_DOWNLOADED else STATUS_NOT_DOWNLOADED)
            }
        }
        return MediaItem.Builder()
            .setMediaId(episode.guid)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(episode.title)
                    .setArtist(item.podcast.title)
                    .setAlbumTitle(item.podcast.title)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                    .apply {
                        if (artwork != null) setArtworkUri(artwork)
                        if (episode.durationMs > 0L) setDurationMs(episode.durationMs)
                    }
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    companion object {
        const val ROOT_ID = "cadence:root"
        const val UP_NEXT_ID = "cadence:upnext"
        const val SHOWS_ID = "cadence:shows"
        private const val SHOW_PREFIX = "cadence:show:"

        /** Long lists are hard to use while driving, and Auto cuts them short anyway. */
        private const val MAX_LIST_SIZE = 100

        // Content style, completion and download keys Android Auto reads from item extras.
        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST = 1
        private const val COMPLETION_STATUS = "android.media.extra.PLAYBACK_STATUS"
        private const val COMPLETION_PERCENTAGE = "androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE"
        private const val STATUS_NOT_PLAYED = 0
        private const val STATUS_PARTIALLY_PLAYED = 1
        private const val STATUS_FULLY_PLAYED = 2
        private const val DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"
        private const val STATUS_NOT_DOWNLOADED = 0L
        private const val STATUS_DOWNLOADED = 2L
    }
}
