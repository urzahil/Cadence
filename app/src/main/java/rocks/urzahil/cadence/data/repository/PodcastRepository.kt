package rocks.urzahil.cadence.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.room.withTransaction
import rocks.urzahil.cadence.data.download.EpisodeDownloadManager
import rocks.urzahil.cadence.data.gpodder.EpisodeActionDto
import rocks.urzahil.cadence.data.gpodder.GPodderClient
import rocks.urzahil.cadence.data.gpodder.GPodderException
import rocks.urzahil.cadence.data.gpodder.GPodderTime
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.EpisodeWithPodcast
import rocks.urzahil.cadence.data.local.PendingGPodderActionEntity
import rocks.urzahil.cadence.data.local.PendingSubscriptionChangeEntity
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.local.episodeKey
import rocks.urzahil.cadence.data.network.executeCancellable
import rocks.urzahil.cadence.data.network.limitedTo
import rocks.urzahil.cadence.data.network.readAtMost
import rocks.urzahil.cadence.data.opml.OpmlManager
import rocks.urzahil.cadence.data.preferences.GPodderConfig
import rocks.urzahil.cadence.data.preferences.PlaybackPreferences
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.data.rss.ParsedFeed
import rocks.urzahil.cadence.data.rss.RssFeedParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

data class RefreshSummary(
    val feedsRefreshed: Int,
    val feedErrors: Int,
    val gPodderSynced: Boolean,
    val gPodderError: String? = null
)

data class OpmlImportResult(val imported: Int, val failed: Int)

/** An episode's played state and progress, captured so an Undo can put it back exactly. */
data class EpisodePlayState(
    val guid: String,
    val isPlayed: Boolean,
    val positionMs: Long,
    val playedAtEpochMs: Long
)

