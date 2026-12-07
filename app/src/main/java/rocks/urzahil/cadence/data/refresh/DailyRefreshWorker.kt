package rocks.urzahil.cadence.data.refresh

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import rocks.urzahil.cadence.CadenceApplication
import rocks.urzahil.cadence.data.repository.runCatchingCancellable
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** The daily background refresh: gPodder sync, feed refresh and any auto-downloads it starts. */
class DailyRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as CadenceApplication).container
        val settings = container.syncPreferences.getDailyRefreshSettings()
        if (!settings.enabled) return Result.success()

        // Queued first, so tomorrow's run exists even if this one is stopped part-way.
        container.dailyRefreshScheduler.scheduleNext(settings, currentRunId = id)

        try {
            // Errors are per feed / per gPodder step and already recorded; nothing to retry here.
            runCatchingCancellable { container.repository.refreshAll() }
            // Auto-downloads run outside this job; once it returns, the process may be killed.
            container.repository.awaitActiveDownloads()
        } catch (cancelled: CancellationException) {
            // WorkManager stopped the job: the background time ran out, or a constraint stopped
            // holding (left Wi-Fi with "unmetered only", unplugged with "charging only").
            // Downloads run on the download manager's own scope, so they would otherwise carry
            // on outside those constraints until the OS gets round to killing the process.
            withContext(NonCancellable) { container.repository.cancelActiveDownloads() }
            throw cancelled
        }
        return Result.success()
    }
}
