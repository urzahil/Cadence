package rocks.urzahil.cadence.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Builds a version-2 database by hand (the schema shipped before feed-scoped episode keys)
 * and checks that opening it with the current code migrates the keys and keeps the data.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    private val dbName = "migration-test.db"
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    private fun createVersion2Database() {
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(dbName).apply { parentFile?.mkdirs() }, null)
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `podcasts` (`feedUrl` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`author` TEXT NOT NULL, `description` TEXT NOT NULL, `artworkUrl` TEXT NOT NULL, `link` TEXT NOT NULL, " +
                "`lastUpdatedEpochMs` INTEGER NOT NULL, `subscribedAtEpochMs` INTEGER NOT NULL, " +
                "`isSubscribed` INTEGER NOT NULL, PRIMARY KEY(`feedUrl`))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `episodes` (`guid` TEXT NOT NULL, `podcastFeedUrl` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `description` TEXT NOT NULL, `audioUrl` TEXT NOT NULL, `artworkUrl` TEXT NOT NULL, " +
                "`publishedAtEpochMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `positionMs` INTEGER NOT NULL, " +
                "`isPlayed` INTEGER NOT NULL, `playedAtEpochMs` INTEGER NOT NULL, `downloadState` TEXT NOT NULL, " +
                "`downloadProgress` REAL NOT NULL, `localFilePath` TEXT, `fileSizeBytes` INTEGER NOT NULL, " +
                "PRIMARY KEY(`guid`), FOREIGN KEY(`podcastFeedUrl`) REFERENCES `podcasts`(`feedUrl`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_podcastFeedUrl` ON `episodes` (`podcastFeedUrl`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_publishedAtEpochMs` ON `episodes` (`publishedAtEpochMs`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_audioUrl` ON `episodes` (`audioUrl`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pending_gpodder_actions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`podcastFeedUrl` TEXT NOT NULL, `episodeAudioUrl` TEXT NOT NULL, `action` TEXT NOT NULL, " +
                "`timestampIso` TEXT NOT NULL, `startedSec` INTEGER, `positionSec` INTEGER, `totalSec` INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `pending_subscription_changes` (`feedUrl` TEXT NOT NULL, " +
                "`isAdd` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`feedUrl`))"
        )

        val feed = "https://example.com/feed.xml"
        db.execSQL(
            "INSERT INTO podcasts VALUES (?, 'Show', '', '', '', '', 0, 0, 1)",
            arrayOf<Any>(feed)
        )
        // A plain RSS guid, and a key that already used the old "<feed>::<audio url>" fallback.
        db.execSQL(
            "INSERT INTO episodes VALUES ('ep-1', ?, 'One', '', 'https://cdn/1.mp3', '', 0, 0, 42000, 0, 0, 'NONE', 0, NULL, 0)",
            arrayOf<Any>(feed)
        )
        db.execSQL(
            "INSERT INTO episodes VALUES (?, ?, 'Two', '', 'https://cdn/2.mp3', '', 0, 0, 0, 1, 0, 'NONE', 0, NULL, 0)",
            arrayOf<Any>("$feed::https://cdn/2.mp3", feed)
        )
        db.version = 2
        db.close()
    }

    @Test
    fun migratesVersion2EpisodeKeysToFeedScopedKeys() = runBlocking {
        createVersion2Database()

        val database = CadenceDatabase.create(context, dbName)
        try {
            val feed = "https://example.com/feed.xml"
            val one = database.episodeDao().getEpisode(episodeKey(feed, "ep-1"))
            assertNotNull(one)
            assertEquals(42_000L, one!!.positionMs)
            // Already-prefixed keys are not prefixed twice.
            val two = database.episodeDao().getEpisode(episodeKey(feed, "https://cdn/2.mp3"))
            assertNotNull(two)
            assertEquals(true, two!!.isPlayed)
            assertEquals(2, database.episodeDao().observeEpisodesForPodcast(feed).first().size)
        } finally {
            database.close()
        }
    }

    @Test
    fun migratedEpisodesStartWithoutAnUpNextOrder() = runBlocking {
        createVersion2Database()

        val database = CadenceDatabase.create(context, dbName)
        try {
            val feed = "https://example.com/feed.xml"
            val one = database.episodeDao().getEpisode(episodeKey(feed, "ep-1"))
            assertNull(one!!.upNextRank)
            assertEquals(false, database.episodeDao().observeHasUpNextOrder().first())
        } finally {
            database.close()
        }
    }

    @Test
    fun migratedPodcastsStartWithoutHttpValidators() = runBlocking {
        createVersion2Database()

        val database = CadenceDatabase.create(context, dbName)
        try {
            val podcast = database.podcastDao().getPodcast("https://example.com/feed.xml")
            assertNotNull(podcast)
            // Null, so the first refresh after the upgrade asks unconditionally and fills them.
            assertNull(podcast!!.etag)
            assertNull(podcast.lastModified)
        } finally {
            database.close()
        }
    }

    @Test
    fun migratedEpisodesHaveNoPendingAutoDownload() = runBlocking {
        createVersion2Database()

        val database = CadenceDatabase.create(context, dbName)
        try {
            val one = database.episodeDao().getEpisode(episodeKey("https://example.com/feed.xml", "ep-1"))
            assertEquals(false, one!!.autoDownloadPending)
        } finally {
            database.close()
        }
    }
}
