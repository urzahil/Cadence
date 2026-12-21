package rocks.urzahil.cadence.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcasts WHERE isSubscribed = 1 ORDER BY title COLLATE NOCASE ASC")
    fun observeSubscribedPodcasts(): Flow<List<PodcastEntity>>

    @Query("SELECT * FROM podcasts WHERE isSubscribed = 1 ORDER BY title COLLATE NOCASE ASC")
    suspend fun getSubscribedPodcasts(): List<PodcastEntity>

    @Query("SELECT * FROM podcasts WHERE feedUrl = :feedUrl LIMIT 1")
    fun observePodcast(feedUrl: String): Flow<PodcastEntity?>

    @Query("SELECT * FROM podcasts WHERE feedUrl = :feedUrl LIMIT 1")
    suspend fun getPodcast(feedUrl: String): PodcastEntity?

    /**
     * Insert-or-update. Must NOT be `@Insert(onConflict = REPLACE)`: REPLACE deletes the
     * existing row first, which cascades to (and wipes) every episode of the podcast.
     */
    @Upsert
    suspend fun upsertPodcast(podcast: PodcastEntity)

    @Query("UPDATE podcasts SET isSubscribed = 0 WHERE feedUrl = :feedUrl")
    suspend fun markUnsubscribed(feedUrl: String)

    @Query("DELETE FROM podcasts WHERE feedUrl = :feedUrl")
    suspend fun deletePodcast(feedUrl: String)
}

/**
 * Unplayed episodes of subscribed shows. Back-catalogue episodes published more than
 * `:backfillMs` before the subscription date are left out unless they were started or
 * downloaded, so subscribing to a long-running show doesn't flood Up Next.
 *
 * Episodes the user placed by dragging come first, in their chosen order; the rest follow,
 * oldest first. Ties (an episode marked unplayed again keeps its old rank) fall back to age.
 */
private const val UP_NEXT_QUERY = """
    SELECT episodes.* FROM episodes
    INNER JOIN podcasts ON episodes.podcastFeedUrl = podcasts.feedUrl
    WHERE podcasts.isSubscribed = 1
      AND episodes.isPlayed = 0
      AND (
        episodes.publishedAtEpochMs >= podcasts.subscribedAtEpochMs - :backfillMs
        OR episodes.positionMs > 0
        OR episodes.downloadState = 'DOWNLOADED'
      )
    ORDER BY episodes.upNextRank IS NULL, episodes.upNextRank ASC, episodes.publishedAtEpochMs ASC
"""

@Dao
interface EpisodeDao {
    /** See [UP_NEXT_QUERY]. */
    @Transaction
    @Query(UP_NEXT_QUERY)
    fun observeUpNext(backfillMs: Long): Flow<List<EpisodeWithPodcast>>

    @Transaction
    @Query(UP_NEXT_QUERY)
    suspend fun getUpNext(backfillMs: Long): List<EpisodeWithPodcast>

    @Query("UPDATE episodes SET upNextRank = :rank WHERE guid = :guid")
    suspend fun setUpNextRank(guid: String, rank: Long)

    /** Stores [guids] as the Up Next order, first to last, in one transaction. */
    @Transaction
    suspend fun setUpNextOrder(guids: List<String>) {
        guids.forEachIndexed { index, guid -> setUpNextRank(guid, index.toLong()) }
    }

    /** Forgets the user's order, so Up Next goes back to oldest first. */
    @Query("UPDATE episodes SET upNextRank = NULL WHERE upNextRank IS NOT NULL")
    suspend fun clearUpNextOrder()

    /** Whether any unplayed episode has a place the user chose. */
    @Query("SELECT EXISTS(SELECT 1 FROM episodes WHERE upNextRank IS NOT NULL AND isPlayed = 0)")
    fun observeHasUpNextOrder(): Flow<Boolean>

    @Transaction
    @Query(
        """
        SELECT * FROM episodes
        WHERE podcastFeedUrl = :feedUrl
        ORDER BY publishedAtEpochMs DESC
        """
    )
    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>>