class PodcastRepository(
    private val context: Context,
    private val database: CadenceDatabase,
    private val okHttpClient: OkHttpClient,
    private val rssFeedParser: RssFeedParser,
    private val gPodderClient: GPodderClient,
    private val downloadManager: EpisodeDownloadManager,
    val syncPreferences: SyncPreferences,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Called after a gPodder episode action is queued (pause, end of an episode, marking played
     * or unplayed), to have [uploadPendingEpisodeActions] run soon instead of at the next sync.
     */
    private val onEpisodeActionsQueued: () -> Unit = {}
) {
    private val podcastDao = database.podcastDao()
    private val episodeDao = database.episodeDao()
    private val pendingActionDao = database.pendingActionDao()
    private val refreshMutex = Mutex()

    fun observeSubscribedPodcasts(): Flow<List<PodcastEntity>> = podcastDao.observeSubscribedPodcasts()
    fun observePodcast(feedUrl: String): Flow<PodcastEntity?> = podcastDao.observePodcast(feedUrl)
    fun observeUpNext(): Flow<List<EpisodeWithPodcast>> = episodeDao.observeUpNext(UP_NEXT_BACKFILL_MS)
    suspend fun getUpNext(): List<EpisodeWithPodcast> = episodeDao.getUpNext(UP_NEXT_BACKFILL_MS)
    fun observeHasUpNextOrder(): Flow<Boolean> = episodeDao.observeHasUpNextOrder()

    /** Saves [guids] as the Up Next order, first to last. */
    suspend fun setUpNextOrder(guids: List<String>) = withContext(ioDispatcher) {
        episodeDao.setUpNextOrder(guids)
    }

    /** Drops the user's Up Next order: back to oldest first. */
    suspend fun clearUpNextOrder() = withContext(ioDispatcher) {
        episodeDao.clearUpNextOrder()
    }
    fun observeEpisodesForPodcast(feedUrl: String): Flow<List<EpisodeWithPodcast>> = episodeDao.observeEpisodesForPodcast(feedUrl)
    fun observeEpisode(guid: String): Flow<EpisodeWithPodcast?> = episodeDao.observeEpisode(guid)
    fun observeDownloadedBytes(): Flow<Long> = episodeDao.observeDownloadedBytes()

    /** Episodes whose download failed for lack of storage. */
    val downloadStorageFailures: Flow<EpisodeEntity> = downloadManager.storageFailures

    suspend fun getEpisodeWithPodcast(guid: String): EpisodeWithPodcast? = episodeDao.getEpisodeWithPodcast(guid)

    // One-shot reads for Android Auto's browse tree (see playback/MediaLibraryTree).
    suspend fun getSubscribedPodcasts(): List<PodcastEntity> = podcastDao.getSubscribedPodcasts()
    suspend fun getEpisodesForPodcast(feedUrl: String, limit: Int): List<EpisodeWithPodcast> =
        episodeDao.getEpisodesForPodcast(feedUrl, limit)

    /**
     * The key of the subscribed episode with this audio URL. Episode keys are feed-scoped, so a
     * gPodder URL rewrite re-keys every episode of the feed; this is how whatever is playing
     * finds itself again (see PlaybackController).
     */
    suspend fun getSubscribedEpisodeGuidByAudioUrl(audioUrl: String): String? =
        withContext(ioDispatcher) { episodeDao.getSubscribedEpisodeByAudioUrl(audioUrl)?.guid }
    suspend fun getUnplayedEpisodes(feedUrl: String): List<EpisodeEntity> = episodeDao.getUnplayedEpisodes(feedUrl)
    suspend fun getUnplayedEpisodes(feedUrls: Collection<String>): List<EpisodeEntity> =
        feedUrls.distinct().chunked(SQL_IN_CHUNK_SIZE).flatMap { episodeDao.getUnplayedEpisodesForFeeds(it) }

    /** Startup housekeeping: fixes download state left behind by process death or a backup restore. */
    suspend fun runStartupMaintenance() = withContext(ioDispatcher) {
        downloadManager.reconcile()
    }

    suspend fun subscribeToFeed(rawFeedUrl: String, queueGPodderChange: Boolean = true): PodcastEntity =
        withContext(ioDispatcher) {
            val normalizedUrl = normalizeFeedUrl(rawFeedUrl)
            // Unconditional: nothing is stored for this feed yet, so a 304 would leave us with
            // no episodes at all.
            val fetched = fetchFeed(normalizedUrl).requireParsed()
            val parsed = fetched.feed
            val entity = database.withTransaction {
                val existing = podcastDao.getPodcast(normalizedUrl)
                val entity = parsed.podcast.copy(
                    subscribedAtEpochMs = existing?.takeIf { it.isSubscribed }?.subscribedAtEpochMs
                        ?: System.currentTimeMillis(),
                    isSubscribed = true,
                    etag = fetched.storableEtag,
                    lastModified = fetched.storableLastModified
                )
                podcastDao.upsertPodcast(entity)
                upsertEpisodesPreservingLocalState(parsed.episodes)
                entity
            }
            if (queueGPodderChange && isGPodderConfigured()) {
                pendingActionDao.upsertSubscriptionChange(
                    PendingSubscriptionChangeEntity(feedUrl = normalizedUrl, isAdd = true)
                )
            }
            entity
        }

    suspend fun unsubscribeFromFeed(feedUrl: String, queueGPodderChange: Boolean = true) =
        withContext(ioDispatcher) {
            // Includes in-progress downloads, so they don't finish after the show is gone.
            episodeDao.getEpisodesWithDownloads(feedUrl).forEach { downloadManager.deleteDownload(it) }
            // The podcast row stays, with isSubscribed = 0: the detail screen reads it to offer
            // subscribing again, and a gPodder URL rewrite merges against it. Its episodes go,
            // so an unsubscribed show stops costing a row per episode for good. Unsubscribing
            // first means an interrupted delete leaves stale rows rather than a subscribed show
            // with no episodes, which the next refresh would re-insert with its progress lost.
            database.withTransaction {
                podcastDao.markUnsubscribed(feedUrl)
                episodeDao.deleteEpisodesForFeed(feedUrl)
            }
            if (queueGPodderChange && isGPodderConfigured()) {
                pendingActionDao.upsertSubscriptionChange(
                    PendingSubscriptionChangeEntity(feedUrl = feedUrl, isAdd = false)
                )
            }
        }

    /** Reads the OPML document itself, so the stream is never used after it is closed. */
    suspend fun importOpml(uri: Uri): OpmlImportResult = withContext(ioDispatcher) {
        val bytes = context.contentResolver.openInputStream(uri)
            ?.use { it.readAtMost(MAX_OPML_BYTES, "That file") }
            ?: throw IllegalArgumentException("Could not open the selected file")
        val entries = OpmlManager.parse(ByteArrayInputStream(bytes))
        val results = entries.mapConcurrently(FEED_FETCH_CONCURRENCY) { entry ->
            runCatchingCancellable { subscribeToFeed(entry.feedUrl, queueGPodderChange = true) }
        }
        OpmlImportResult(
            imported = results.count { it.isSuccess },
            failed = results.count { it.isFailure }
        )
    }

    suspend fun exportOpml(): String = withContext(ioDispatcher) {
        OpmlManager.export(podcastDao.getSubscribedPodcasts())
    }

    fun downloadEpisode(episode: EpisodeEntity) {
        downloadManager.downloadEpisode(episode)
    }

    /** Waits for running downloads (e.g. auto-downloads a refresh started) to finish. */
    suspend fun awaitActiveDownloads() = downloadManager.awaitActiveDownloads()

    /**
     * Whether an auto-download failed on a connection problem and another refresh could fetch it
     * now, on the current network.
     */
    suspend fun hasRetryableAutoDownloads(): Boolean = withContext(ioDispatcher) {
        val prefs = syncPreferences.getPlaybackPreferences()
        prefs.autoDownloadNewEpisodes && prefs.autoDownloadsAllowedNow() &&
            episodeDao.getPendingAutoDownloads(System.currentTimeMillis() - AUTO_DOWNLOAD_MAX_AGE_MS)
                .any { it.downloadState == DownloadState.FAILED }
    }

    /** Stops running downloads; for a background job that is being cancelled. */
    suspend fun cancelActiveDownloads() = downloadManager.cancelActiveDownloads()

    fun cancelDownload(guid: String) {
        downloadManager.cancelDownload(guid)
    }

    suspend fun deleteDownload(episode: EpisodeEntity) {
        downloadManager.deleteDownload(episode)
    }

    suspend fun clearAllDownloads() {
        downloadManager.clearAllDownloads()
    }

    /**
     * Persists playback progress. The played flag is read fresh from the database, so a
     * "mark played/unplayed" made while the episode is playing is never overwritten by a
     * stale snapshot.
     *
     * @param startedMs where the current listening session started (gPodder `started`).
     * @param markPlayed the episode is known to have finished, whatever the position says.
     *   The 95%-of-duration rule below can't tell: an MP3 whose header overstates its length
     *   (common with VBR) stops short of the threshold, and a stream of unknown length never
     *   reaches it, which used to leave finished episodes sitting unplayed in Up Next.
     */
    suspend fun recordPlaybackProgress(
        guid: String,
        positionMs: Long,
        durationMs: Long,
        startedMs: Long,
        queueGPodderAction: Boolean,
        markPlayed: Boolean = false
    ) = withContext(ioDispatcher) {
        val episode = episodeDao.getEpisode(guid) ?: return@withContext
        val resolvedDuration = if (durationMs > 0) durationMs else episode.durationMs
        val position = positionMs.coerceAtLeast(0L)
        val reachedEnd = markPlayed ||
            (resolvedDuration > 0 && position >= (resolvedDuration * PLAYED_THRESHOLD).toLong())
        episodeDao.updatePlaybackProgress(
            guid = guid,
            positionMs = position,
            durationMs = resolvedDuration,
            isPlayed = reachedEnd || episode.isPlayed
        )
        if (queueGPodderAction && isGPodderConfigured()) {
            val totalSec = TimeUnit.MILLISECONDS.toSeconds(resolvedDuration).toInt().takeIf { it > 0 }
            // gPodder has no "played" flag: other clients decide from position against total.
            // A finished episode is reported at its full length, as "mark played" does, so one
            // that stopped short of the duration its feed claims still counts as played there.
            // So is one already marked played: starting playback unmarks an episode, so it is
            // only still played here when the user marked it while listening, and reporting the
            // position would replace the "finished" action that mark queued.
            val positionSec = if ((reachedEnd || episode.isPlayed) && totalSec != null) {
                totalSec
            } else {
                TimeUnit.MILLISECONDS.toSeconds(position).toInt()
            }
            pendingActionDao.replaceActionForEpisode(
                PendingGPodderActionEntity(
                    podcastFeedUrl = episode.podcastFeedUrl,
                    episodeAudioUrl = episode.audioUrl,
                    action = "play",
                    timestampIso = GPodderTime.format(Instant.now()),
                    startedSec = TimeUnit.MILLISECONDS.toSeconds(startedMs.coerceIn(0L, position)).toInt()
                        .coerceAtMost(positionSec),
                    positionSec = positionSec,
                    totalSec = totalSec
                )
            )
            onEpisodeActionsQueued()
        }
    }

    suspend fun setEpisodePlayed(guid: String, isPlayed: Boolean) = setEpisodesPlayed(listOf(guid), isPlayed)

    /**
     * Marks many episodes played/unplayed in a single transaction, so the change is one
     * commit and one invalidation of the observed episode lists instead of one per episode.
     */
    suspend fun setEpisodesPlayed(guids: Collection<String>, isPlayed: Boolean) = withContext(ioDispatcher) {
        if (guids.isEmpty()) return@withContext
        val queueGPodderActions = isGPodderConfigured()
        val playedAtEpochMs = System.currentTimeMillis()
        val timestampIso = GPodderTime.format(Instant.now())
        database.withTransaction {
            guids.distinct().chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
                val episodes = episodeDao.getEpisodes(chunk)
                if (episodes.isEmpty()) return@forEach
                episodeDao.setPlayedForEpisodes(episodes.map { it.guid }, isPlayed, playedAtEpochMs)
                if (queueGPodderActions) {
                    pendingActionDao.replaceActionsForEpisodes(
                        episodes.mapNotNull { playedStateAction(it, isPlayed, timestampIso) }
                    )
                }
            }
        }
        if (queueGPodderActions) onEpisodeActionsQueued()
    }

    /** Reads the current played state and progress of [guids], for [restorePlayStates]. */
    suspend fun getPlayStates(guids: Collection<String>): List<EpisodePlayState> = withContext(ioDispatcher) {
        guids.distinct().chunked(SQL_IN_CHUNK_SIZE).flatMap { chunk ->
            episodeDao.getEpisodes(chunk).map {
                EpisodePlayState(it.guid, it.isPlayed, it.positionMs, it.playedAtEpochMs)
            }
        }
    }

    /**
     * Undo for [setEpisodesPlayed]: restores played flag, position and played time, and tells
     * gPodder the restored state, replacing the action the original change queued.
     */
    suspend fun restorePlayStates(states: Collection<EpisodePlayState>) = withContext(ioDispatcher) {
        if (states.isEmpty()) return@withContext
        val queueGPodderActions = isGPodderConfigured()
        val timestampIso = GPodderTime.format(Instant.now())
        database.withTransaction {
            states.forEach { state ->
                episodeDao.restorePlayState(state.guid, state.isPlayed, state.positionMs, state.playedAtEpochMs)
            }
            if (queueGPodderActions) {
                val byGuid = states.associateBy { it.guid }
                val actions = byGuid.keys.toList().chunked(SQL_IN_CHUNK_SIZE).flatMap { chunk ->
                    episodeDao.getEpisodes(chunk).mapNotNull { episode ->
                        val state = byGuid.getValue(episode.guid)
                        if (!state.isPlayed && state.positionMs > 0L) {
                            val totalSec = TimeUnit.MILLISECONDS.toSeconds(episode.durationMs).toInt().takeIf { it > 0 }
                            PendingGPodderActionEntity(
                                podcastFeedUrl = episode.podcastFeedUrl,
                                episodeAudioUrl = episode.audioUrl,
                                action = "play",
                                timestampIso = timestampIso,
                                startedSec = 0,
                                positionSec = TimeUnit.MILLISECONDS.toSeconds(state.positionMs).toInt(),
                                totalSec = totalSec
                            )
                        } else {
                            playedStateAction(episode, state.isPlayed, timestampIso)
                        }
                    }
                }
                pendingActionDao.replaceActionsForEpisodes(actions)
            }
        }
        if (queueGPodderActions) onEpisodeActionsQueued()
    }

    private fun playedStateAction(
        episode: EpisodeEntity,
        isPlayed: Boolean,
        timestampIso: String
    ): PendingGPodderActionEntity? {
        val totalSec = TimeUnit.MILLISECONDS.toSeconds(episode.durationMs).toInt().takeIf { it > 0 }
        return when {
            !isPlayed -> PendingGPodderActionEntity(
                podcastFeedUrl = episode.podcastFeedUrl,
                episodeAudioUrl = episode.audioUrl,
                action = "new", // started/position/total are only defined for "play"
                timestampIso = timestampIso
            )
            // A completed play can only be expressed when the duration is known.
            totalSec != null -> PendingGPodderActionEntity(
                podcastFeedUrl = episode.podcastFeedUrl,
                episodeAudioUrl = episode.audioUrl,
                action = "play",
                timestampIso = timestampIso,
                startedSec = 0,
                positionSec = totalSec,
                totalSec = totalSec
            )
            else -> null
        }
    }

    suspend fun testAndSaveGPodderConfig(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String
    ) = withContext(ioDispatcher) {
        val candidate = GPodderConfig(
            serverUrl = serverUrl.trim().trimEnd('/'),
            username = username.trim(),
            password = password,
            deviceId = deviceId.trim().ifBlank { GPodderConfig.generateDeviceId() }
        )
        require(GPodderConfig.isValidDeviceId(candidate.deviceId)) {
            "Device ID may only contain letters, digits, '.', '-' and '_'"
        }
        gPodderClient.login(candidate)
        gPodderClient.registerDevice(candidate)
        syncPreferences.saveGPodderCredentials(
            serverUrl = candidate.serverUrl,
            username = candidate.username,
            password = candidate.password,
            deviceId = candidate.deviceId
        )
    }

    suspend fun disconnectGPodder() = withContext(ioDispatcher) {
        gPodderClient.clearSession()
        syncPreferences.clearGPodderCredentials()
        pendingActionDao.clearActions()
        pendingActionDao.clearSubscriptionChanges()
    }

    /**
     * Runs on app startup, when the app returns to the foreground after a while, on manual
     * pull-to-refresh / Sync Now, and from the daily background refresh (`DailyRefreshWorker`).
     *
     * Serialised by [refreshMutex]: a second call waits for the first to finish instead of
     * racing it over the pending gPodder queues and sync cursors.
     */
    suspend fun refreshAll(): RefreshSummary = withContext(ioDispatcher) {
        refreshMutex.withLock { refreshAllLocked() }
    }

    private suspend fun refreshAllLocked(): RefreshSummary {
        val gPodderErrors = mutableListOf<String>()
        val config = syncPreferences.getGPodderConfig()

        // 1. Subscriptions first, so remote additions, removals and URL rewrites decide what gets refreshed.
        val subscriptionSync = if (config.isConfigured) {
            runCatchingCancellable { syncSubscriptions(config) }
                .onFailure { err ->
                    gPodderErrors += describeGPodderError(err)
                    // The stored session is no good: drop it so the next sync logs in again
                    // (see GPodderClient.ensureLogin).
                    if (err is GPodderException && err.isAuthError) gPodderClient.clearSession()
                }
                .getOrNull()
        } else {
            null
        }

        // 2. Refresh every subscribed feed, except those step 1 has just subscribed to and fetched.
        val justAdded = subscriptionSync?.addedFeeds.orEmpty()
        val subscribed = podcastDao.getSubscribedPodcasts().filter { it.feedUrl !in justAdded }
        val autoDownloadCutoffMs = System.currentTimeMillis() - AUTO_DOWNLOAD_MAX_AGE_MS
        val playbackPrefs = syncPreferences.getPlaybackPreferences()
        val autoDownloadNew = playbackPrefs.autoDownloadNewEpisodes

        val results = subscribed.mapConcurrently(FEED_FETCH_CONCURRENCY) { podcast ->
            runCatchingCancellable {
                val fetched = fetchFeed(podcast.feedUrl, podcast.etag, podcast.lastModified)
                // Unchanged upstream: no body to download, no parse, no database writes.
                // Counts as a successful refresh.
                if (fetched is FeedFetch.Parsed) {
                    database.withTransaction {
                        podcastDao.upsertPodcast(
                            fetched.feed.podcast.copy(
                                subscribedAtEpochMs = podcast.subscribedAtEpochMs,
                                isSubscribed = true,
                                etag = fetched.storableEtag,
                                lastModified = fetched.storableLastModified
                            )
                        )
                        val inserted = upsertEpisodesPreservingLocalState(fetched.feed.episodes)
                        if (autoDownloadNew) {
                            // Only recent ones, and only a few: when a show moves hosts and its
                            // GUIDs change, its whole back catalogue looks "new" and must not all
                            // download. Marked rather than downloaded here: an episode first seen
                            // on a network auto-downloads may not use is still fetched on the
                            // next refresh that runs on one.
                            val picked = inserted
                                .filter {
                                    !it.isPlayed && it.audioUrl.isNotBlank() &&
                                        it.publishedAtEpochMs >= autoDownloadCutoffMs
                                }
                                .sortedByDescending { it.publishedAtEpochMs }
                                .take(AUTO_DOWNLOAD_MAX_PER_FEED)
                                .map { it.guid }
                            if (picked.isNotEmpty()) episodeDao.markAutoDownloadPending(picked)
                        }
                    }
                }
            }
        }
        if (autoDownloadNew) {
            if (playbackPrefs.autoDownloadsAllowedNow()) {
                episodeDao.getPendingAutoDownloads(publishedSinceMs = autoDownloadCutoffMs)
                    .forEach { downloadEpisode(it) }
            }
        } else {
            // Turning auto-download off drops what it was still waiting to fetch.
            episodeDao.clearAllAutoDownloadPending()
        }
        val failedFeeds = subscribed.zip(results)
            .filter { (_, result) -> result.isFailure }
            .mapTo(HashSet()) { (podcast, _) -> podcast.feedUrl }

        // 3. Episode actions after the refresh, so an action for an episode published since the
        //    last refresh finds that episode instead of being skipped.
        var gPodderSynced = false
        if (subscriptionSync != null) {
            runCatchingCancellable {
                syncEpisodeActions(config, unavailableFeeds = failedFeeds + subscriptionSync.failedFeeds)
            }.onSuccess { episodeSync ->
                syncPreferences.updateSyncTimestamps(
                    subscriptionSyncSec = subscriptionSync.cursor,
                    episodeSyncSec = episodeSync.cursor,
                    clearEarlyUploads = !episodeSync.cursorHeld
                )
                gPodderSynced = true
                if (subscriptionSync.failedFeeds.isNotEmpty()) {
                    gPodderErrors += "${subscriptionSync.failedFeeds.size} gPodder subscription change(s) " +
                        "couldn't be applied; retrying on next sync"
                }
            }.onFailure { err ->
                gPodderErrors += describeGPodderError(err)
                if (err is GPodderException && err.isAuthError) gPodderClient.clearSession()
            }
        }

        syncPreferences.updateLastFeedRefresh(System.currentTimeMillis())
        cleanupOldPlayedDownloads()

        return RefreshSummary(
            feedsRefreshed = results.count { it.isSuccess },
            feedErrors = results.count { it.isFailure },
            gPodderSynced = gPodderSynced,
            gPodderError = gPodderErrors.takeIf { it.isNotEmpty() }?.joinToString(" • ")
        )
    }

    suspend fun cleanupOldPlayedDownloads() = withContext(ioDispatcher) {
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

    /**
     * @property cursor the subscription cursor to store once the whole sync succeeds. It stays at
     *   the previous value when a remote change couldn't be applied, so the next sync fetches it again.
     * @property failedFeeds feeds whose remote change couldn't be applied locally.
     * @property addedFeeds feeds subscribed to (and so already fetched) by this sync.
     */
    private data class SubscriptionSyncResult(
        val cursor: Long,
        val failedFeeds: Set<String>,
        val addedFeeds: Set<String>
    )

    private suspend fun syncSubscriptions(config: GPodderConfig): SubscriptionSyncResult {
        gPodderClient.ensureLogin(config)

        // Pull remote subscription changes. A local change still waiting to be uploaded
        // wins over the remote one for the same feed.
        val subDelta = gPodderClient.getSubscriptionChanges(config, config.lastSubscriptionSyncSec)
        val pendingByFeed = pendingActionDao.getSubscriptionChanges().associateBy { it.feedUrl }
        val localSubscribed = podcastDao.getSubscribedPodcasts().map { it.feedUrl }.toSet()

        val remoteAdds = subDelta.add.filter { it !in localSubscribed && pendingByFeed[it]?.isAdd != false }
        val addResults = remoteAdds.mapConcurrently(FEED_FETCH_CONCURRENCY) { url ->
            runCatchingCancellable { subscribeToFeed(url, queueGPodderChange = false) }
        }
        val remoteRemoves = subDelta.remove.filter { it in localSubscribed && pendingByFeed[it]?.isAdd != true }
        val removeResults = remoteRemoves.map { url ->
            runCatchingCancellable { unsubscribeFromFeed(url, queueGPodderChange = false) }
        }
        val failedFeeds = (remoteAdds.zip(addResults) + remoteRemoves.zip(removeResults))
            .filter { (_, result) -> result.isFailure }
            .mapTo(LinkedHashSet()) { (url, _) -> url }

        // Push pending local subscription changes (or the whole local library on first sync).
        val pendingSubChanges = pendingActionDao.getSubscriptionChanges()
        val toAdd = linkedSetOf<String>()
        val toRemove = linkedSetOf<String>()
        if (config.lastSubscriptionSyncSec == 0L) {
            toAdd += podcastDao.getSubscribedPodcasts().map { it.feedUrl }.filterNot { it in subDelta.add }
        }
        pendingSubChanges.forEach { change ->
            if (change.isAdd) toAdd += change.feedUrl else toRemove += change.feedUrl
        }
        toAdd.removeAll(toRemove)

        var latestSubTimestamp = subDelta.timestamp
        if (toAdd.isNotEmpty() || toRemove.isNotEmpty()) {
            val uploadResp = gPodderClient.uploadSubscriptionChanges(config, toAdd.toList(), toRemove.toList())
            latestSubTimestamp = maxOf(latestSubTimestamp, uploadResp.timestamp)
            uploadResp.urlRewrites().forEach { (oldUrl, newUrl) -> renameFeed(oldUrl, newUrl) }
        }
        pendingSubChanges.maxOfOrNull { it.createdAtEpochMs }?.let {
            pendingActionDao.deleteSubscriptionChangesUpTo(it)
        }

        // Re-fetching from the old cursor is safe: changes that were applied, and our own
        // uploads, are filtered out above because they already match the local library.
        val cursor = if (failedFeeds.isEmpty()) latestSubTimestamp else config.lastSubscriptionSyncSec
        val addedFeeds = addResults.mapNotNullTo(HashSet()) { it.getOrNull()?.feedUrl }
        return SubscriptionSyncResult(cursor, failedFeeds, addedFeeds)
    }

    /**
     * Pulls and pushes episode actions and returns the episode cursor to store.
     *
     * An action for an episode that isn't in the database is skipped. If its podcast is in
     * [unavailableFeeds] (its refresh or remote subscription failed this time), the episode may
     * simply be missing for now, so the cursor isn't advanced and the action is fetched again.
     */
    private suspend fun syncEpisodeActions(config: GPodderConfig, unavailableFeeds: Set<String>): EpisodeSyncResult {
        // Pull remote episode actions: newest per episode, skipped when a newer local
        // action is still pending (it will be pushed below).
        val epResp = gPodderClient.getEpisodeActions(config, config.lastEpisodeSyncSec)
        val pendingByEpisode = pendingActionDao.getAllActions().associateBy { it.episodeAudioUrl }
        val earlyUploads = syncPreferences.getEarlyUploadedActions()
        val latestRemote = epResp.actions
            .filter { it.action.lowercase() in setOf("play", "new") }
            .groupBy { it.episode }
            .mapValues { (_, actions) -> actions.maxBy { GPodderTime.parse(it.timestamp) ?: Instant.EPOCH } }

        var holdCursor = false
        for ((audioUrl, action) in latestRemote) {
            // This device's own latest action, uploaded by [uploadPendingEpisodeActions] since
            // the last sync: the local state is already that or newer, so leave it alone.
            val remoteSec = GPodderTime.parse(action.timestamp)?.epochSecond
            if (remoteSec != null && SyncPreferences.earlyUploadKey(remoteSec, audioUrl) in earlyUploads) continue

            // The feed the action names wins; only then any subscribed show carrying that
            // audio URL (the feed URL may be spelled differently on the server).
            val localEp = episodeDao.getEpisodeByAudioUrlInFeed(action.podcast, audioUrl)
                ?: episodeDao.getSubscribedEpisodeByAudioUrl(audioUrl)
            if (localEp == null) {
                if (action.podcast in unavailableFeeds) holdCursor = true
                continue
            }
            val remoteTime = GPodderTime.parse(action.timestamp) ?: Instant.EPOCH
            val pending = pendingByEpisode[audioUrl]
            if (pending != null) {
                val localTime = GPodderTime.parse(pending.timestampIso) ?: Instant.EPOCH
                if (!remoteTime.isAfter(localTime)) continue
                pendingActionDao.deleteAction(pending.id) // remote is newer: don't push the stale local one
            }
            when (action.action.lowercase()) {
                "play" -> {
                    val posMs = (action.position ?: 0).toLong() * 1000L
                    val totalMs = (action.total ?: 0).toLong() * 1000L
                    val resolvedDuration = if (totalMs > 0) totalMs else localEp.durationMs
                    val reachedEnd = resolvedDuration > 0 && posMs >= (resolvedDuration * PLAYED_THRESHOLD).toLong()
                    episodeDao.updatePlaybackProgress(
                        guid = localEp.guid,
                        positionMs = posMs,
                        durationMs = resolvedDuration,
                        isPlayed = reachedEnd || localEp.isPlayed
                    )
                }
                "new" -> episodeDao.setPlayed(localEp.guid, isPlayed = false)
            }
        }

        // Push pending local episode actions.
        val pendingActions = pendingActionDao.getAllActions()
        val uploadTimestamp = if (pendingActions.isEmpty()) 0L else pushEpisodeActions(config, pendingActions)
        val latestEpTimestamp = maxOf(epResp.timestamp, uploadTimestamp)

        return if (holdCursor) {
            EpisodeSyncResult(cursor = config.lastEpisodeSyncSec, cursorHeld = true)
        } else {
            EpisodeSyncResult(cursor = latestEpTimestamp, cursorHeld = false)
        }
    }

    /**
     * Uploads the queued episode actions now, without the rest of a sync: called shortly after
     * playback pauses or stops, an episode ends, or episodes are marked played or unplayed, so
     * other devices see the progress without waiting for the next sync.
     *
     * Upload only: the episode cursor is left alone, since pulling is what moves it. The actions
     * are remembered instead, so the next sync recognises them when the server sends them back.
     * Nothing to do when gPodder isn't set up or nothing is queued.
     *
     * @throws java.io.IOException when the upload fails; the actions stay queued.
     */
    suspend fun uploadPendingEpisodeActions() = withContext(ioDispatcher) {
        // Serialised with [refreshAll], which also uploads and deletes the queued actions.
        refreshMutex.withLock {
            val config = syncPreferences.getGPodderConfig()
            val pendingActions = pendingActionDao.getAllActions()
            if (!config.isConfigured || pendingActions.isEmpty()) return@withLock
            // Remembered before uploading, so an upload that lands just before the process
            // dies is still recognised. One that fails leaves a key nothing will match.
            syncPreferences.addEarlyUploadedActions(
                pendingActions.mapNotNull { pending ->
                    GPodderTime.parse(pending.timestampIso)?.let {
                        SyncPreferences.earlyUploadKey(it.epochSecond, pending.episodeAudioUrl)
                    }
                }
            )
            try {
                gPodderClient.ensureLogin(config)
                pushEpisodeActions(config, pendingActions)
            } catch (err: GPodderException) {
                if (err.isAuthError) gPodderClient.clearSession()
                throw err
            }
        }
    }

    /**
     * Uploads [pendingActions], read from the queue, and deletes them from it; returns the
     * server's timestamp for the upload. The caller holds [refreshMutex].
     */
    private suspend fun pushEpisodeActions(
        config: GPodderConfig,
        pendingActions: List<PendingGPodderActionEntity>
    ): Long {
        val dtoList = pendingActions.map { pending ->
            EpisodeActionDto(
                podcast = pending.podcastFeedUrl,
                episode = pending.episodeAudioUrl,
                device = config.deviceId,
                action = pending.action,
                // Rows from older versions used ISO_INSTANT; normalise to the API format.
                timestamp = GPodderTime.parse(pending.timestampIso)?.let(GPodderTime::format),
                started = pending.startedSec.takeIf { pending.action == "play" },
                position = pending.positionSec.takeIf { pending.action == "play" },
                total = pending.totalSec.takeIf { pending.action == "play" }
            )
        }
        val response = gPodderClient.uploadEpisodeActions(config, dtoList)
        pendingActionDao.deleteActionsUpTo(pendingActions.maxOf { it.id })
        return response.timestamp
    }

    /**
     * @property cursor the episode cursor to store.
     * @property cursorHeld the cursor stayed where it was, so actions behind it come back next time.
     */
    private data class EpisodeSyncResult(val cursor: Long, val cursorHeld: Boolean)

    /**
     * Applies a server-side URL rewrite (`update_urls`) to the local library.
     *
     * When [newUrl] is already in the library, the old feed is merged into it: listening progress,
     * played state and downloads move to the matching episode, and episodes only the old feed had
     * are moved across. Nothing is left behind on the old, unsubscribed feed.
     */
    private suspend fun renameFeed(oldUrl: String, newUrl: String) {
        if (oldUrl == newUrl || podcastDao.getPodcast(oldUrl) == null) return
        // Cancelled outside the transaction: a running download writes to the database, and
        // waiting for it inside the transaction would deadlock.
        episodeDao.getEpisodesWithDownloads(oldUrl)
            .filter { it.downloadState == DownloadState.DOWNLOADING }
            .forEach { downloadManager.deleteDownload(it) }

        val redundantFiles = database.withTransaction {
            val oldPodcast = podcastDao.getPodcast(oldUrl) ?: return@withTransaction emptyList<String>()
            val existingNew = podcastDao.getPodcast(newUrl)
            val files = if (existingNew == null) {
                // The validators belong to the old URL; the new one is a different resource.
                podcastDao.upsertPodcast(oldPodcast.copy(feedUrl = newUrl, etag = null, lastModified = null))
                emptyList<String>()
            } else {
                podcastDao.upsertPodcast(
                    existingNew.copy(isSubscribed = existingNew.isSubscribed || oldPodcast.isSubscribed)
                )
                mergeEpisodesIntoFeed(oldUrl, newUrl)
            }
            // Episodes not merged above don't collide with the new feed's keys, so they move as-is.
            episodeDao.moveEpisodesToFeed(oldUrl, newUrl)
            podcastDao.deletePodcast(oldUrl)
            pendingActionDao.renameFeedInActions(oldUrl, newUrl)
            files
        }
        redundantFiles.forEach { path -> runCatching { File(path).delete() } }
    }

    /**
     * Must be called inside a transaction. Folds each episode of [oldUrl] that also exists in
     * [newUrl] (same RSS guid or same audio URL) into the new one and deletes the old row.
     * Returns the paths of downloaded files that became redundant.
     */
    private suspend fun mergeEpisodesIntoFeed(oldUrl: String, newUrl: String): List<String> {
        val newEpisodes = episodeDao.getEpisodesForFeed(newUrl)
        // Latest state per merged row, in case two old episodes fold into the same new one.
        val merged = HashMap<String, EpisodeEntity>()
        val newByKey = newEpisodes.associateBy { it.guid }
        val newByAudioUrl = newEpisodes.filter { it.audioUrl.isNotBlank() }.associateBy { it.audioUrl }
        val oldKeyPrefix = "$oldUrl::"
        val redundantFiles = mutableListOf<String>()

        for (old in episodeDao.getEpisodesForFeed(oldUrl)) {
            val movedKey = if (old.guid.startsWith(oldKeyPrefix)) {
                episodeKey(newUrl, old.guid.removePrefix(oldKeyPrefix))
            } else {
                old.guid
            }
            val match = newByKey[movedKey] ?: newByAudioUrl[old.audioUrl] ?: continue
            val target = merged[match.guid] ?: match

            val keepOldDownload = old.downloadState == DownloadState.DOWNLOADED &&
                target.downloadState != DownloadState.DOWNLOADED
            if (old.downloadState == DownloadState.DOWNLOADED && !keepOldDownload) {
                old.localFilePath?.let(redundantFiles::add)
            }
            val updated = target.copy(
                positionMs = maxOf(target.positionMs, old.positionMs),
                isPlayed = target.isPlayed || old.isPlayed,
                playedAtEpochMs = maxOf(target.playedAtEpochMs, old.playedAtEpochMs),
                // The place the user dragged this episode to survives the merge.
                upNextRank = target.upNextRank ?: old.upNextRank,
                downloadState = if (keepOldDownload) old.downloadState else target.downloadState,
                downloadProgress = if (keepOldDownload) old.downloadProgress else target.downloadProgress,
                localFilePath = if (keepOldDownload) old.localFilePath else target.localFilePath,
                fileSizeBytes = if (keepOldDownload) old.fileSizeBytes else target.fileSizeBytes,
                autoDownloadPending = target.autoDownloadPending || old.autoDownloadPending
            )
            episodeDao.updateEpisode(updated)
            merged[updated.guid] = updated
            episodeDao.deleteEpisode(old.guid)
        }
        return redundantFiles
    }

    private fun describeGPodderError(err: Throwable): String = when {
        err is GPodderException && err.isAuthError ->
            "gPodder rejected your credentials (HTTP ${err.statusCode}). Update them in Settings."
        err is GPodderException && err.statusCode != null ->
            "gPodder server error (HTTP ${err.statusCode})"
        else -> err.message ?: "gPodder sync failed"
    }

    private suspend fun isGPodderConfigured(): Boolean = syncPreferences.getGPodderConfig().isConfigured

    /** The outcome of one conditional feed fetch. */
    private sealed interface FeedFetch {
        /** The server answered 304: what is already stored is current. */
        data object NotModified : FeedFetch

        data class Parsed(
            val feed: ParsedFeed,
            val etag: String?,
            val lastModified: String?
        ) : FeedFetch {
            // Only remembered for a fetch that yielded episodes: a feed we couldn't read
            // anything out of must not be skipped by a 304 on every later refresh.
            private val worthStoring: Boolean get() = feed.episodes.isNotEmpty()
            val storableEtag: String? get() = etag.takeIf { worthStoring }
            val storableLastModified: String? get() = lastModified.takeIf { worthStoring }
        }

        /** For callers that sent no validators, so 304 would be a server bug. */
        fun requireParsed(): Parsed = this as? Parsed
            ?: throw IllegalStateException("Feed returned HTTP 304 for an unconditional request")
    }

    /**
     * Fetches [feedUrl], asking the server to skip the body when nothing changed. The shared
     * client adds the User-Agent (see UserAgentInterceptor); it has no OkHttp cache, so a 304
     * reaches us here instead of being replayed from disk.
     */
    private suspend fun fetchFeed(
        feedUrl: String,
        etag: String? = null,
        lastModified: String? = null
    ): FeedFetch {
        val request = Request.Builder().url(feedUrl)
            .apply {
                etag?.let { header("If-None-Match", it) }
                lastModified?.let { header("If-Modified-Since", it) }
            }
            .build()
        return okHttpClient.newCall(request).executeCancellable { response ->
            // Before isSuccessful, which is 200..299 and so excludes 304.
            if (response.code == HTTP_NOT_MODIFIED) {
                FeedFetch.NotModified
            } else {
                if (!response.isSuccessful) {
                    throw IllegalStateException("Feed returned HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty RSS response")
                FeedFetch.Parsed(
                    feed = rssFeedParser.parse(
                        feedUrl,
                        body.byteStream().limitedTo(MAX_FEED_BYTES, "That feed")
                    ),
                    etag = response.header("ETag"),
                    lastModified = response.header("Last-Modified")
                )
            }
        }
    }

    /** Must be called inside a transaction. Returns only the episodes that were new. */
    private suspend fun upsertEpisodesPreservingLocalState(episodes: List<EpisodeEntity>): List<EpisodeEntity> {
        if (episodes.isEmpty()) return emptyList()
        val unique = episodes.distinctBy { it.guid }
        val rowIds = episodeDao.insertIgnore(unique)
        val newlyInserted = unique.filterIndexed { index, _ -> rowIds.getOrNull(index)?.let { it != -1L } == true }
        val newKeys = newlyInserted.mapTo(HashSet()) { it.guid }
        // Existing rows, so an episode the feed still lists unchanged costs no write at all:
        // most refreshes change nothing, and each UPDATE invalidates every observed query.
        val storedByGuid = unique.map { it.guid }
            .filterNot { it in newKeys }
            .chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { episodeDao.getEpisodes(it) }
            .associateBy { it.guid }
        for (episode in unique) {
            if (episode.guid in newKeys) continue
            val stored = storedByGuid[episode.guid]
            if (stored != null && !episode.feedMetadataDiffersFrom(stored)) continue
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

    /**
     * Whether the feed's copy of an episode differs from [stored] in anything
     * [EpisodeDao.updateMetadata] would write. Duration mirrors that query's own rule: a feed
     * that dropped its `<itunes:duration>` never clears a length already known.
     */
    private fun EpisodeEntity.feedMetadataDiffersFrom(stored: EpisodeEntity): Boolean =
        title != stored.title ||
            description != stored.description ||
            audioUrl != stored.audioUrl ||
            artworkUrl != stored.artworkUrl ||
            publishedAtEpochMs != stored.publishedAtEpochMs ||
            (durationMs > 0L && durationMs != stored.durationMs)

    private fun PlaybackPreferences.autoDownloadsAllowedNow(): Boolean =
        !autoDownloadUnmeteredOnly || isOnUnmeteredNetwork()

    private fun isOnUnmeteredNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun normalizeFeedUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }

    companion object {
        const val PLAYED_THRESHOLD = 0.95
        const val FEED_FETCH_CONCURRENCY = 6

        /** `304 Not Modified`: the stored copy of the feed is still current. */
        private const val HTTP_NOT_MODIFIED = 304

        /**
         * Caps on documents read into memory. Both are far above any real podcast feed or
         * subscription list, and stop a wrong URL (an audio file, a huge page) from being
         * buffered until the app dies.
         */
        private const val MAX_FEED_BYTES = 20L * 1024 * 1024
        private const val MAX_OPML_BYTES = 8 * 1024 * 1024

        /** Stays well under SQLite's bound-variable limit (999 on older Android versions). */
        const val SQL_IN_CHUNK_SIZE = 500

        /** Up Next includes episodes published up to this long before the subscription date. */
        val UP_NEXT_BACKFILL_MS: Long = TimeUnit.DAYS.toMillis(30)

        /** Auto-download skips "new" episodes published longer ago than this. */
        val AUTO_DOWNLOAD_MAX_AGE_MS: Long = TimeUnit.DAYS.toMillis(30)

        /** At most this many episodes of one show are auto-downloaded per refresh. */
        const val AUTO_DOWNLOAD_MAX_PER_FEED = 5
    }
}

/** Like [runCatching], but never swallows coroutine cancellation. */
internal suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

internal suspend fun <T, R> List<T>.mapConcurrently(limit: Int, block: suspend (T) -> R): List<R> =
    coroutineScope {
        val semaphore = Semaphore(limit)
        map { item -> async { semaphore.withPermit { block(item) } } }.awaitAll()
    }
