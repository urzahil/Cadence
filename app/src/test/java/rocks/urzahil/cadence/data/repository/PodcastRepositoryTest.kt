package rocks.urzahil.cadence.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import rocks.urzahil.cadence.data.download.EpisodeDownloadManager
import rocks.urzahil.cadence.data.gpodder.GPodderClient
import rocks.urzahil.cadence.data.gpodder.GPodderTime
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.episodeKey
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.opml.OpmlManager
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.data.rss.RssFeedParser
import rocks.urzahil.cadence.testutil.TestFeeds
import rocks.urzahil.cadence.testutil.awaitCondition
import rocks.urzahil.cadence.testutil.inMemoryDatabase
import rocks.urzahil.cadence.testutil.testSyncPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class PodcastRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var database: CadenceDatabase
    private lateinit var prefs: SyncPreferences
    private lateinit var repository: PodcastRepository

    /** Path -> response body; anything else is a 404. */
    private val routes = ConcurrentHashMap<String, () -> MockResponse>()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val actionsQueued = AtomicInteger()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val key = "${request.method} ${request.requestUrl?.encodedPath}"
                return routes[key]?.invoke() ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        database = inMemoryDatabase(context)
        prefs = testSyncPreferences(tmp.newFolder("prefs"))
        val http = OkHttpClient()
        repository = PodcastRepository(
            context = context,
            database = database,
            okHttpClient = http,
            rssFeedParser = RssFeedParser(),
            gPodderClient = GPodderClient(http),
            downloadManager = EpisodeDownloadManager(
                tmp.newFolder("episodes"), http, database.episodeDao(), retryDelaysMs = emptyList()
            ),
            syncPreferences = prefs,
            onEpisodeActionsQueued = { actionsQueued.incrementAndGet() }
        )
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
    }

    private fun url(path: String) = server.url(path).toString()

    private fun serveFeed(path: String, title: String, items: List<TestFeeds.Item>) {
        val baseUrl = server.url("/").toString().trimEnd('/')
        routes["GET $path"] = { MockResponse().setBody(TestFeeds.rss(baseUrl, title, items)) }
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private val twoEpisodes = listOf(
        TestFeeds.Item(guid = "ep-1", title = "One", audioPath = "/one.mp3"),
        TestFeeds.Item(guid = "ep-2", title = "Two", audioPath = "/two.mp3", pubDate = "Tue, 02 Dec 2026 10:00:00 GMT")
    )

    // Regression: upsertPodcast used REPLACE, which cascaded and deleted every episode.
    @Test
    fun refreshPreservesPlaybackPlayedAndDownloadState() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")
        val ep2 = episodeKey(feedUrl, "ep-2")
        val audioFile = tmp.newFile("one.mp3").apply { writeBytes(ByteArray(10)) }

        repository.recordPlaybackProgress(ep1, positionMs = 600_000, durationMs = 3_600_000, startedMs = 0, queueGPodderAction = false)
        repository.setEpisodePlayed(ep2, isPlayed = true)
        database.episodeDao().updateDownloadState(ep1, DownloadState.DOWNLOADED, 1f, audioFile.absolutePath, 10)

        val summary = repository.refreshAll()

        assertEquals(1, summary.feedsRefreshed)
        assertEquals(0, summary.feedErrors)
        val one = database.episodeDao().getEpisode(ep1)!!
        assertEquals(600_000L, one.positionMs)
        assertEquals(DownloadState.DOWNLOADED, one.downloadState)
        assertEquals(audioFile.absolutePath, one.localFilePath)
        assertTrue(database.episodeDao().getEpisode(ep2)!!.isPlayed)
    }

    @Test
    fun identicalGuidsInDifferentFeedsDoNotCollide() = runBlocking {
        serveFeed("/a.xml", "Show A", listOf(TestFeeds.Item(guid = "1", title = "A one", audioPath = "/a1.mp3")))
        serveFeed("/b.xml", "Show B", listOf(TestFeeds.Item(guid = "1", title = "B one", audioPath = "/b1.mp3")))
        repository.subscribeToFeed(url("/a.xml"))
        repository.subscribeToFeed(url("/b.xml"))

        assertEquals("A one", database.episodeDao().getEpisode(episodeKey(url("/a.xml"), "1"))!!.title)
        assertEquals("B one", database.episodeDao().getEpisode(episodeKey(url("/b.xml"), "1"))!!.title)
    }

    @Test
    fun unplayedEpisodesAreScopedToTheirShow() = runBlocking {
        serveFeed("/a.xml", "Show A", twoEpisodes)
        serveFeed("/b.xml", "Show B", twoEpisodes)
        repository.subscribeToFeed(url("/a.xml"))
        repository.subscribeToFeed(url("/b.xml"))
        repository.setEpisodePlayed(episodeKey(url("/a.xml"), "ep-2"), isPlayed = true)

        assertEquals(
            listOf(episodeKey(url("/a.xml"), "ep-1")),
            repository.getUnplayedEpisodes(url("/a.xml")).map { it.guid }
        )
        assertEquals(2, repository.getUnplayedEpisodes(url("/b.xml")).size)
    }

    // Regression: the stream used to be closed before the import coroutine read it.
    @Test
    fun importOpmlOpensAndReadsTheDocumentItself() = runBlocking {
        serveFeed("/a.xml", "Show A", twoEpisodes)
        serveFeed("/b.xml", "Show B", twoEpisodes)
        val opml = OpmlManager.export(
            listOf(
                PodcastEntity(feedUrl = url("/a.xml"), title = "A"),
                PodcastEntity(feedUrl = url("/b.xml"), title = "B"),
                PodcastEntity(feedUrl = url("/missing.xml"), title = "Gone")
            )
        )
        val uri = Uri.parse("content://cadence.test/subscriptions.opml")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(opml.toByteArray()))

        val result = repository.importOpml(uri)

        assertEquals(2, result.imported)
        assertEquals(1, result.failed)
        assertEquals(2, database.podcastDao().getSubscribedPodcasts().size)
    }

    @Test
    fun noGPodderActionsAreQueuedWhenSyncIsNotConfigured() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        repository.recordPlaybackProgress(episodeKey(feedUrl, "ep-1"), 60_000, 3_600_000, 0, queueGPodderAction = true)
        repository.setEpisodePlayed(episodeKey(feedUrl, "ep-2"), isPlayed = true)
        repository.unsubscribeFromFeed(feedUrl)

        assertTrue(database.pendingActionDao().getAllActions().isEmpty())
        assertTrue(database.pendingActionDao().getSubscriptionChanges().isEmpty())
    }

    @Test
    fun pendingActionsAreCoalescedPerEpisode() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")

        repository.recordPlaybackProgress(ep1, 60_000, 3_600_000, 0, queueGPodderAction = true)
        repository.recordPlaybackProgress(ep1, 120_000, 3_600_000, 60_000, queueGPodderAction = true)

        val actions = database.pendingActionDao().getAllActions()
        assertEquals(1, actions.size)
        assertEquals(120, actions.single().positionSec)
        assertEquals(60, actions.single().startedSec)
    }

    @Test
    fun markingPlayedWhilePlayingIsNotRevertedByProgressSaves() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")

        repository.recordPlaybackProgress(ep1, 60_000, 3_600_000, 0, queueGPodderAction = false)
        repository.setEpisodePlayed(ep1, isPlayed = true)
        repository.recordPlaybackProgress(ep1, 70_000, 3_600_000, 0, queueGPodderAction = false)

        assertTrue(database.episodeDao().getEpisode(ep1)!!.isPlayed)
    }

    // Regression: marking the playing episode played queued a "finished" action, and the
    // progress save on the next pause replaced it with the current position, so gPodder (and
    // every other client) saw the episode as only partly listened to.
    @Test
    fun markingPlayedWhilePlayingIsNotRevertedInGPodderByProgressSaves() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val ep1 = episodeKey(feedUrl, "ep-1")

        repository.recordPlaybackProgress(ep1, 60_000, 3_600_000, 0, queueGPodderAction = true)
        repository.setEpisodePlayed(ep1, isPlayed = true)
        repository.recordPlaybackProgress(ep1, 70_000, 3_600_000, 0, queueGPodderAction = true)

        val action = database.pendingActionDao().getAllActions().single()
        assertEquals("play", action.action)
        assertEquals(3_600, action.positionSec)
        assertEquals(3_600, action.totalSec)
    }

    @Test
    fun unsubscribeDeletesDownloadedFiles() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")
        val audioFile = tmp.newFile("one.mp3").apply { writeBytes(ByteArray(10)) }
        database.episodeDao().updateDownloadState(ep1, DownloadState.DOWNLOADED, 1f, audioFile.absolutePath, 10)

        repository.unsubscribeFromFeed(feedUrl)

        assertFalse(audioFile.exists())
        assertTrue(database.podcastDao().getSubscribedPodcasts().isEmpty())
    }

    // The show's own row stays (unsubscribed), so the detail screen can offer it again; its
    // episodes go, rather than sitting in the database for the life of the install.
    @Test
    fun unsubscribeRemovesTheShowsEpisodes() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        assertEquals(2, database.episodeDao().getEpisodesForFeed(feedUrl).size)

        repository.unsubscribeFromFeed(feedUrl)

        assertTrue(database.episodeDao().getEpisodesForFeed(feedUrl).isEmpty())
        assertFalse(database.podcastDao().getPodcast(feedUrl)!!.isSubscribed)
    }

    // Re-subscribing re-reads the feed, so the show comes back; its old progress does not.
    @Test
    fun resubscribingStartsTheShowFresh() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")
        repository.recordPlaybackProgress(ep1, 300_000, 3_600_000, 0, queueGPodderAction = false)
        repository.unsubscribeFromFeed(feedUrl)

        repository.subscribeToFeed(feedUrl)

        assertEquals(2, database.episodeDao().getEpisodesForFeed(feedUrl).size)
        assertEquals(0L, database.episodeDao().getEpisode(ep1)!!.positionMs)
    }

    @Test
    fun upNextHidesOldBackCatalogueButKeepsStartedEpisodes() = runBlocking {
        val now = Instant.now()
        fun rfc(i: Instant) = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(i.atZone(java.time.ZoneOffset.UTC))
        serveFeed(
            "/feed.xml", "Show",
            listOf(
                TestFeeds.Item(guid = "new", title = "New", audioPath = "/n.mp3", pubDate = rfc(now.minusSeconds(3_600))),
                TestFeeds.Item(guid = "old", title = "Old", audioPath = "/o.mp3", pubDate = rfc(now.minusSeconds(400L * 86_400))),
                TestFeeds.Item(guid = "old-started", title = "Old started", audioPath = "/os.mp3", pubDate = rfc(now.minusSeconds(500L * 86_400)))
            )
        )
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        repository.recordPlaybackProgress(episodeKey(feedUrl, "old-started"), 30_000, 3_600_000, 0, false)

        val titles = repository.observeUpNext().first().map { it.episode.title }

        assertEquals(listOf("Old started", "New"), titles)
    }

    @Test
    fun upNextFollowsTheUsersOrderThenPutsNewEpisodesAfterIt() = runBlocking {
        val threeEpisodes = twoEpisodes + TestFeeds.Item(
            guid = "ep-3", title = "Three", audioPath = "/three.mp3", pubDate = "Wed, 03 Dec 2026 10:00:00 GMT"
        )
        serveFeed("/feed.xml", "Show", threeEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        fun key(guid: String) = episodeKey(feedUrl, guid)
        suspend fun titles() = repository.getUpNext().map { it.episode.title }
        assertEquals(listOf("One", "Two", "Three"), titles())

        repository.setUpNextOrder(listOf(key("ep-3"), key("ep-1"), key("ep-2")))
        assertEquals(listOf("Three", "One", "Two"), titles())
        assertEquals(titles(), repository.observeUpNext().first().map { it.episode.title })
        assertTrue(repository.observeHasUpNextOrder().first())

        // A newly published episode joins after the ordered ones, and a refresh keeps the order.
        serveFeed(
            "/feed.xml", "Show",
            threeEpisodes + TestFeeds.Item(guid = "ep-4", title = "Four", audioPath = "/four.mp3", pubDate = "Thu, 04 Dec 2026 10:00:00 GMT")
        )
        repository.refreshAll()
        assertEquals(listOf("Three", "One", "Two", "Four"), titles())

        repository.clearUpNextOrder()
        assertEquals(listOf("One", "Two", "Three", "Four"), titles())
        assertFalse(repository.observeHasUpNextOrder().first())
    }

    @Test
    fun gPodderSyncResolvesConflictsAndAppliesUrlRewrites() = runBlocking {
        val oldFeedUrl = url("/feed.xml")
        val newFeedUrl = url("/feed-clean.xml")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        serveFeed("/feed-clean.xml", "Show", twoEpisodes)
        repository.subscribeToFeed(oldFeedUrl)

        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val ep1Audio = url("/one.mp3")
        val ep2Audio = url("/two.mp3")
        // Local progress on ep1, newer than the remote action below.
        repository.recordPlaybackProgress(episodeKey(oldFeedUrl, "ep-1"), 300_000, 3_600_000, 0, queueGPodderAction = true)

        routes["POST /api/2/auth/user/login.json"] = { MockResponse() }
        routes["GET /api/2/subscriptions/user/phone-1.json"] = {
            json("""{"add": [], "remove": [], "timestamp": 100}""")
        }
        routes["POST /api/2/subscriptions/user/phone-1.json"] = {
            json("""{"timestamp": 101, "update_urls": [["$oldFeedUrl", "$newFeedUrl"]]}""")
        }
        routes["GET /api/2/episodes/user.json"] = {
            json(
                """{"timestamp": 102, "actions": [
                  {"podcast": "$oldFeedUrl", "episode": "$ep1Audio", "action": "play", "timestamp": "2020-01-01T00:00:00", "started": 0, "position": 60, "total": 3600},
                  {"podcast": "$oldFeedUrl", "episode": "$ep2Audio", "action": "play", "timestamp": "2020-01-01T00:00:00", "started": 0, "position": 120, "total": 3600}
                ]}"""
            )
        }
        routes["POST /api/2/episodes/user.json"] = { json("""{"timestamp": 103}""") }

        val summary = repository.refreshAll()

        assertNull(summary.gPodderError)
        assertTrue(summary.gPodderSynced)

        // URL rewrite: the show and its episodes moved to the sanitized URL, without duplicates.
        assertNull(database.podcastDao().getPodcast(oldFeedUrl))
        assertNotNull(database.podcastDao().getPodcast(newFeedUrl))
        val episodes = database.episodeDao().observeEpisodesForPodcast(newFeedUrl).first()
        assertEquals(2, episodes.size)

        // Newer local progress kept for ep1; remote progress applied to ep2.
        assertEquals(300_000L, database.episodeDao().getEpisode(episodeKey(newFeedUrl, "ep-1"))!!.positionMs)
        assertEquals(120_000L, database.episodeDao().getEpisode(episodeKey(newFeedUrl, "ep-2"))!!.positionMs)

        // First sync uploads the local library; the pending ep1 action is pushed in API format.
        val subUpload = requests.single { it.method == "POST" && it.path!!.startsWith("/api/2/subscriptions") }
        assertTrue(subUpload.body.readUtf8().contains(oldFeedUrl))
        val epUpload = requests.single { it.method == "POST" && it.path!!.startsWith("/api/2/episodes") }
        val uploaded = Json.parseToJsonElement(epUpload.body.readUtf8()).jsonArray.single().jsonObject
        assertEquals(ep1Audio, uploaded["episode"]!!.jsonPrimitive.content)
        assertEquals(300, uploaded["position"]!!.jsonPrimitive.int)
        val timestamp = uploaded["timestamp"]!!.jsonPrimitive.content
        assertTrue("timestamp $timestamp", Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}""").matches(timestamp))
        assertNotNull(GPodderTime.parse(timestamp))

        assertTrue(database.pendingActionDao().getAllActions().isEmpty())
        val config = prefs.getGPodderConfig()
        assertEquals(101L, config.lastSubscriptionSyncSec)
        assertEquals(103L, config.lastEpisodeSyncSec)
    }

    // Regression: when the rewrite target was already in the library, the old feed was only
    // unsubscribed, leaving its progress and downloads stranded on a hidden show.
    @Test
    fun urlRewriteOntoAnExistingFeedMergesEpisodesProgressAndDownloads() = runBlocking {
        val oldFeedUrl = url("/feed.xml")
        val newFeedUrl = url("/feed-clean.xml")
        val oldOnly = TestFeeds.Item(guid = "ep-3", title = "Three", audioPath = "/three.mp3")
        serveFeed("/feed.xml", "Show", twoEpisodes + oldOnly)
        serveFeed("/feed-clean.xml", "Show", twoEpisodes)
        repository.subscribeToFeed(oldFeedUrl)
        repository.subscribeToFeed(newFeedUrl)

        val dao = database.episodeDao()
        repository.recordPlaybackProgress(episodeKey(oldFeedUrl, "ep-1"), 300_000, 3_600_000, 0, queueGPodderAction = false)
        repository.setEpisodePlayed(episodeKey(oldFeedUrl, "ep-2"), isPlayed = true)
        val oldEp1File = tmp.newFile("old-one.mp3").apply { writeBytes(ByteArray(10)) }
        val oldEp2File = tmp.newFile("old-two.mp3").apply { writeBytes(ByteArray(10)) }
        val newEp2File = tmp.newFile("new-two.mp3").apply { writeBytes(ByteArray(20)) }
        dao.updateDownloadState(episodeKey(oldFeedUrl, "ep-1"), DownloadState.DOWNLOADED, 1f, oldEp1File.absolutePath, 10)
        dao.updateDownloadState(episodeKey(oldFeedUrl, "ep-2"), DownloadState.DOWNLOADED, 1f, oldEp2File.absolutePath, 10)
        dao.updateDownloadState(episodeKey(newFeedUrl, "ep-2"), DownloadState.DOWNLOADED, 1f, newEp2File.absolutePath, 20)

        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        routes["POST /api/2/auth/user/login.json"] = { MockResponse() }
        routes["GET /api/2/subscriptions/user/phone-1.json"] = { json("""{"add": [], "remove": [], "timestamp": 100}""") }
        routes["POST /api/2/subscriptions/user/phone-1.json"] = {
            json("""{"timestamp": 101, "update_urls": [["$oldFeedUrl", "$newFeedUrl"]]}""")
        }
        routes["GET /api/2/episodes/user.json"] = { json("""{"timestamp": 200, "actions": []}""") }

        val summary = repository.refreshAll()

        assertNull(summary.gPodderError)
        assertNull(database.podcastDao().getPodcast(oldFeedUrl))
        assertTrue(dao.getEpisodesForFeed(oldFeedUrl).isEmpty())
        assertEquals(
            setOf("ep-1", "ep-2", "ep-3").map { episodeKey(newFeedUrl, it) }.toSet(),
            dao.getEpisodesForFeed(newFeedUrl).map { it.guid }.toSet()
        )

        // Progress and the only download move to the matching episode.
        val ep1 = dao.getEpisode(episodeKey(newFeedUrl, "ep-1"))!!
        assertEquals(300_000L, ep1.positionMs)
        assertEquals(DownloadState.DOWNLOADED, ep1.downloadState)
        assertEquals(oldEp1File.absolutePath, ep1.localFilePath)
        assertTrue(oldEp1File.exists())

        // Played state merges; the new feed's own download wins and the duplicate is deleted.
        val ep2 = dao.getEpisode(episodeKey(newFeedUrl, "ep-2"))!!
        assertTrue(ep2.isPlayed)
        assertEquals(newEp2File.absolutePath, ep2.localFilePath)
        assertTrue(newEp2File.exists())
        assertFalse(oldEp2File.exists())
    }

    @Test
    fun gPodderAuthFailureIsReportedWithoutBreakingFeedRefresh() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        repository.subscribeToFeed(url("/feed.xml"))
        prefs.saveGPodderCredentials(url("/"), "user", "wrong", "phone-1")
        routes["POST /api/2/auth/user/login.json"] = { MockResponse().setResponseCode(401) }

        val summary = repository.refreshAll()

        assertFalse(summary.gPodderSynced)
        assertTrue(summary.gPodderError!!.contains("401"))
        assertEquals(1, summary.feedsRefreshed)
    }

    @Test
    fun disconnectClearsPendingQueues() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        repository.setEpisodePlayed(episodeKey(feedUrl, "ep-1"), isPlayed = true)
        assertFalse(database.pendingActionDao().getAllActions().isEmpty())

        repository.disconnectGPodder()

        assertTrue(database.pendingActionDao().getAllActions().isEmpty())
        assertTrue(database.pendingActionDao().getSubscriptionChanges().isEmpty())
        assertFalse(prefs.getGPodderConfig().isConfigured)
    }

    // Regression: every refresh re-downloaded and re-parsed every feed in full.
    @Test
    fun unchangedFeedIsFetchedConditionallyAndKeptAsIs() = runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        routes["GET /feed.xml"] = {
            MockResponse()
                .setHeader("ETag", "\"v1\"")
                .setBody(TestFeeds.rss(baseUrl, "Show", twoEpisodes))
        }
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        assertEquals(2, database.episodeDao().getEpisodesForFeed(feedUrl).size)

        routes["GET /feed.xml"] = { MockResponse().setResponseCode(304) }
        val summary = repository.refreshAll()

        // A 304 means "what you have is current", so it counts as refreshed and changes nothing.
        assertEquals(1, summary.feedsRefreshed)
        assertEquals(0, summary.feedErrors)
        assertEquals(2, database.episodeDao().getEpisodesForFeed(feedUrl).size)
        val conditional = requests.last { it.path == "/feed.xml" }
        assertEquals("\"v1\"", conditional.headers["If-None-Match"])
    }

    @Test
    fun validatorsAreNotStoredForAFeedThatYieldedNoEpisodes() = runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        routes["GET /empty.xml"] = {
            MockResponse()
                .setHeader("ETag", "\"v1\"")
                .setBody(TestFeeds.rss(baseUrl, "Show", emptyList()))
        }
        val feedUrl = url("/empty.xml")
        repository.subscribeToFeed(feedUrl)

        // Nothing was read out of it, so the next refresh must ask unconditionally rather than
        // be told "unchanged" for ever.
        assertNull(database.podcastDao().getPodcast(feedUrl)!!.etag)
        serveFeed("/empty.xml", "Show", twoEpisodes)
        repository.refreshAll()

        assertEquals(2, database.episodeDao().getEpisodesForFeed(feedUrl).size)
        assertNull(requests.last { it.path == "/empty.xml" }.headers["If-None-Match"])
    }

    // Regression: an MP3 whose header overstates its length stops short of the 95% mark, so a
    // finished episode stayed unplayed and sat in Up Next for good.
    @Test
    fun finishedEpisodeIsMarkedPlayedEvenWhenItEndsShortOfItsDuration() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep = episodeKey(feedUrl, "ep-1")
        assertTrue(repository.getUpNext().any { it.episode.guid == ep })

        // The file ran out at 92% of the length its header claimed.
        repository.recordPlaybackProgress(
            guid = ep,
            positionMs = 920_000,
            durationMs = 1_000_000,
            startedMs = 0,
            queueGPodderAction = false,
            markPlayed = true
        )

        assertTrue(database.episodeDao().getEpisode(ep)!!.isPlayed)
        assertTrue(repository.getUpNext().none { it.episode.guid == ep })
    }

    // Regression: the uploaded action carried the position the file ran out at, short of the
    // total, so other gPodder clients showed the finished episode as still in progress.
    @Test
    fun finishedEpisodeIsReportedToGPodderAtItsFullLength() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep = episodeKey(feedUrl, "ep-1")

        repository.recordPlaybackProgress(
            guid = ep,
            positionMs = 920_000,
            durationMs = 1_000_000,
            startedMs = 0,
            queueGPodderAction = true,
            markPlayed = true
        )

        val action = database.pendingActionDao().getAllActions().single()
        assertEquals("play", action.action)
        assertEquals(1_000, action.totalSec)
        assertEquals(1_000, action.positionSec)
    }

    // Regression: the lookup was a bare audioUrl match with LIMIT 1, so an action for an
    // episode two shows both publish could land on whichever row was inserted first.
    @Test
    fun episodeActionPrefersTheFeedTheActionNames() = runBlocking {
        val shared = "/shared.mp3"
        val item = listOf(TestFeeds.Item(guid = "ep", title = "Ep", audioPath = shared))
        serveFeed("/old.xml", "First show", item)
        serveFeed("/new.xml", "Second show", item)
        val oldUrl = url("/old.xml")
        val newUrl = url("/new.xml")
        repository.subscribeToFeed(oldUrl)
        repository.subscribeToFeed(newUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveGPodder(episodeActions = {
            json(
                """{"timestamp": 200, "actions": [
                  {"podcast": "$newUrl", "episode": "${url(shared)}", "action": "play", "timestamp": "2026-12-01T00:00:00", "started": 0, "position": 90, "total": 3600}
                ]}"""
            )
        })

        repository.refreshAll()

        assertEquals(90_000L, database.episodeDao().getEpisode(episodeKey(newUrl, "ep"))!!.positionMs)
        assertEquals(0L, database.episodeDao().getEpisode(episodeKey(oldUrl, "ep"))!!.positionMs)
    }

    private fun serveGPodder(
        subscriptionDelta: () -> MockResponse = { json("""{"add": [], "remove": [], "timestamp": 100}""") },
        episodeActions: () -> MockResponse = { json("""{"timestamp": 200, "actions": []}""") }
    ) {
        routes["POST /api/2/auth/user/login.json"] = { MockResponse() }
        routes["GET /api/2/subscriptions/user/phone-1.json"] = subscriptionDelta
        routes["POST /api/2/subscriptions/user/phone-1.json"] = { json("""{"timestamp": 101, "update_urls": []}""") }
        routes["GET /api/2/episodes/user.json"] = episodeActions
        routes["POST /api/2/episodes/user.json"] = { json("""{"timestamp": 201}""") }
    }

    // Regression: a remote subscription whose feed failed to load was dropped, and the cursor
    // moved past it, so it was never fetched again.
    @Test
    fun failedRemoteSubscriptionIsRetriedOnNextSync() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val remoteFeed = url("/remote.xml")
        serveGPodder(subscriptionDelta = { json("""{"add": ["$remoteFeed"], "remove": [], "timestamp": 100}""") })
        routes["GET /remote.xml"] = { MockResponse().setResponseCode(503) }

        val first = repository.refreshAll()

        assertTrue(first.gPodderError!!.contains("retrying"))
        assertNull(database.podcastDao().getPodcast(remoteFeed))
        assertEquals(0L, prefs.getGPodderConfig().lastSubscriptionSyncSec)

        serveFeed("/remote.xml", "Remote", twoEpisodes)
        val second = repository.refreshAll()

        assertNull(second.gPodderError)
        assertTrue(database.podcastDao().getPodcast(remoteFeed)!!.isSubscribed)
        assertEquals(100L, prefs.getGPodderConfig().lastSubscriptionSyncSec)
    }

    @Test
    fun feedSubscribedByGPodderSyncIsNotFetchedTwice() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val remoteFeed = url("/remote.xml")
        serveGPodder(subscriptionDelta = { json("""{"add": ["$remoteFeed"], "remove": [], "timestamp": 100}""") })
        serveFeed("/remote.xml", "Remote", twoEpisodes)

        val summary = repository.refreshAll()

        assertNull(summary.gPodderError)
        assertTrue(database.podcastDao().getPodcast(remoteFeed)!!.isSubscribed)
        assertEquals(1, requests.count { it.method == "GET" && it.path == "/remote.xml" })
    }

    // Regression: gPodder ran before the feed refresh, so an action for a newly published
    // episode found no local episode and was skipped while the cursor moved past it.
    @Test
    fun remoteActionForNewlyPublishedEpisodeIsApplied() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes.take(1))
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val ep2Audio = url("/two.mp3")
        serveGPodder(episodeActions = {
            json(
                """{"timestamp": 200, "actions": [
                  {"podcast": "$feedUrl", "episode": "$ep2Audio", "action": "play", "timestamp": "2026-12-01T00:00:00", "started": 0, "position": 90, "total": 3600}
                ]}"""
            )
        })

        val summary = repository.refreshAll()

        assertTrue(summary.gPodderSynced)
        assertEquals(90_000L, database.episodeDao().getEpisode(episodeKey(feedUrl, "ep-2"))!!.positionMs)
        assertEquals(200L, prefs.getGPodderConfig().lastEpisodeSyncSec)
    }

    @Test
    fun episodeCursorIsHeldWhenTheActionsFeedFailedToRefresh() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes.take(1))
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        routes["GET /feed.xml"] = { MockResponse().setResponseCode(503) }
        val ep2Audio = url("/two.mp3")
        val actions = """{"timestamp": 200, "actions": [
              {"podcast": "$feedUrl", "episode": "$ep2Audio", "action": "play", "timestamp": "2026-12-01T00:00:00", "started": 0, "position": 90, "total": 3600}
            ]}"""
        serveGPodder(episodeActions = { json(actions) })

        repository.refreshAll()

        assertEquals(0L, prefs.getGPodderConfig().lastEpisodeSyncSec)

        // Once the feed loads, the same action is fetched again and applied.
        serveFeed("/feed.xml", "Show", twoEpisodes)
        repository.refreshAll()

        assertEquals(90_000L, database.episodeDao().getEpisode(episodeKey(feedUrl, "ep-2"))!!.positionMs)
        assertEquals(200L, prefs.getGPodderConfig().lastEpisodeSyncSec)
    }

    @Test
    fun unknownEpisodeFromAHealthyFeedDoesNotHoldTheCursor() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveGPodder(episodeActions = {
            json(
                """{"timestamp": 200, "actions": [
                  {"podcast": "$feedUrl", "episode": "${url("/gone.mp3")}", "action": "play", "timestamp": "2026-12-01T00:00:00", "started": 0, "position": 90, "total": 3600}
                ]}"""
            )
        })

        repository.refreshAll()

        assertEquals(200L, prefs.getGPodderConfig().lastEpisodeSyncSec)
    }

    @Test
    fun queuedEpisodeActionsAreUploadedWithoutAFullSync() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        prefs.updateSyncTimestamps(episodeSyncSec = 150)
        serveGPodder()

        repository.recordPlaybackProgress(episodeKey(feedUrl, "ep-1"), 300_000, 3_600_000, 0, queueGPodderAction = true)
        repository.setEpisodePlayed(episodeKey(feedUrl, "ep-2"), isPlayed = true)
        assertEquals(2, actionsQueued.get())
        requests.clear()

        repository.uploadPendingEpisodeActions()

        // Only the upload: no subscription or feed requests, and no pull.
        assertEquals(
            listOf("POST /api/2/auth/user/login.json", "POST /api/2/episodes/user.json"),
            requests.map { "${it.method} ${it.requestUrl?.encodedPath}" }
        )
        val uploaded = Json.parseToJsonElement(requests.last().body.readUtf8()).jsonArray
        assertEquals(
            setOf(url("/one.mp3"), url("/two.mp3")),
            uploaded.map { it.jsonObject["episode"]!!.jsonPrimitive.content }.toSet()
        )
        assertTrue(database.pendingActionDao().getAllActions().isEmpty())
        // Pulling moves the cursor, not uploading: other devices' actions may still be behind it.
        assertEquals(150L, prefs.getGPodderConfig().lastEpisodeSyncSec)

        // Nothing queued: no request at all.
        requests.clear()
        repository.uploadPendingEpisodeActions()
        assertTrue(requests.isEmpty())
    }

    @Test
    fun failedEarlyUploadKeepsTheActionsQueued() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveGPodder()
        routes["POST /api/2/episodes/user.json"] = { MockResponse().setResponseCode(503) }
        repository.recordPlaybackProgress(episodeKey(feedUrl, "ep-1"), 300_000, 3_600_000, 0, queueGPodderAction = true)

        val failure = runCatching { repository.uploadPendingEpisodeActions() }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals(1, database.pendingActionDao().getAllActions().size)

        // Still queued, so the next sync uploads it.
        routes["POST /api/2/episodes/user.json"] = { json("""{"timestamp": 201}""") }
        assertTrue(repository.refreshAll().gPodderSynced)
        assertTrue(database.pendingActionDao().getAllActions().isEmpty())
    }

    // The server sends an early upload back on the next sync, since the upload couldn't move
    // the cursor. Applying it would undo what happened locally since (here a seek while paused,
    // which queues no action).
    @Test
    fun earlyUploadedActionComingBackDoesNotOverwriteLocalProgress() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        val ep1 = episodeKey(feedUrl, "ep-1")
        repository.subscribeToFeed(feedUrl)
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveGPodder()
        repository.recordPlaybackProgress(ep1, 300_000, 3_600_000, 0, queueGPodderAction = true)
        repository.uploadPendingEpisodeActions()
        val echoed = requests.last { it.method == "POST" && it.requestUrl?.encodedPath == "/api/2/episodes/user.json" }
            .body.readUtf8()
        repository.recordPlaybackProgress(ep1, 900_000, 3_600_000, 300_000, queueGPodderAction = false)

        serveGPodder(episodeActions = { json("""{"timestamp": 200, "actions": $echoed}""") })
        val summary = repository.refreshAll()

        assertTrue(summary.gPodderSynced)
        assertEquals(900_000L, database.episodeDao().getEpisode(ep1)!!.positionMs)
        // The cursor is now past the early upload, so it is no longer remembered.
        assertEquals(200L, prefs.getGPodderConfig().lastEpisodeSyncSec)
        assertTrue(prefs.getEarlyUploadedActions().isEmpty())
    }

    @Test
    fun concurrentRefreshesDoNotOverlap() = runBlocking {
        serveFeed("/feed.xml", "Show", twoEpisodes)
        repository.subscribeToFeed(url("/feed.xml"))
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        serveGPodder(subscriptionDelta = {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
            Thread.sleep(200)
            inFlight.decrementAndGet()
            json("""{"add": [], "remove": [], "timestamp": 100}""")
        })

        val summaries = (1..3).map { async(Dispatchers.IO) { repository.refreshAll() } }.awaitAll()

        assertTrue(summaries.all { it.gPodderSynced })
        assertEquals(1, maxInFlight.get())
        assertEquals(3, requests.count { it.method == "GET" && it.path!!.startsWith("/api/2/subscriptions") })
    }

    @Test
    fun bulkMarkPlayedUpdatesEveryEpisodeAcrossChunksAndQueuesOneActionEach() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        val feedUrl = "https://example.com/big.xml"
        database.podcastDao().upsertPodcast(PodcastEntity(feedUrl = feedUrl, title = "Big"))
        // More than one SQL_IN_CHUNK_SIZE, so the chunk boundary is exercised.
        val count = PodcastRepository.SQL_IN_CHUNK_SIZE + 37
        val episodes = (0 until count).map { i ->
            EpisodeEntity(
                guid = episodeKey(feedUrl, "ep-$i"),
                podcastFeedUrl = feedUrl,
                title = "Episode $i",
                audioUrl = "https://cdn.example.com/$i.mp3",
                // The last episode has no known duration, so no "play" action can be queued for it.
                durationMs = if (i == count - 1) 0L else 60_000L
            )
        }
        database.episodeDao().insertIgnore(episodes)

        val unplayed = repository.getUnplayedEpisodes(listOf(feedUrl))
        assertEquals(count, unplayed.size)
        repository.setEpisodesPlayed(unplayed.map { it.guid }, isPlayed = true)

        assertTrue(repository.getUnplayedEpisodes(feedUrl).isEmpty())
        val first = database.episodeDao().getEpisode(episodeKey(feedUrl, "ep-0"))!!
        assertEquals(60_000L, first.positionMs)
        assertTrue(first.playedAtEpochMs > 0)
        val actions = database.pendingActionDao().getAllActions()
        assertEquals(count - 1, actions.size)
        assertTrue(actions.all { it.action == "play" && it.positionSec == 60 && it.totalSec == 60 })

        // Undo path: marking unplayed replaces each episode's pending action instead of adding one.
        repository.setEpisodesPlayed(unplayed.map { it.guid }, isPlayed = false)

        assertEquals(count, repository.getUnplayedEpisodes(feedUrl).size)
        val reverted = database.pendingActionDao().getAllActions()
        assertEquals(count, reverted.size)
        assertTrue(reverted.all { it.action == "new" })
    }

    // Regression: Undo of "mark played" called setEpisodesPlayed(false), which reset the
    // position to 0 and lost the listening progress, locally and on gPodder.
    @Test
    fun undoOfMarkPlayedRestoresPositionAndQueuesItForGPodder() = runBlocking {
        prefs.saveGPodderCredentials(url("/"), "user", "secret", "phone-1")
        serveFeed("/feed.xml", "Show", twoEpisodes)
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep1 = episodeKey(feedUrl, "ep-1")
        val ep2 = episodeKey(feedUrl, "ep-2")
        repository.recordPlaybackProgress(ep1, 600_000, 3_600_000, 0, queueGPodderAction = false)

        val before = repository.getPlayStates(listOf(ep1, ep2))
        repository.setEpisodesPlayed(listOf(ep1, ep2), isPlayed = true)
        assertTrue(database.episodeDao().getEpisode(ep1)!!.isPlayed)

        repository.restorePlayStates(before)

        val one = database.episodeDao().getEpisode(ep1)!!
        assertFalse(one.isPlayed)
        assertEquals(600_000L, one.positionMs)
        assertEquals(0L, one.playedAtEpochMs)
        val two = database.episodeDao().getEpisode(ep2)!!
        assertFalse(two.isPlayed)
        assertEquals(0L, two.positionMs)

        val actions = database.pendingActionDao().getAllActions().associateBy { it.episodeAudioUrl }
        assertEquals(2, actions.size)
        val resumed = actions.getValue(one.audioUrl)
        assertEquals("play", resumed.action)
        assertEquals(600, resumed.positionSec)
        assertEquals("new", actions.getValue(two.audioUrl).action)
    }

    private fun setUnmetered(unmetered: Boolean) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (unmetered) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    private fun daysAgo(days: Long): String =
        DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(days))

    // Regression: an episode first seen on mobile data with "unmetered networks only" was never
    // auto-downloaded, because only the refresh that inserted it ever considered it.
    @Test
    fun autoDownloadDeferredOnMeteredNetworkHappensOnNextUnmeteredRefresh() = runBlocking {
        prefs.setAutoDownloadNewEpisodes(true)
        prefs.setAutoDownloadUnmeteredOnly(true)
        routes["GET /two.mp3"] = { MockResponse().setBody("audio") }
        val one = TestFeeds.Item(guid = "ep-1", title = "One", audioPath = "/one.mp3", pubDate = daysAgo(3))
        val two = TestFeeds.Item(guid = "ep-2", title = "Two", audioPath = "/two.mp3", pubDate = daysAgo(1))
        serveFeed("/feed.xml", "Show", listOf(one))
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep2 = episodeKey(feedUrl, "ep-2")

        setUnmetered(false)
        serveFeed("/feed.xml", "Show", listOf(one, two))
        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.NONE, database.episodeDao().getEpisode(ep2)!!.downloadState)

        setUnmetered(true)
        repository.refreshAll()
        repository.awaitActiveDownloads()
        val downloaded = database.episodeDao().getEpisode(ep2)!!
        assertEquals(DownloadState.DOWNLOADED, downloaded.downloadState)
        assertFalse(downloaded.autoDownloadPending)
        // The episode that was already there when auto-download looked is left alone.
        assertEquals(DownloadState.NONE, database.episodeDao().getEpisode(episodeKey(feedUrl, "ep-1"))!!.downloadState)
    }

    @Test
    fun turningAutoDownloadOffDropsDeferredDownloads() = runBlocking {
        prefs.setAutoDownloadNewEpisodes(true)
        prefs.setAutoDownloadUnmeteredOnly(true)
        routes["GET /two.mp3"] = { MockResponse().setBody("audio") }
        val one = TestFeeds.Item(guid = "ep-1", title = "One", audioPath = "/one.mp3", pubDate = daysAgo(3))
        val two = TestFeeds.Item(guid = "ep-2", title = "Two", audioPath = "/two.mp3", pubDate = daysAgo(1))
        serveFeed("/feed.xml", "Show", listOf(one))
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        val ep2 = episodeKey(feedUrl, "ep-2")

        setUnmetered(false)
        serveFeed("/feed.xml", "Show", listOf(one, two))
        repository.refreshAll()
        assertTrue(database.episodeDao().getEpisode(ep2)!!.autoDownloadPending)

        prefs.setAutoDownloadNewEpisodes(false)
        repository.refreshAll()
        prefs.setAutoDownloadNewEpisodes(true)
        setUnmetered(true)
        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.NONE, database.episodeDao().getEpisode(ep2)!!.downloadState)
    }

    /** Subscribes with auto-download on, then publishes ep-2, served by [audio]. Returns its key. */
    private suspend fun publishAutoDownloadedEpisode(audio: () -> MockResponse): String {
        prefs.setAutoDownloadNewEpisodes(true)
        setUnmetered(true)
        routes["GET /two.mp3"] = audio
        val one = TestFeeds.Item(guid = "ep-1", title = "One", audioPath = "/one.mp3", pubDate = daysAgo(3))
        val two = TestFeeds.Item(guid = "ep-2", title = "Two", audioPath = "/two.mp3", pubDate = daysAgo(1))
        serveFeed("/feed.xml", "Show", listOf(one))
        val feedUrl = url("/feed.xml")
        repository.subscribeToFeed(feedUrl)
        serveFeed("/feed.xml", "Show", listOf(one, two))
        return episodeKey(feedUrl, "ep-2")
    }

    // Regression: a failed auto-download was never tried again, only by tapping "Retry download".
    @Test
    fun autoDownloadThatFailedOnAConnectionProblemIsRetriedByTheNextRefresh() = runBlocking {
        val ep2 = publishAutoDownloadedEpisode { MockResponse().setResponseCode(503) }
        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.FAILED, database.episodeDao().getEpisode(ep2)!!.downloadState)
        assertTrue(repository.hasRetryableAutoDownloads())

        routes["GET /two.mp3"] = { MockResponse().setBody("audio") }
        repository.refreshAll()
        repository.awaitActiveDownloads()
        val downloaded = database.episodeDao().getEpisode(ep2)!!
        assertEquals(DownloadState.DOWNLOADED, downloaded.downloadState)
        assertFalse(downloaded.autoDownloadPending)
        assertFalse(repository.hasRetryableAutoDownloads())
    }

    @Test
    fun autoDownloadOfAMissingFileIsNotRetried() = runBlocking {
        val ep2 = publishAutoDownloadedEpisode { MockResponse().setResponseCode(404) }
        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.FAILED, database.episodeDao().getEpisode(ep2)!!.downloadState)
        assertFalse(repository.hasRetryableAutoDownloads())

        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(1, requests.count { it.path == "/two.mp3" })
    }

    private fun slowAudio() = MockResponse()
        .setBody("x".repeat(1024 * 1024))
        .throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS)

    // Regression: when Android stopped the daily job mid-download, the episode was dropped for good.
    @Test
    fun autoDownloadStoppedWithItsJobResumesOnTheNextRefresh() = runBlocking {
        val ep2 = publishAutoDownloadedEpisode { slowAudio() }
        repository.refreshAll()
        awaitCondition { database.episodeDao().getEpisode(ep2)!!.downloadProgress > 0f }
        repository.cancelActiveDownloads()
        assertEquals(DownloadState.NONE, database.episodeDao().getEpisode(ep2)!!.downloadState)

        routes["GET /two.mp3"] = { MockResponse().setBody("audio") }
        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.DOWNLOADED, database.episodeDao().getEpisode(ep2)!!.downloadState)
    }

    @Test
    fun autoDownloadCancelledByTheUserStaysCancelled() = runBlocking {
        val ep2 = publishAutoDownloadedEpisode { slowAudio() }
        repository.refreshAll()
        awaitCondition { database.episodeDao().getEpisode(ep2)!!.downloadProgress > 0f }
        repository.cancelDownload(ep2)
        repository.awaitActiveDownloads()

        repository.refreshAll()
        repository.awaitActiveDownloads()
        assertEquals(DownloadState.NONE, database.episodeDao().getEpisode(ep2)!!.downloadState)
        assertEquals(1, requests.count { it.path == "/two.mp3" })
    }
}
