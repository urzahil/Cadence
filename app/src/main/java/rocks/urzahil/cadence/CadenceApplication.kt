package rocks.urzahil.cadence

import android.app.Application
import rocks.urzahil.cadence.data.download.EpisodeDownloadManager
import rocks.urzahil.cadence.data.gpodder.GPodderClient
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.data.repository.PodcastRepository
import rocks.urzahil.cadence.data.rss.RssFeedParser
import rocks.urzahil.cadence.playback.PlaybackController
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val database: CadenceDatabase = CadenceDatabase.create(application)
    val syncPreferences: SyncPreferences = SyncPreferences(application)
    private val downloadManager = EpisodeDownloadManager(
        // noBackupFilesDir: audio files must not count toward (and break) Auto Backup's 25 MB quota.
        downloadDir = File(application.noBackupFilesDir, "episodes"),
        okHttpClient = okHttpClient,
        episodeDao = database.episodeDao(),
        legacyDirs = listOf(File(application.filesDir, "episodes"))
    )
    val repository: PodcastRepository = PodcastRepository(
        context = application,
        database = database,
        okHttpClient = okHttpClient,
        rssFeedParser = RssFeedParser(),
        gPodderClient = GPodderClient(okHttpClient),
        downloadManager = downloadManager,
        syncPreferences = syncPreferences
    )
    val playbackController: PlaybackController = PlaybackController(
        context = application,
        repository = repository
    )
}

class CadenceApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
