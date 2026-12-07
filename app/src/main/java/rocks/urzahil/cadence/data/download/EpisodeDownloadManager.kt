package rocks.urzahil.cadence.data.download

import android.media.MediaMetadataRetriever
import rocks.urzahil.cadence.data.local.DownloadState
import rocks.urzahil.cadence.data.local.EpisodeDao
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.network.executeCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads episodes into [downloadDir] (an app-private, non-backed-up directory).
 * Downloads run only while the app process is alive; interrupted downloads are reset by
 * [reconcile] on the next start.
 */
class EpisodeDownloadManager(
    private val downloadDir: File,
    private val okHttpClient: OkHttpClient,
    private val episodeDao: EpisodeDao,
    /** Directories used by older versions; still scanned so old downloads keep working and get cleaned. */
    private val legacyDirs: List<File> = emptyList(),
    maxConcurrentDownloads: Int = 3,
    /** Free space left on the volume holding a directory; replaceable in tests. */
    private val availableBytes: (File) -> Long = { it.usableSpace },
    /** Space a download must leave free, so it can't fill the device. */
    private val reservedBytes: Long = DEFAULT_RESERVED_BYTES,
    /** Length of a downloaded audio file in ms, 0 when unknown; replaceable in tests. */
    private val readDurationMs: (File) -> Long = { readAudioDurationMs(it) }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeDownloads = ConcurrentHashMap<String, Job>()
    private val downloadPermits = Semaphore(maxConcurrentDownloads)

    /** Serialises [reconcile] against a download's final move; see both. */
    private val reconcileMutex = Mutex()

    private val _storageFailures = MutableSharedFlow<EpisodeEntity>(extraBufferCapacity = 16)

    /** Episodes whose download failed because the device is (or would be) out of storage. */
    val storageFailures: SharedFlow<EpisodeEntity> = _storageFailures.asSharedFlow()

    private fun episodesDir(): File = downloadDir.apply { mkdirs() }

    fun isDownloading(guid: String): Boolean = activeDownloads.containsKey(guid)

    /** Suspends until no download is running, including ones started while waiting. */
    suspend fun awaitActiveDownloads() {
        while (true) {
            val jobs = activeDownloads.values.toList()
            if (jobs.isEmpty()) return
            jobs.joinAll()
        }
    }

    fun downloadEpisode(episode: EpisodeEntity) {
        // Registered before it starts, atomically, so a fast-finishing job can't leave a stale
        // entry behind and two quick taps can't start two downloads.
        val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(episode) }
        if (activeDownloads.putIfAbsent(episode.guid, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { activeDownloads.remove(episode.guid, job) }
        job.start()
    }

    private suspend fun runDownload(episode: EpisodeEntity) {
        val targetFile = fileForEpisode(episode)
        val tempFile = File(episodesDir(), "${targetFile.name}.part")
        var movedToTarget = false
        try {
            episodeDao.updateDownloadState(episode.guid, DownloadState.DOWNLOADING, 0f, null, 0L)
            downloadPermits.withPermit {
                val call = okHttpClient.newCall(Request.Builder().url(episode.audioUrl).build())
                // Aborts the blocking socket read as soon as the coroutine is cancelled.
                call.executeCancellable { response ->
                    if (!response.isSuccessful) throw IllegalStateException("Download HTTP ${response.code}")
                    val body = response.body ?: throw IllegalStateException("Empty download body")
                    val totalBytes = body.contentLength()
                    // Known size: refuse up front rather than fill the disk and fail half-way.
                    if (totalBytes > 0) requireFreeSpace(totalBytes)
                    var downloadedBytes = 0L
                    var nextSpaceCheckAt = SPACE_CHECK_INTERVAL_BYTES
                    var lastReportedProgress = -1f
                    var nextUnknownSizeReportAt = UNKNOWN_SIZE_REPORT_INTERVAL_BYTES

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                // Size unknown or wrong: keep checking while writing.
                                if (downloadedBytes >= nextSpaceCheckAt) {
                                    requireFreeSpace(0L)
                                    nextSpaceCheckAt = downloadedBytes + SPACE_CHECK_INTERVAL_BYTES
                                }
                                if (totalBytes > 0) {
                                    val progress = (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                                    if (progress - lastReportedProgress >= 0.03f) {
                                        lastReportedProgress = progress
                                        episodeDao.updateDownloadState(
                                            episode.guid, DownloadState.DOWNLOADING, progress, null, downloadedBytes
                                        )
                                    }
                                } else if (downloadedBytes >= nextUnknownSizeReportAt) {
                                    // Size unknown (chunked responses, common with dynamic ad
                                    // insertion): report bytes so far, with an indeterminate progress.
                                    nextUnknownSizeReportAt = downloadedBytes + UNKNOWN_SIZE_REPORT_INTERVAL_BYTES
                                    episodeDao.updateDownloadState(
                                        episode.guid, DownloadState.DOWNLOADING,
                                        INDETERMINATE_PROGRESS, null, downloadedBytes
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            // Taken for the move and the row that points at it, so [reconcile] can never run
            // between the two and delete the finished file as an orphan. Held only for these
            // local steps, never for the transfer above.
            reconcileMutex.withLock {
                if (targetFile.exists()) targetFile.delete()
                movedToTarget = true
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                // Feeds without <itunes:duration> leave the length unknown until the episode is
                // played; the file now on disk tells it right away (a local read, a few ms).
                if (episode.durationMs <= 0L) {
                    val measuredMs = runCatching { readDurationMs(targetFile) }.getOrDefault(0L)
                    if (measuredMs > 0L) episodeDao.setDurationIfUnknown(episode.guid, measuredMs)
                }
                currentCoroutineContext().ensureActive()
                episodeDao.updateDownloadState(
                    episode.guid, DownloadState.DOWNLOADED, 1f, targetFile.absolutePath, targetFile.length()
                )
            }
        } catch (err: Throwable) {
            val cancelled = !currentCoroutineContext().job.isActive
            if (!cancelled && err is InsufficientStorageException) _storageFailures.tryEmit(episode)
            // Cleanup must run even though the coroutine may already be cancelled.
            withContext(NonCancellable) {
                tempFile.delete()
                // Cancelled (or failed) after the move: the row doesn't point at the file, so
                // don't leave it behind until the next launch's reconcile().
                if (movedToTarget) targetFile.delete()
                episodeDao.updateDownloadState(
                    episode.guid,
                    if (cancelled) DownloadState.NONE else DownloadState.FAILED,
                    0f,
                    null,
                    0L
                )
            }
            // Deliberately not rethrown: a cancelled call surfaces as an IOException, and
            // rethrowing it from this supervisor scope would reach the uncaught-exception handler.
        }
    }

    /** Cancels a running download. Its state is reset to NONE by the download's own cleanup. */
    fun cancelDownload(guid: String) {
        activeDownloads[guid]?.cancel()
    }

    suspend fun deleteDownload(episode: EpisodeEntity) {
        activeDownloads[episode.guid]?.cancelAndJoinSafely()
        episode.localFilePath?.let { path -> runCatching { File(path).delete() } }
        episodeDao.updateDownloadState(episode.guid, DownloadState.NONE, 0f, null, 0L)
    }

    suspend fun clearAllDownloads() {
        activeDownloads.values.toList().forEach { it.cancelAndJoinSafely() }
        episodeDao.getDownloadedEpisodes().forEach { episode ->
            episode.localFilePath?.let { runCatching { File(it).delete() } }
            episodeDao.updateDownloadState(episode.guid, DownloadState.NONE, 0f, null, 0L)
        }
        episodeDao.resetInterruptedDownloads()
        allDirs().forEach { dir -> dir.listFiles()?.forEach { runCatching { it.delete() } } }
    }

    /**
     * Run once at startup: resets downloads interrupted by process death, drops DOWNLOADED
     * rows whose file is gone (e.g. after a backup restore) and deletes orphaned files.
     */
    suspend fun reconcile() = reconcileMutex.withLock {
        if (activeDownloads.isEmpty()) episodeDao.resetInterruptedDownloads()
        val referenced = mutableSetOf<String>()
        episodeDao.getDownloadedEpisodes().forEach { episode ->
            val path = episode.localFilePath
            if (path == null || !File(path).exists()) {
                episodeDao.updateDownloadState(episode.guid, DownloadState.NONE, 0f, null, 0L)
            } else {
                referenced += File(path).absolutePath
            }
        }
        // A download started while this ran holds no row yet, so its file would look orphaned.
        // The lock keeps one from completing mid-scan; this covers one still in flight.
        if (activeDownloads.isNotEmpty()) return@withLock
        allDirs().forEach { dir ->
            dir.listFiles()?.forEach { file ->
                if (file.absolutePath !in referenced) runCatching { file.delete() }
            }
        }
    }

    /**
     * Cancels every running download and waits for them to unwind; each resets its own state to
     * [DownloadState.NONE]. Used when the job that started them is stopped — downloads run on
     * this class's own scope, so they outlive their caller unless cancelled here.
     */
    suspend fun cancelActiveDownloads() {
        activeDownloads.values.toList().forEach { it.cancelAndJoinSafely() }
    }

    /** Throws when writing [additionalBytes] more would leave less than [reservedBytes] free. */
    private fun requireFreeSpace(additionalBytes: Long) {
        val free = availableBytes(episodesDir())
        if (free - additionalBytes < reservedBytes) {
            throw InsufficientStorageException(needed = additionalBytes + reservedBytes, available = free)
        }
    }

    private fun allDirs(): List<File> = listOf(episodesDir()) + legacyDirs.filter { it.exists() }

    private suspend fun Job.cancelAndJoinSafely() {
        cancel()
        withContext(NonCancellable) { join() }
    }

    private fun fileForEpisode(episode: EpisodeEntity): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(episode.guid.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(episodesDir(), "$digest.${fileExtensionFor(episode.audioUrl)}")
    }

    companion object {
        /** 200 MB: enough headroom for the system and other apps. */
        const val DEFAULT_RESERVED_BYTES = 200L * 1024 * 1024

        private const val SPACE_CHECK_INTERVAL_BYTES = 8L * 1024 * 1024

        /** How often bytes-so-far are reported when the server doesn't send a size. */
        private const val UNKNOWN_SIZE_REPORT_INTERVAL_BYTES = 1L * 1024 * 1024

        /** Stored as the download progress while the total size is unknown. */
        const val INDETERMINATE_PROGRESS = -1f

        /** Reads the length stored in an audio file's metadata; 0 when it has none. */
        fun readAudioDurationMs(file: File): Long {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                runCatching { retriever.release() }
            }
        }

        /** File extension taken from the last path segment of [audioUrl]; `mp3` when there is none. */
        fun fileExtensionFor(audioUrl: String): String {
            val lastSegment = audioUrl.toHttpUrlOrNull()?.pathSegments?.lastOrNull()
                ?: audioUrl.substringBefore('?').substringBefore('#').substringAfterLast('/')
            val ext = lastSegment.substringAfterLast('.', missingDelimiterValue = "")
                .lowercase(Locale.US)
                .filter { it.isLetterOrDigit() }
            return if (ext.isNotEmpty() && ext.length <= 5) ext else "mp3"
        }
    }
}

class InsufficientStorageException(val needed: Long, val available: Long) :
    IOException("Not enough storage: need $needed bytes, $available available")
