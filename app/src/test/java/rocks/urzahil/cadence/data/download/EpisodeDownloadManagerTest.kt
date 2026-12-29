package rocks.urzahil.cadence.data.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.testutil.awaitCondition
import rocks.urzahil.cadence.testutil.inMemoryDatabase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.util.concurrent.atomic.AtomicInteger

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
        manager = EpisodeDownloadManager(
            downloadDir, OkHttpClient(), database.episodeDao(), listOf(legacyDir),
            availableBytes = { Long.MAX_VALUE / 2 }, retryDelaysMs = listOf(10L, 10L)
        )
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

    private fun managerWithFreeSpace(reservedBytes: Long, availableBytes: (File) -> Long) =
        EpisodeDownloadManager(
            downloadDir, OkHttpClient(), database.episodeDao(),
            availableBytes = availableBytes, reservedBytes = reservedBytes
        )

    @Test
    fun downloadLargerThanFreeSpaceIsRefusedUpFront() = runBlocking {
        val small = managerWithFreeSpace(reservedBytes = 500_000L) { 1_000_000L }
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(600_000))))
        val episode = insertEpisode("big")
        val failure = async(start = CoroutineStart.UNDISPATCHED) { small.storageFailures.first() }

        small.downloadEpisode(episode)

        assertEquals(episode.guid, withTimeout(10_000) { failure.await() }.guid)
        awaitCondition { state(episode.guid).downloadState == DownloadState.FAILED }
        awaitCondition { !small.isDownloading(episode.guid) }
        assertTrue(downloadDir.listFiles()!!.isEmpty())
    }

    @Test
    fun downloadOfUnknownSizeStopsWhenStorageRunsLow() = runBlocking {
        // Free space shrinks as the partial file grows; 20 MB free with 16 MB reserved
        // runs out at the 8 MB in-flight check.
        val small = managerWithFreeSpace(reservedBytes = 16L * 1024 * 1024) { dir ->
            20L * 1024 * 1024 - (dir.listFiles()?.sumOf { it.length() } ?: 0L)
        }
        // Chunked: no Content-Length, so only the in-flight check can catch it.
        server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(10 * 1024 * 1024)), 64 * 1024))
        val episode = insertEpisode("unknown-size")
        val failure = async(start = CoroutineStart.UNDISPATCHED) { small.storageFailures.first() }

        small.downloadEpisode(episode)

        assertEquals(episode.guid, withTimeout(20_000) { failure.await() }.guid)
        awaitCondition { state(episode.guid).downloadState == DownloadState.FAILED }
        awaitCondition { !small.isDownloading(episode.guid) }
        assertTrue(downloadDir.listFiles()!!.isEmpty())
    }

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
        server.enqueue(MockResponse().setResponseCode(404))
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadState == DownloadState.FAILED }
        awaitCondition { !manager.isDownloading(episode.guid) }
        // The file isn't there: asking again won't help.
        assertEquals(1, server.requestCount)
    }

    // Regression: a single dropped connection failed the download.
    @Test
    fun droppedConnectionIsRetriedFromTheStart() = runBlocking {
        val bytes = ByteArray(256 * 1024) { it.toByte() }
        server.enqueue(
            MockResponse().setBody(Buffer().write(bytes)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        manager.awaitActiveDownloads()

        val stored = state(episode.guid)
        assertEquals(DownloadState.DOWNLOADED, stored.downloadState)
        assertArrayEquals(bytes, File(stored.localFilePath!!).readBytes())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun downloadFailsOnceRetriesRunOut() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }
        val episode = insertEpisode("ep1")

        manager.downloadEpisode(episode)
        manager.awaitActiveDownloads()

        assertEquals(DownloadState.FAILED, state(episode.guid).downloadState)
        assertEquals(3, server.requestCount)
        assertTrue(downloadDir.listFiles()!!.isEmpty())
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

    // Regression: without a Content-Length the chip sat at "Downloading 0%" for the whole transfer.
    @Test
    fun unknownSizeDownloadReportsIndeterminateProgressAndBytes() = runBlocking {
        server.enqueue(
            MockResponse()
                .setChunkedBody(Buffer().write(ByteArray(3 * 1024 * 1024)), 64 * 1024)
                .throttleBody(256 * 1024, 50, TimeUnit.MILLISECONDS)
        )
        val episode = insertEpisode("chunked")

        manager.downloadEpisode(episode)
        awaitCondition {
            state(episode.guid).let {
                it.downloadProgress == EpisodeDownloadManager.INDETERMINATE_PROGRESS && it.fileSizeBytes > 0L
            }
        }
        awaitCondition { state(episode.guid).downloadState == DownloadState.DOWNLOADED }

        assertEquals(1f, state(episode.guid).downloadProgress)
        assertEquals(3L * 1024 * 1024, state(episode.guid).fileSizeBytes)
    }

    private fun managerReadingDuration(readDurationMs: (File) -> Long) =
        EpisodeDownloadManager(
            downloadDir, OkHttpClient(), database.episodeDao(),
            availableBytes = { Long.MAX_VALUE / 2 }, readDurationMs = readDurationMs
        )

    @Test
    fun downloadFillsInUnknownDurationFromTheFile() = runBlocking {
        val measuring = managerReadingDuration { 1_234_000L }
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(1024))))
        val episode = insertEpisode("no-duration")

        measuring.downloadEpisode(episode)
        awaitCondition { state(episode.guid).downloadState == DownloadState.DOWNLOADED }

        assertEquals(1_234_000L, state(episode.guid).durationMs)
    }

    @Test
    fun downloadKeepsTheFeedDurationAndSurvivesUnreadableFiles() = runBlocking {
        val reads = AtomicInteger(0)
        val measuring = managerReadingDuration {
            reads.incrementAndGet()
            error("not an audio file")
        }
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(1024))))
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(1024))))
        val known = insertEpisode("known").copy(durationMs = 60_000L)
        database.episodeDao().setDurationIfUnknown(known.guid, 60_000L)
        val unreadable = insertEpisode("unreadable")

        measuring.downloadEpisode(known)
        measuring.downloadEpisode(unreadable)
        awaitCondition { state(known.guid).downloadState == DownloadState.DOWNLOADED }
        awaitCondition { state(unreadable.guid).downloadState == DownloadState.DOWNLOADED }

        assertEquals(60_000L, state(known.guid).durationMs)
        assertEquals(0L, state(unreadable.guid).durationMs)
        // Only the episode without a length was measured.
        assertEquals(1, reads.get())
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
