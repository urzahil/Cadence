package com.cadence.podcast.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.cadence.podcast.data.download.EpisodeDownloadManager
import com.cadence.podcast.data.gpodder.EpisodeActionDto
import com.cadence.podcast.data.gpodder.GPodderClient
import com.cadence.podcast.data.local.CadenceDatabase
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.EpisodeWithPodcast
import com.cadence.podcast.data.local.PendingGPodderActionEntity
import com.cadence.podcast.data.local.PendingSubscriptionChangeEntity
import com.cadence.podcast.data.local.PodcastEntity
import com.cadence.podcast.data.opml.OpmlManager
import com.cadence.podcast.data.preferences.GPodderConfig
import com.cadence.podcast.data.preferences.SyncPreferences
import com.cadence.podcast.data.rss.RssFeedParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeFormatter

data class RefreshSummary(
    val feedsRefreshed: Int,
    val feedErrors: Int,
    val gPodderSynced: Boolean,
    val gPodderError: String? = null
)

class PodcastRepository(
    private val context: Context,
    private val database: CadenceDatabase,
    private val okHttpClient: OkHttpClient,
    private val rssFeedParser: RssFeedParser,
    private val gPodderClient: GPodderClient,
    private val downloadManager: EpisodeDownloadManager,
    val syncPreferences: SyncPreferences
) {
    private val podcastDao = database.podcastDao()
    private val episodeDao = database.episodeDao()
    private val pendingActionDao = database.pendingActionDao()

    fun observeSubscribedPodcasts(): Flow<List<PodcastEntity>> = podcastDao.observeSubscribedPodcasts()
    fun observePodcast(feedUrl: String): Flow<PodcastEntity?> = podcastDao.observePodcast(feedUrl)
    fun observeRecentEpisodes(limit: Int = 200): Flow<List<EpisodeWithPodcast>> = episodeDao.observeRecentEpisodes(limit)
    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>> = episodeDao.observeEpisodesForPodcast(feedUrl)
    fun observeDownloadedEpisodes(): Flow<List<EpisodeWithPodcast>> = episodeDao.observeDownloadedEpisodes()
    fun observeDownloadedBytes(): Flow<Long> = episodeDao.observeDownloadedBytes()

    suspend fun getEpisodeWithPodcast(guid: String): EpisodeWithPodcast? = episodeDao.getEpisodeWithPodcast(guid)

    suspend fun subscribeToFeed(rawFeedUrl: String, queueGPodderChange: Boolean = true): PodcastEntity =
        withContext(Dispatchers.IO) {
            val normalizedUrl = normalizeFeedUrl(rawFeedUrl)
            val parsed = fetchAndParseFeed(normalizedUrl)
            val existing = podcastDao.getPodcast(normalizedUrl)
            val entity = parsed.podcast.copy(
                subscribedAtEpochMs = existing?.subscribedAtEpochMs ?: System.currentTimeMillis(),
                isSubscribed = true
            )
            podcastDao.upsertPodcast(entity)
            upsertEpisodesPreservingLocalState(parsed.episodes)
            if (queueGPodderChange) {
                pendingActionDao.upsertSubscriptionChange(
                    PendingSubscriptionChangeEntity(feedUrl = normalizedUrl, isAdd = true)
                )
            }
            entity
        }

    suspend fun unsubscribeFromFeed(feedUrl: String, queueGPodderChange: Boolean = true) =
        withContext(Dispatchers.IO) {
            val episodes = episodeDao.getDownloadedEpisodes().filter { it.podcastFeedUrl == feedUrl }
            episodes.forEach { downloadManager.deleteDownload(it) }
            podcastDao.markUnsubscribed(feedUrl)
            if (queueGPodderChange) {
                pendingActionDao.upsertSubscriptionChange(
                    PendingSubscriptionChangeEntity(feedUrl = feedUrl, isAdd = false)
                )
            }
        }

    suspend fun importOpml(inputStream: InputStream): Int = withContext(Dispatchers.IO) {
        val entries = OpmlManager.parse(inputStream)
        var importedCount = 0
        for (entry in entries) {
            runCatching {
                subscribeToFeed(entry.feedUrl, queueGPodderChange = true)
                importedCount++
            }
        }
        importedCount
    }

    suspend fun exportOpml(): String = withContext(Dispatchers.IO) {
        val podcasts = podcastDao.getSubscribedPodcasts()
        OpmlManager.export(podcasts)
    }

    fun downloadEpisode(episode: EpisodeEntity) {
        downloadManager.downloadEpisode(episode)
    }

    fun cancelDownload(guid: String) {
        downloadManager.cancelDownload(guid)
    }

    suspend fun deleteDownload(episode: EpisodeEntity) {
        downloadManager.deleteDownload(episode)
    }

    suspend fun clearAllDownloads() {
        downloadManager.clearAllDownloads()
    }

    suspend fun recordPlaybackProgress(
        episode: EpisodeEntity,
        positionMs: Long,
        durationMs: Long,
        queueGPodderAction: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val resolvedDuration = if (durationMs > 0) durationMs else episode.durationMs
        val isPlayed = resolvedDuration > 0 && positionMs >= (resolvedDuration * 0.95).toLong()
        episodeDao.updatePlaybackProgress(
            guid = episode.guid,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = resolvedDuration,
            isPlayed = isPlayed || episode.isPlayed
        )
        if (queueGPodderAction) {
            pendingActionDao.insertAction(
                PendingGPodderActionEntity(
                    podcastFeedUrl = episode.podcastFeedUrl,
                    episodeAudioUrl = episode.audioUrl,
                    action = "play",
                    timestampIso = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
                    startedSec = (episode.positionMs / 1000L).toInt(),
                    positionSec = (positionMs / 1000L).toInt(),
                    totalSec = (resolvedDuration / 1000L).toInt().takeIf { it > 0 }
                )
            )
        }
    }

    suspend fun setEpisodePlayed(episode: EpisodeEntity, isPlayed: Boolean) = withContext(Dispatchers.IO) {
        episodeDao.setPlayed(episode.guid, isPlayed)
        val totalSec = (episode.durationMs / 1000L).toInt().takeIf { it > 0 }
        pendingActionDao.insertAction(
            PendingGPodderActionEntity(
                podcastFeedUrl = episode.podcastFeedUrl,
                episodeAudioUrl = episode.audioUrl,
                action = if (isPlayed) "play" else "new",
                timestampIso = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
                startedSec = 0,
                positionSec = if (isPlayed) totalSec ?: 0 else 0,
                totalSec = totalSec
            )
        )
    }

    suspend fun testAndSaveGPodderConfig(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String
    ) = withContext(Dispatchers.IO) {
        val candidate = GPodderConfig(
            serverUrl = serverUrl.trim().trimEnd('/'),
            username = username.trim(),
            password = password,
            deviceId = deviceId.trim().ifBlank { GPodderConfig.defaultDeviceId() }
        )
        gPodderClient.login(candidate)
        gPodderClient.registerDevice(candidate)
        syncPreferences.saveGPodderCredentials(
            serverUrl = candidate.serverUrl,
            username = candidate.username,
            password = candidate.password,
            deviceId = candidate.deviceId
        )
    }

    suspend fun disconnectGPodder() {
        gPodderClient.clearSession()
        syncPreferences.clearGPodderCredentials()
    }

    /**
     * Runs ONLY on app startup or manual user pull-to-refresh / Sync Now.
     * Never scheduled as a background OS job.
     */
    suspend fun refreshAll(): RefreshSummary = withContext(Dispatchers.IO) {
        var gPodderSynced = false
        var gPodderError: String? = null

        val config = syncPreferences.getGPodderConfig()
        if (config.isConfigured) {
            runCatching {
                syncWithGPodder(config)
                gPodderSynced = true
            }.onFailure { err ->
                gPodderError = err.message ?: "gPodder sync failed"
            }
        }

        val subscribed = podcastDao.getSubscribedPodcasts()
        val playbackPrefs = syncPreferences.getPlaybackPreferences()
        val autoDownloadNew = playbackPrefs.autoDownloadNewEpisodes &&
            (!playbackPrefs.autoDownloadWifiOnly || isOnWifi())
        var refreshed = 0
        var errors = 0

        coroutineScope {
            subscribed.map { podcast ->
                async(Dispatchers.IO) {
                    runCatching {
                        val parsed = fetchAndParseFeed(podcast.feedUrl)
                        podcastDao.upsertPodcast(
                            parsed.podcast.copy(
                                subscribedAtEpochMs = podcast.subscribedAtEpochMs,
                                isSubscribed = true
                            )
                        )
                        val newEpisodes = upsertEpisodesPreservingLocalState(parsed.episodes)
                        if (autoDownloadNew) {
                            newEpisodes.forEach { ep ->
                                if (!ep.isPlayed && ep.audioUrl.isNotBlank()) {
                                    downloadEpisode(ep)
                                }
                            }
                        }
                    }
                }
            }.awaitAll().forEach { result ->
                if (result.isSuccess) refreshed++ else errors++
            }
        }

        syncPreferences.updateLastFeedRefresh(System.currentTimeMillis())
        cleanupOldPlayedDownloads()

        RefreshSummary(
            feedsRefreshed = refreshed,
            feedErrors = errors,
            gPodderSynced = gPodderSynced,
            gPodderError = gPodderError
        )
    }

    suspend fun cleanupOldPlayedDownloads() = withContext(Dispatchers.IO) {
        val prefs = syncPreferences.getPlaybackPreferences()
        if (!prefs.autoDeletePlayedDownloads) return@withContext
        val cutoffEpochMs = System.currentTimeMillis() - prefs.autoDeletePlayedHours * 3_600_000L
        episodeDao.getDownloadedEpisodes()
            .filter { it.isPlayed }
            .forEach { ep ->
                val refTime = if (ep.playedAtEpochMs > 0L) ep.playedAtEpochMs else ep.publishedAtEpochMs
                if (refTime <= cutoffEpochMs) {
                    deleteDownload(ep)
                }
            }
    }

    private suspend fun syncWithGPodder(config: GPodderConfig) {
        gPodderClient.login(config)

        // 1. Pull remote subscription changes
        val subDelta = gPodderClient.getSubscriptionChanges(config, config.lastSubscriptionSyncSec)
        val localSubscribed = podcastDao.getSubscribedPodcasts().map { it.feedUrl }.toSet()

        for (remoteAdd in subDelta.add) {
            if (remoteAdd !in localSubscribed) {
                runCatching { subscribeToFeed(remoteAdd, queueGPodderChange = false) }
            }
        }
        for (remoteRemove in subDelta.remove) {
            if (remoteRemove in localSubscribed) {
                runCatching { unsubscribeFromFeed(remoteRemove, queueGPodderChange = false) }
            }
        }

        // 2. Push pending local subscription changes (or initial local library on first sync)
        val pendingSubChanges = pendingActionDao.getSubscriptionChanges()
        val toAdd = mutableListOf<String>()
        val toRemove = mutableListOf<String>()
        if (config.lastSubscriptionSyncSec == 0L) {
            val currentLocal = podcastDao.getSubscribedPodcasts().map { it.feedUrl }
            toAdd += currentLocal.filterNot { it in subDelta.add }
        } else {
            pendingSubChanges.forEach { change ->
                if (change.isAdd) toAdd += change.feedUrl else toRemove += change.feedUrl
            }
        }

        var latestSubTimestamp = subDelta.timestamp
        if (toAdd.isNotEmpty() || toRemove.isNotEmpty()) {
            val uploadResp = gPodderClient.uploadSubscriptionChanges(config, toAdd.distinct(), toRemove.distinct())
            if (uploadResp.timestamp > latestSubTimestamp) {
                latestSubTimestamp = uploadResp.timestamp
            }
            pendingActionDao.clearSubscriptionChanges()
        }

        // 3. Pull remote episode playback actions
        val epResp = gPodderClient.getEpisodeActions(config, config.lastEpisodeSyncSec)
        for (action in epResp.actions) {
            val localEp = episodeDao.getEpisodeByAudioUrl(action.episode) ?: continue
            when (action.action.lowercase()) {
                "play" -> {
                    val posMs = (action.position ?: 0).toLong() * 1000L
                    val totalMs = (action.total ?: 0).toLong() * 1000L
                    val resolvedDuration = if (totalMs > 0) totalMs else localEp.durationMs
                    val played = resolvedDuration > 0 && posMs >= (resolvedDuration * 0.95).toLong()
                    episodeDao.updatePlaybackProgress(
                        guid = localEp.guid,
                        positionMs = posMs,
                        durationMs = resolvedDuration,
                        isPlayed = played
                    )
                }
                "new" -> {
                    episodeDao.setPlayed(localEp.guid, isPlayed = false)
                }
            }
        }

        // 4. Push pending local episode actions
        var latestEpTimestamp = epResp.timestamp
        val pendingActions = pendingActionDao.getAllActions()
        if (pendingActions.isNotEmpty()) {
            val dtoList = pendingActions.map { pending ->
                EpisodeActionDto(
                    podcast = pending.podcastFeedUrl,
                    episode = pending.episodeAudioUrl,
                    device = config.deviceId,
                    action = pending.action,
                    timestamp = pending.timestampIso,
                    started = pending.startedSec,
                    position = pending.positionSec,
                    total = pending.totalSec
                )
            }
            val uploadEpResp = gPodderClient.uploadEpisodeActions(config, dtoList)
            if (uploadEpResp.timestamp > latestEpTimestamp) {
                latestEpTimestamp = uploadEpResp.timestamp
            }
            pendingActionDao.deleteActionsUpTo(pendingActions.maxOf { it.id })
        }

        syncPreferences.updateSyncTimestamps(
            subscriptionSyncSec = latestSubTimestamp,
            episodeSyncSec = latestEpTimestamp
        )
    }

    private fun fetchAndParseFeed(feedUrl: String) =
        okHttpClient.newCall(
            Request.Builder()
                .url(feedUrl)
                .header("User-Agent", "Cadence-Podcast/1.0 (Android)")
                .build()
        ).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Feed returned HTTP ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("Empty RSS response")
            rssFeedParser.parse(feedUrl, body.byteStream())
        }

    private suspend fun upsertEpisodesPreservingLocalState(episodes: List<EpisodeEntity>): List<EpisodeEntity> {
        if (episodes.isEmpty()) return emptyList()
        val rowIds = episodeDao.insertIgnore(episodes)
        val newlyInserted = episodes.filterIndexed { index, _ ->
            rowIds.getOrNull(index)?.let { it != -1L } == true
        }
        for (episode in episodes) {
            episodeDao.updateMetadata(
                guid = episode.guid,
                title = episode.title,
                description = episode.description,
                audioUrl = episode.audioUrl,
                artworkUrl = episode.artworkUrl,
                publishedAtEpochMs = episode.publishedAtEpochMs,
                durationMs = episode.durationMs
            )
        }
        return newlyInserted
    }

    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun normalizeFeedUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }
}
