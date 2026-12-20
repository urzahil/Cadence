package rocks.urzahil.cadence

import android.app.Application
import rocks.urzahil.cadence.data.download.EpisodeDownloadManager
import rocks.urzahil.cadence.data.gpodder.GPodderClient
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.network.UserAgentInterceptor
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import rocks.urzahil.cadence.data.refresh.DailyRefreshScheduler
import rocks.urzahil.cadence.data.refresh.EpisodeActionUploadWorker
import rocks.urzahil.cadence.data.repository.PodcastRepository
import rocks.urzahil.cadence.data.rss.RssFeedParser
import rocks.urzahil.cadence.playback.PlaybackController
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    /** Shared by feeds, downloads, gPodder and artwork: one connection pool, one User-Agent. */
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(UserAgentInterceptor)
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
        syncPreferences = syncPreferences,
        onEpisodeActionsQueued = { EpisodeActionUploadWorker.enqueue(application) }
    )
    val dailyRefreshScheduler: DailyRefreshScheduler = DailyRefreshScheduler(application)
    /** For app-wide work that must outlive any screen. */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val playbackController: PlaybackController = PlaybackController(
        context = application,
        repository = repository
    )
}

class CadenceApplication : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Re-queues the daily refresh if nothing is queued (first launch, or the chain was lost).
        container.applicationScope.launch {
            val settings = container.syncPreferences.getDailyRefreshSettings()
            container.dailyRefreshScheduler.ensureScheduled(settings)
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttpClient })) }
            .build()
}
