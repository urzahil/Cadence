package rocks.urzahil.cadence.data.refresh

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import rocks.urzahil.cadence.CadenceApplication
import rocks.urzahil.cadence.data.gpodder.GPodderException
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Uploads the queued gPodder episode actions soon after one is queued (playback paused or
 * stopped, an episode finished, episodes marked played or unplayed), instead of leaving them
 * for the next sync.
 *
 * A WorkManager job rather than a coroutine, so the upload still happens when the app is
 * swiped away right after pausing, and waits for a connection when there is none. Anything it
 * can't upload stays queued for the next sync.
 */
class EpisodeActionUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = (applicationContext as CadenceApplication).container.repository
        return try {
            repository.uploadPendingEpisodeActions()
            Result.success()
        } catch (err: IOException) {
            when {
                // Wrong credentials won't fix themselves; the next sync reports them.
                err is GPodderException && err.isAuthError -> Result.failure()
                runAttemptCount + 1 >= MAX_ATTEMPTS -> Result.failure()
                else -> Result.retry()
            }
        }
    }

    companion object {
        private const val WORK_NAME = "gpodder_episode_action_upload"
        private const val MAX_ATTEMPTS = 5

        /**
         * Short, so a pause and an immediate resume, or several episodes marked one after the
         * other, go up in one request.
         */
        private const val DEBOUNCE_SECONDS = 5L

        /**
         * Queues an upload, replacing one that hasn't run yet. One already uploading is
         * cancelled too: whatever it hadn't deleted from the queue is sent again by the new run.
         */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<EpisodeActionUploadWorker>()
                .setInitialDelay(DEBOUNCE_SECONDS, TimeUnit.SECONDS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