    /** A show's episodes, newest first: the episode list of a show in Android Auto. */
    @Transaction
    @Query(
        """
        SELECT * FROM episodes
        WHERE podcastFeedUrl = :feedUrl
        ORDER BY publishedAtEpochMs DESC
        LIMIT :limit
        """
    )
    suspend fun getEpisodesForPodcast(feedUrl: String, limit: Int): List<EpisodeWithPodcast>

    @Transaction
    @Query("SELECT * FROM episodes WHERE guid = :guid LIMIT 1")
    fun observeEpisode(guid: String): Flow<EpisodeWithPodcast?>

    @Query("SELECT * FROM episodes WHERE guid = :guid LIMIT 1")
    suspend fun getEpisode(guid: String): EpisodeEntity?

    /** Keep [guids] under SQLite's bound-variable limit; callers chunk large lists. */
    @Query("SELECT * FROM episodes WHERE guid IN (:guids)")
    suspend fun getEpisodes(guids: List<String>): List<EpisodeEntity>

    @Transaction
    @Query("SELECT * FROM episodes WHERE guid = :guid LIMIT 1")
    suspend fun getEpisodeWithPodcast(guid: String): EpisodeWithPodcast?

    /**
     * gPodder identifies an episode by its audio URL alone, which is not unique in the
     * database: a show that moved hosts leaves its old rows behind, and two shows can publish
     * the same file. Callers try the feed the action names first, then fall back to
     * [getSubscribedEpisodeByAudioUrl], so an action can never land on a dead row while the
     * live one sits in a subscribed show.
     */
    @Query("SELECT * FROM episodes WHERE podcastFeedUrl = :feedUrl AND audioUrl = :audioUrl LIMIT 1")
    suspend fun getEpisodeByAudioUrlInFeed(feedUrl: String, audioUrl: String): EpisodeEntity?

    /** See [getEpisodeByAudioUrlInFeed]: the fallback, limited to shows still subscribed to. */
    @Query(
        """
        SELECT episodes.* FROM episodes
        INNER JOIN podcasts ON episodes.podcastFeedUrl = podcasts.feedUrl
        WHERE episodes.audioUrl = :audioUrl AND podcasts.isSubscribed = 1
        LIMIT 1
        """
    )
    suspend fun getSubscribedEpisodeByAudioUrl(audioUrl: String): EpisodeEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(episodes: List<EpisodeEntity>): List<Long>

    @Update
    suspend fun updateEpisode(episode: EpisodeEntity)

    @Query("DELETE FROM episodes WHERE guid = :guid")
    suspend fun deleteEpisode(guid: String)

    /** Drops a show's whole episode list; used when unsubscribing. */
    @Query("DELETE FROM episodes WHERE podcastFeedUrl = :feedUrl")
    suspend fun deleteEpisodesForFeed(feedUrl: String)

    @Query("SELECT * FROM episodes WHERE podcastFeedUrl = :feedUrl")
    suspend fun getEpisodesForFeed(feedUrl: String): List<EpisodeEntity>

    @Query(
        """
        UPDATE episodes
        SET title = :title,
            description = :description,
            audioUrl = :audioUrl,
            artworkUrl = :artworkUrl,
            publishedAtEpochMs = :publishedAtEpochMs,
            durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END
        WHERE guid = :guid
        """
    )
    suspend fun updateMetadata(
        guid: String,
        title: String,
        description: String,
        audioUrl: String,
        artworkUrl: String,
        publishedAtEpochMs: Long,
        durationMs: Long
    )

