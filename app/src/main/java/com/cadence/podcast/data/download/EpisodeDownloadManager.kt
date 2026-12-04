package com.cadence.podcast.data.download

import android.content.Context
import com.cadence.podcast.data.local.DownloadState
import com.cadence.podcast.data.local.EpisodeDao
import com.cadence.podcast.data.local.EpisodeEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class EpisodeDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val episodeDao: EpisodeDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeDownloads = ConcurrentHashMap<String, Job>()

    private val episodesDir: File
        get() = File(context.filesDir, "episodes").apply { mkdirs() }

    fun downloadEpisode(episode: EpisodeEntity) {
        if (activeDownloads.containsKey(episode.guid)) return

        val job = scope.launch {
            val targetFile = fileForEpisode(episode)
            val tempFile = File(episodesDir, "${targetFile.name}.part")
            try {
                episodeDao.updateDownloadState(
                    guid = episode.guid,
                    state = DownloadState.DOWNLOADING,
                    progress = 0f,
                    localFilePath = null,
                    fileSizeBytes = 0L
                )

                val request = Request.Builder().url(episode.audioUrl).build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty download body")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L
                    var lastReportedProgress = -1f

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read

                                if (totalBytes > 0) {
                                    val progress = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    if (progress - lastReportedProgress >= 0.03f) {
                                        lastReportedProgress = progress
                                        episodeDao.updateDownloadState(
                                            guid = episode.guid,
                                            state = DownloadState.DOWNLOADING,
                                            progress = progress,
                                            localFilePath = null,
                                            fileSizeBytes = downloadedBytes
                                        )
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }

                    episodeDao.updateDownloadState(
                        guid = episode.guid,
                        state = DownloadState.DOWNLOADED,
                        progress = 1f,
                        localFilePath = targetFile.absolutePath,
                        fileSizeBytes = targetFile.length()
                    )
                }
            } catch (ce: CancellationException) {
                tempFile.delete()
                episodeDao.updateDownloadState(
                    guid = episode.guid,
                    state = DownloadState.NONE,
                    progress = 0f,
                    localFilePath = null,
                    fileSizeBytes = 0L
                )
                throw ce
            } catch (_: Throwable) {
                tempFile.delete()
                episodeDao.updateDownloadState(
                    guid = episode.guid,
                    state = DownloadState.FAILED,
                    progress = 0f,
                    localFilePath = null,
                    fileSizeBytes = 0L
                )
            } finally {
                activeDownloads.remove(episode.guid)
            }
        }
        activeDownloads[episode.guid] = job
    }

    fun cancelDownload(guid: String) {
        activeDownloads.remove(guid)?.cancel()
    }

    suspend fun deleteDownload(episode: EpisodeEntity) {
        cancelDownload(episode.guid)
        episode.localFilePath?.let { path ->
            runCatching { File(path).delete() }
        }
        episodeDao.updateDownloadState(
            guid = episode.guid,
            state = DownloadState.NONE,
            progress = 0f,
            localFilePath = null,
            fileSizeBytes = 0L
        )
    }

    suspend fun clearAllDownloads() {
        activeDownloads.values.forEach { it.cancel() }
        activeDownloads.clear()
        val downloaded = episodeDao.getDownloadedEpisodes()
        downloaded.forEach { episode ->
            episode.localFilePath?.let { runCatching { File(it).delete() } }
            episodeDao.updateDownloadState(
                guid = episode.guid,
                state = DownloadState.NONE,
                progress = 0f,
                localFilePath = null,
                fileSizeBytes = 0L
            )
        }
        episodesDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun fileForEpisode(episode: EpisodeEntity): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(episode.guid.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val ext = episode.audioUrl
            .substringBefore("?")
            .substringAfterLast(".", "mp3")
            .take(5)
            .filter { it.isLetterOrDigit() }
            .ifBlank { "mp3" }
        return File(episodesDir, "$digest.$ext")
    }
}
