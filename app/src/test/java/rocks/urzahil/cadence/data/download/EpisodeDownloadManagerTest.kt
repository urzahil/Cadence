package rocks.urzahil.cadence.data.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.testutil.awaitCondition
import rocks.urzahil.cadence.testutil.inMemoryDatabase
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class EpisodeDownloadManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var database: CadenceDatabase
    private lateinit var downloadDir: File
    private lateinit var legacyDir: File
    private lateinit var manager: EpisodeDownloadManager

    private val feedUrl = "https://example.com/feed.xml"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        server = MockWebServer().apply { start() }
        database = inMemoryDatabase(context)
        downloadDir = tmp.newFolder("episodes")
        legacyDir = tmp.newFolder("legacy")
        manager = EpisodeDownloadManager(downloadDir, OkHttpClient(), database.episodeDao(), listOf(legacyDir))
        runBlocking { database.podcastDao().upsertPodcast(PodcastEntity(feedUrl = feedUrl, title = "Show")) }
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
    }

    private suspend fun insertEpisode(id: String, audioPath: String = "/$id.mp3"): EpisodeEntity {
        val episode = EpisodeEntity(
            guid = "$feedUrl::$id",
            podcastFeedUrl = feedUrl,
            title = id,
            audioUrl = server.url(audioPath).toString()
        )
        database.episodeDao().insertIgnore(listOf(episode))
        return episode
    }

    private suspend fun state(guid: String) = database.episodeDao().getEpisode(guid)!!

    @Test
    fun fileExtensionComesFromTheUrlPath() {
        assertEquals("m4a", EpisodeDownloadManager.fileExtensionFor("https://x.com/a/ep.M4A?token=1.2.3"))
        assertEquals("mp3", EpisodeDownloadManager.fileExtensionFor("https://x.com/a/episode"))
        assertEquals("mp3", EpisodeDownloadManager.fileExtensionFor("https://x.com/a/ep.mp3#t=10"))
        assertEquals("mp3", EpisodeDownloadManager.fileExtensionFor("https://x.com/v1.2/stream"))
        assertEquals("mp3", EpisodeDownloadManager.fileExtensionFor("https://x.com/a/file.averylongext"))
    }

    @Test
    fun completedDownloadIsStoredAndMarkedDownloaded() = runBlocking {
        val bytes = ByteArray(64 * 1024) { it.toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadState == DownloadState.DOWNLOADED }

        val stored = state(episode.guid)
        val file = File(stored.localFilePath!!)
        assertTrue(file.exists())
        assertEquals(downloadDir.absolutePath, file.parentFile!!.absolutePath)
        assertEquals(bytes.size.toLong(), stored.fileSizeBytes)
        assertTrue(file.name.endsWith(".mp3"))
        awaitCondition { !manager.isDownloading(episode.guid) }
        assertTrue(downloadDir.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun httpErrorMarksDownloadFailed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadState == DownloadState.FAILED }
        awaitCondition { !manager.isDownloading(episode.guid) }
    }

    // Regression: cancelling used to leave the row stuck in DOWNLOADING and the .part file behind.
    @Test
    fun cancellingResetsStateAndRemovesPartialFile() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(ByteArray(1024 * 1024)))
                .throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS)
        )
        val episode = insertEpisode("slow")

        manager.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadProgress > 0f }
        manager.cancelDownload(episode.guid)

        awaitCondition { !manager.isDownloading(episode.guid) }
        val stored = state(episode.guid)
        assertEquals(DownloadState.NONE, stored.downloadState)
        assertNull(stored.localFilePath)
        assertTrue(downloadDir.listFiles()!!.isEmpty())
    }

    @Test
    fun startingTheSameDownloadTwiceRunsItOnce() = runBlocking {
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(ByteArray(256 * 1024)))
                .throttleBody(32 * 1024, 50, TimeUnit.MILLISECONDS)
        )
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        manager.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadState == DownloadState.DOWNLOADED }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun reconcileResetsInterruptedAndMissingDownloadsAndDeletesOrphans() = runBlocking {
        val dao = database.episodeDao()
        val interrupted = insertEpisode("interrupted")
        val missing = insertEpisode("missing")
        val kept = insertEpisode("kept")
        val keptFile = File(downloadDir, "kept.mp3").apply { writeBytes(ByteArray(4)) }
        val orphan = File(downloadDir, "orphan.mp3").apply { writeBytes(ByteArray(4)) }
        val legacyOrphan = File(legacyDir, "old.mp3").apply { writeBytes(ByteArray(4)) }
        dao.updateDownloadState(interrupted.guid, DownloadState.DOWNLOADING, 0.5f, null, 10)
        dao.updateDownloadState(missing.guid, DownloadState.DOWNLOADED, 1f, File(downloadDir, "gone.mp3").absolutePath, 4)
        dao.updateDownloadState(kept.guid, DownloadState.DOWNLOADED, 1f, keptFile.absolutePath, 4)

        manager.reconcile()

        assertEquals(DownloadState.NONE, state(interrupted.guid).downloadState)
        assertEquals(DownloadState.NONE, state(missing.guid).downloadState)
        assertEquals(DownloadState.DOWNLOADED, state(kept.guid).downloadState)
        assertTrue(keptFile.exists())
        assertFalse(orphan.exists())
        assertFalse(legacyOrphan.exists())
    }

    @Test
    fun deleteDownloadRemovesFileAndResetsState() = runBlocking {
        val episode = insertEpisode("ep1")
        val file = File(downloadDir, "ep1.mp3").apply { writeBytes(ByteArray(4)) }
        database.episodeDao().updateDownloadState(episode.guid, DownloadState.DOWNLOADED, 1f, file.absolutePath, 4)

        manager.deleteDownload(state(episode.guid))

        assertFalse(file.exists())
        assertEquals(DownloadState.NONE, state(episode.guid).downloadState)
    }
}
