package com.cadence.podcast

import android.app.Application
import com.cadence.podcast.data.download.EpisodeDownloadManager
import com.cadence.podcast.data.gpodder.GPodderClient
import com.cadence.podcast.data.local.CadenceDatabase
import com.cadence.podcast.data.preferences.SyncPreferences
import com.cadence.podcast.data.repository.PodcastRepository
import com.cadence.podcast.data.rss.RssFeedParser
import com.cadence.podcast.playback.PlaybackController
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val database: CadenceDatabase = CadenceDatabase.create(application)
    val syncPreferences: SyncPreferences = SyncPreferences(application)
    val rssFeedParser: RssFeedParser = RssFeedParser()
    val gPodderClient: GPodderClient = GPodderClient(okHttpClient)
    val downloadManager: EpisodeDownloadManager = EpisodeDownloadManager(
        context = application,
        okHttpClient = okHttpClient,
        episodeDao = database.episodeDao()
    )
    val repository: PodcastRepository = PodcastRepository(
        context = application,
        database = database,
        okHttpClient = okHttpClient,
        rssFeedParser = rssFeedParser,
        gPodderClient = gPodderClient,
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
