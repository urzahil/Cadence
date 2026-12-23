package rocks.urzahil.cadence.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import rocks.urzahil.cadence.data.download.EpisodeDownloadManager
import rocks.urzahil.cadence.data.gpodder.GPodderClient
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.local.episodeKey
import rocks.urzahil.cadence.data.repository.PodcastRepository
import rocks.urzahil.cadence.data.rss.RssFeedParser
import rocks.urzahil.cadence.testutil.inMemoryDatabase
import rocks.urzahil.cadence.testutil.testSyncPreferences

@RunWith(RobolectricTestRunner::class)
class MediaLibraryTreeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var database: CadenceDatabase
    private lateinit var tree: MediaLibraryTree

    private val browser = "com.google.android.projection.gearhead"
    private val feedA = "https://a.example/feed.xml"
    private val feedB = "https://b.example/feed.xml"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = inMemoryDatabase(context)
        val http = OkHttpClient()
        val repository = PodcastRepository(
            context = context,
            database = database,
            okHttpClient = http,
            rssFeedParser = RssFeedParser(),
            gPodderClient = GPodderClient(http),
            downloadManager = EpisodeDownloadManager(tmp.newFolder("episodes"), http, database.episodeDao()),
            syncPreferences = testSyncPreferences(tmp.newFolder("prefs"))
        )
        tree = MediaLibraryTree(context, repository)

        runBlocking {
            val podcasts = database.podcastDao()
            podcasts.upsertPodcast(
                PodcastEntity(feedUrl = feedA, title = "Alpha Show", artworkUrl = "https://a.example/art.jpg", subscribedAtEpochMs = 0L)
            )
            podcasts.upsertPodcast(PodcastEntity(feedUrl = feedB, title = "Beta Show", subscribedAtEpochMs = 0L))
            database.episodeDao().insertIgnore(
                listOf(
                    episode(feedA, "a1", "Alpha one", publishedAt = 1_000L),
                    episode(feedA, "a2", "Alpha two", publishedAt = 3_000L, positionMs = 90_000L),
                    episode(feedB, "b1", "Beta one", publishedAt = 2_000L),
                    episode(feedB, "b0", "Beta old", publishedAt = 500L, isPlayed = true)
                )
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun episode(
        feed: String,
        id: String,
        title: String,
        publishedAt: Long,
        positionMs: Long = 0L,
        isPlayed: Boolean = false
    ) = EpisodeEntity(
        guid = episodeKey(feed, id),
        podcastFeedUrl = feed,
        title = title,
        audioUrl = "$feed/$id.mp3",
        publishedAtEpochMs = publishedAt,
        durationMs = 600_000L,
        positionMs = positionMs,
        isPlayed = isPlayed
    )

    @Test
    fun rootListsTheTwoTabs() = runBlocking {
        val tabs = tree.children(MediaLibraryTree.ROOT_ID, browser)!!
        assertEquals(
            listOf(MediaLibraryTree.UP_NEXT_ID, MediaLibraryTree.SHOWS_ID),
            tabs.map { it.mediaId }
        )
        assertEquals(listOf("Up Next", "Podcasts"), tabs.map { it.mediaMetadata.title.toString() })
        assertTrue(tabs.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })
    }

    @Test
    fun upNextListsUnplayedEpisodesOldestFirst() = runBlocking {
        val upNext = tree.children(MediaLibraryTree.UP_NEXT_ID, browser)!!
        assertEquals(listOf("Alpha one", "Beta one", "Alpha two"), upNext.map { it.mediaMetadata.title.toString() })
        assertTrue(upNext.all { it.mediaMetadata.isPlayable == true })
    }

    @Test
    fun upNextMarksDownloadedEpisodesInsteadOfUnplayedOnes() = runBlocking {
        database.episodeDao().updateDownloadState(
            episodeKey(feedB, "b1"), DownloadState.DOWNLOADED, 1f, "/episodes/b1.mp3", 1_000L
        )
        val playback = "android.media.extra.PLAYBACK_STATUS"
        val download = "android.media.extra.DOWNLOAD_STATUS"

        val upNext = tree.children(MediaLibraryTree.UP_NEXT_ID, browser)!!.map { it.mediaMetadata.extras!! }
        // Alpha one, Beta one (downloaded), Alpha two (partially played).
        assertEquals(listOf(0L, 2L, 0L), upNext.map { it.getLong(download, -1L) })
        assertEquals(listOf(false, false, true), upNext.map { it.containsKey(playback) })

        // A show's episodes mix played and unplayed ones, so they keep the played markers.
        val shows = tree.children(MediaLibraryTree.SHOWS_ID, browser)!!
        val episodes = tree.children(shows[1].mediaId, browser)!!.map { it.mediaMetadata.extras!! }
        assertEquals(listOf(0, 2), episodes.map { it.getInt(playback, -1) })
    }

    @Test
    fun showsLeadToTheirEpisodesNewestFirst() = runBlocking {
        val shows = tree.children(MediaLibraryTree.SHOWS_ID, browser)!!
        assertEquals(listOf("Alpha Show", "Beta Show"), shows.map { it.mediaMetadata.title.toString() })
        // Artwork is handed out through our provider, which Auto can read.
        assertEquals("content", shows.first().mediaMetadata.artworkUri?.scheme)

        val episodes = tree.children(shows[1].mediaId, browser)!!
        assertEquals(listOf("Beta one", "Beta old"), episodes.map { it.mediaMetadata.title.toString() })
    }

    @Test
    fun unknownParentHasNoChildren() = runBlocking {
        assertNull(tree.children("nope", browser))
    }

    @Test
    fun pickedEpisodeResumesWithUpNextQueuedBehindIt() = runBlocking {
        val picked = episodeKey(feedA, "a2")
        val queue = tree.queueStartingWith(picked)!!
        assertEquals(0, queue.startIndex)
        assertEquals(90_000L, queue.startPositionMs)
        // Last in Up Next, so the rest of Up Next follows from its top.
        assertEquals(
            listOf(picked, episodeKey(feedA, "a1"), episodeKey(feedB, "b1")),
            queue.mediaItems.map { it.mediaId }
        )
        assertNotNull(queue.mediaItems.first().localConfiguration)
    }

    @Test
    fun playedEpisodeStartsOver() = runBlocking {
        val queue = tree.queueStartingWith(episodeKey(feedB, "b0"))!!
        assertEquals(0L, queue.startPositionMs)
    }

    @Test
    fun voiceSearchFindsShowsAndDefaultsToUpNext() = runBlocking {
        assertEquals(episodeKey(feedA, "a1"), tree.search(null))
        assertEquals(episodeKey(feedB, "b1"), tree.search("beta"))
        assertNull(tree.search("gamma"))
    }
}