    @Query(
        """
        UPDATE episodes
        SET positionMs = :positionMs,
            durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END,
            isPlayed = :isPlayed,
            playedAtEpochMs = CASE
                WHEN :isPlayed = 1 AND playedAtEpochMs = 0 THEN :playedAtEpochMs
                WHEN :isPlayed = 0 THEN 0
                ELSE playedAtEpochMs
            END
        WHERE guid = :guid
        """
    )
    suspend fun updatePlaybackProgress(
        guid: String,
        positionMs: Long,
        durationMs: Long,
        isPlayed: Boolean,
        playedAtEpochMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE episodes
        SET isPlayed = :isPlayed,
            positionMs = CASE WHEN :isPlayed = 1 THEN durationMs ELSE 0 END,
            playedAtEpochMs = CASE WHEN :isPlayed = 1 THEN :playedAtEpochMs ELSE 0 END
        WHERE guid = :guid
        """
    )
    suspend fun setPlayed(
        guid: String,
        isPlayed: Boolean,
        playedAtEpochMs: Long = System.currentTimeMillis()
    )

    /** Fills in a length measured from the audio file; never replaces a known one. */
    @Query("UPDATE episodes SET durationMs = :durationMs WHERE guid = :guid AND durationMs <= 0")
    suspend fun setDurationIfUnknown(guid: String, durationMs: Long)

    /** Puts back exactly the played state an Undo captured, position included. */
    @Query(
        """
        UPDATE episodes
        SET isPlayed = :isPlayed,
            positionMs = :positionMs,
            playedAtEpochMs = :playedAtEpochMs
        WHERE guid = :guid
        """
    )
    suspend fun restorePlayState(guid: String, isPlayed: Boolean, positionMs: Long, playedAtEpochMs: Long)

    /** Bulk form of [setPlayed]: one statement for many episodes. Callers chunk large lists. */
    @Query(
        """
        UPDATE episodes
        SET isPlayed = :isPlayed,
            positionMs = CASE WHEN :isPlayed = 1 THEN durationMs ELSE 0 END,
            playedAtEpochMs = CASE WHEN :isPlayed = 1 THEN :playedAtEpochMs ELSE 0 END
        WHERE guid IN (:guids)
        """
    )
    suspend fun setPlayedForEpisodes(
        guids: List<String>,
        isPlayed: Boolean,
        playedAtEpochMs: Long = System.currentTimeMillis()
    )

    /** Also settles any pending auto-download: the episode has been downloaded, or tried. */
    @Query("UPDATE episodes SET downloadState = :state, downloadProgress = :progress, localFilePath = :localFilePath, fileSizeBytes = :fileSizeBytes, autoDownloadPending = 0 WHERE guid = :guid")
    suspend fun updateDownloadState(
        guid: String,
        state: DownloadState,
        progress: Float,
        localFilePath: String?,
        fileSizeBytes: Long
    )

    @Query("UPDATE episodes SET downloadState = 'NONE', downloadProgress = 0, localFilePath = NULL, fileSizeBytes = 0 WHERE downloadState = 'DOWNLOADING'")
    suspend fun resetInterruptedDownloads()

    @Query("UPDATE episodes SET autoDownloadPending = 1 WHERE guid IN (:guids)")
    suspend fun markAutoDownloadPending(guids: List<String>)

    @Query("UPDATE episodes SET autoDownloadPending = 0 WHERE autoDownloadPending = 1")
    suspend fun clearAllAutoDownloadPending()

    /**
     * Deferred auto-downloads that still apply: the show is still subscribed, and the episode
     * is unplayed, not downloaded and published at or after [publishedSinceMs]. Newest first.
     */
    @Query(
        """
        SELECT episodes.* FROM episodes
        INNER JOIN podcasts ON episodes.podcastFeedUrl = podcasts.feedUrl
        WHERE episodes.autoDownloadPending = 1
          AND podcasts.isSubscribed = 1
          AND episodes.isPlayed = 0
          AND episodes.downloadState = 'NONE'
          AND episodes.audioUrl != ''
          AND episodes.publishedAtEpochMs >= :publishedSinceMs
        ORDER BY episodes.publishedAtEpochMs DESC
        """
    )
    suspend fun getPendingAutoDownloads(publishedSinceMs: Long): List<EpisodeEntity>

    @Query("SELECT COALESCE(SUM(fileSizeBytes), 0) FROM episodes WHERE downloadState = 'DOWNLOADED'")
    fun observeDownloadedBytes(): Flow<Long>

    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADED'")
    suspend fun getDownloadedEpisodes(): List<EpisodeEntity>

    /** Downloaded episodes of subscribed shows, newest first: the Downloads tab in Android Auto. */
    @Transaction
    @Query(
        """
        SELECT episodes.* FROM episodes
        INNER JOIN podcasts ON episodes.podcastFeedUrl = podcasts.feedUrl
        WHERE episodes.downloadState = 'DOWNLOADED' AND podcasts.isSubscribed = 1
        ORDER BY episodes.publishedAtEpochMs DESC
        """
    )
    suspend fun getDownloadedEpisodesWithPodcast(): List<EpisodeWithPodcast>

    @Query("SELECT * FROM episodes WHERE podcastFeedUrl = :feedUrl AND downloadState IN ('DOWNLOADING', 'DOWNLOADED')")
    suspend fun getEpisodesWithDownloads(feedUrl: String): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE podcastFeedUrl = :feedUrl AND isPlayed = 0")
    suspend fun getUnplayedEpisodes(feedUrl: String): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE podcastFeedUrl IN (:feedUrls) AND isPlayed = 0")
    suspend fun getUnplayedEpisodesForFeeds(feedUrls: List<String>): List<EpisodeEntity>

    /** Moves episodes to a renamed feed URL, rewriting their feed-scoped keys too. */
    @Query(
        """
        UPDATE episodes
        SET podcastFeedUrl = :newFeedUrl,
            guid = CASE
                WHEN substr(guid, 1, length(:oldFeedUrl) + 2) = :oldFeedUrl || '::'
                THEN :newFeedUrl || substr(guid, length(:oldFeedUrl) + 1)
                ELSE guid
            END
        WHERE podcastFeedUrl = :oldFeedUrl
        """
    )
    suspend fun moveEpisodesToFeed(oldFeedUrl: String, newFeedUrl: String)
}

@Dao
interface PendingActionDao {
    @Insert
    suspend fun insertAction(action: PendingGPodderActionEntity)

    @Insert
    suspend fun insertActions(actions: List<PendingGPodderActionEntity>)

    @Query("DELETE FROM pending_gpodder_actions WHERE episodeAudioUrl = :episodeAudioUrl")
    suspend fun deleteActionsForEpisode(episodeAudioUrl: String)

    @Query("DELETE FROM pending_gpodder_actions WHERE episodeAudioUrl IN (:episodeAudioUrls)")
    suspend fun deleteActionsForEpisodes(episodeAudioUrls: List<String>)

    /** Keeps only the latest pending action per episode so the table stays bounded. */
    @Transaction
    suspend fun replaceActionForEpisode(action: PendingGPodderActionEntity) {
        deleteActionsForEpisode(action.episodeAudioUrl)
        insertAction(action)
    }

    /**
     * Bulk form of [replaceActionForEpisode]. When several actions share an episode, the
     * last one wins. Callers chunk large lists.
     */
    @Transaction
    suspend fun replaceActionsForEpisodes(actions: List<PendingGPodderActionEntity>) {
        val latest = actions.associateBy { it.episodeAudioUrl }.values.toList()
        if (latest.isEmpty()) return
        deleteActionsForEpisodes(latest.map { it.episodeAudioUrl })
        insertActions(latest)
    }

    @Query("SELECT * FROM pending_gpodder_actions ORDER BY id ASC")
    suspend fun getAllActions(): List<PendingGPodderActionEntity>

    @Query("DELETE FROM pending_gpodder_actions WHERE id <= :maxId")
    suspend fun deleteActionsUpTo(maxId: Long)

    @Query("DELETE FROM pending_gpodder_actions WHERE id = :id")
    suspend fun deleteAction(id: Long)

    @Query("UPDATE pending_gpodder_actions SET podcastFeedUrl = :newFeedUrl WHERE podcastFeedUrl = :oldFeedUrl")
    suspend fun renameFeedInActions(oldFeedUrl: String, newFeedUrl: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptionChange(change: PendingSubscriptionChangeEntity)

    @Query("SELECT * FROM pending_subscription_changes")
    suspend fun getSubscriptionChanges(): List<PendingSubscriptionChangeEntity>

    /** Deletes only changes recorded up to [createdAtEpochMs], keeping ones queued mid-upload. */
    @Query("DELETE FROM pending_subscription_changes WHERE createdAtEpochMs <= :createdAtEpochMs")
    suspend fun deleteSubscriptionChangesUpTo(createdAtEpochMs: Long)

    @Query("DELETE FROM pending_gpodder_actions")
    suspend fun clearActions()

    @Query("DELETE FROM pending_subscription_changes")
    suspend fun clearSubscriptionChanges()
}
