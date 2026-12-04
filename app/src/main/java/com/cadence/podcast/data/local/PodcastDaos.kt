package com.cadence.podcast.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPodcast(podcast: PodcastEntity)

    @Query("UPDATE podcasts SET isSubscribed = 0 WHERE feedUrl = :feedUrl")
    suspend fun markUnsubscribed(feedUrl: String)

    @Query("DELETE FROM podcasts WHERE feedUrl = :feedUrl")
    suspend fun deletePodcast(feedUrl: String)
}

@Dao
interface EpisodeDao {
    @Transaction
    @Query(
        """
        SELECT episodes.* FROM episodes
        INNER JOIN podcasts ON episodes.podcastFeedUrl = podcasts.feedUrl
        WHERE podcasts.isSubscribed = 1
        ORDER BY episodes.publishedAtEpochMs DESC
        LIMIT :limit
        """
    )
    fun observeRecentEpisodes(limit: Int = 200): Flow<List<EpisodeWithPodcast>>

    @Transaction
    @Query(
        """
        SELECT * FROM episodes
        WHERE podcastFeedUrl = :feedUrl
        ORDER BY publishedAtEpochMs DESC
        """
    )
    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>>

    @Transaction
    @Query(
        """
        SELECT * FROM episodes
        WHERE downloadState = 'DOWNLOADED'
        ORDER BY publishedAtEpochMs DESC
        """
    )
    fun observeDownloadedEpisodes(): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT * FROM episodes WHERE guid = :guid LIMIT 1")
    suspend fun getEpisode(guid: String): EpisodeEntity?

    @Transaction
    @Query("SELECT * FROM episodes WHERE guid = :guid LIMIT 1")
    suspend fun getEpisodeWithPodcast(guid: String): EpisodeWithPodcast?

    @Query("SELECT * FROM episodes WHERE audioUrl = :audioUrl LIMIT 1")
    suspend fun getEpisodeByAudioUrl(audioUrl: String): EpisodeEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(episodes: List<EpisodeEntity>): List<Long>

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

    @Query("UPDATE episodes SET downloadState = :state, downloadProgress = :progress, localFilePath = :localFilePath, fileSizeBytes = :fileSizeBytes WHERE guid = :guid")
    suspend fun updateDownloadState(
        guid: String,
        state: DownloadState,
        progress: Float,
        localFilePath: String?,
        fileSizeBytes: Long
    )

    @Query("SELECT COALESCE(SUM(fileSizeBytes), 0) FROM episodes WHERE downloadState = 'DOWNLOADED'")
    fun observeDownloadedBytes(): Flow<Long>

    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADED'")
    suspend fun getDownloadedEpisodes(): List<EpisodeEntity>
}

@Dao
interface PendingActionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAction(action: PendingGPodderActionEntity)

    @Query("SELECT * FROM pending_gpodder_actions ORDER BY id ASC")
    suspend fun getAllActions(): List<PendingGPodderActionEntity>

    @Query("DELETE FROM pending_gpodder_actions WHERE id <= :maxId")
    suspend fun deleteActionsUpTo(maxId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubscriptionChange(change: PendingSubscriptionChangeEntity)

    @Query("SELECT * FROM pending_subscription_changes")
    suspend fun getSubscriptionChanges(): List<PendingSubscriptionChangeEntity>

    @Query("DELETE FROM pending_subscription_changes")
    suspend fun clearSubscriptionChanges()
}
