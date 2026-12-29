package rocks.urzahil.cadence.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class DownloadState {
    NONE,
    DOWNLOADING,
    DOWNLOADED,
    FAILED
}

@Entity(tableName = "podcasts")
data class PodcastEntity(
    @PrimaryKey
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val artworkUrl: String = "",
    val link: String = "",
    val lastUpdatedEpochMs: Long = 0L,
    val subscribedAtEpochMs: Long = System.currentTimeMillis(),
    val isSubscribed: Boolean = true,
    /**
     * `ETag` / `Last-Modified` of the last fetch that parsed into episodes. Sent back as
     * `If-None-Match` / `If-Modified-Since` so an unchanged feed costs one small 304 instead
     * of a full download and re-parse. Null until a feed answers with them.
     */
    val etag: String? = null,
    val lastModified: String? = null
)

@Entity(
    tableName = "episodes",
    foreignKeys = [
        ForeignKey(
            entity = PodcastEntity::class,
            parentColumns = ["feedUrl"],
            childColumns = ["podcastFeedUrl"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("podcastFeedUrl"),
        Index("publishedAtEpochMs"),
        Index("audioUrl")
    ]
)
data class EpisodeEntity(
    /**
     * Feed-scoped unique key: `"<podcastFeedUrl>::<rss guid or audio url>"`.
     * RSS guids are only unique within one feed, so they are always namespaced
     * with the feed URL (see [episodeKey]).
     */
    @PrimaryKey
    val guid: String,
    val podcastFeedUrl: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val artworkUrl: String = "",
    val publishedAtEpochMs: Long = 0L,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlayed: Boolean = false,
    val playedAtEpochMs: Long = 0L,
    val downloadState: DownloadState = DownloadState.NONE,
    val downloadProgress: Float = 0f,
    val localFilePath: String? = null,
    val fileSizeBytes: Long = 0L,
    /**
     * Place in Up Next the user chose by dragging, lowest first. Null until the user reorders:
     * such episodes follow the ordered ones, oldest first.
     */
    val upNextRank: Long? = null,
    /**
     * Picked for auto-download when it first appeared, but not downloaded yet: the network
     * didn't allow it at the time ("unmetered networks only" on mobile data), or the download
     * was interrupted or failed on a connection problem. A later refresh on an allowed network
     * downloads it. Cleared once it is downloaded, cancelled or deleted by the user, or fails
     * for a reason that trying again won't fix.
     */
    val autoDownloadPending: Boolean = false
)

/** Builds the feed-scoped episode key stored in [EpisodeEntity.guid]. */
fun episodeKey(feedUrl: String, rawGuid: String): String = "$feedUrl::$rawGuid"

data class EpisodeWithPodcast(
    @Embedded val episode: EpisodeEntity,
    @Relation(
        parentColumn = "podcastFeedUrl",
        entityColumn = "feedUrl"
    )
    val podcast: PodcastEntity
)

@Entity(tableName = "pending_gpodder_actions")
data class PendingGPodderActionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val podcastFeedUrl: String,
    val episodeAudioUrl: String,
    val action: String, // "play" or "new"
    val timestampIso: String,
    val startedSec: Int? = null,
    val positionSec: Int? = null,
    val totalSec: Int? = null
)

@Entity(tableName = "pending_subscription_changes")
data class PendingSubscriptionChangeEntity(
    @PrimaryKey
    val feedUrl: String,
    val isAdd: Boolean, // true = subscribe, false = unsubscribe
    val createdAtEpochMs: Long = System.currentTimeMillis()
)
