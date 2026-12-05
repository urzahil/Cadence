package rocks.urzahil.cadence.data.refresh

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import rocks.urzahil.cadence.data.preferences.DailyRefreshSettings
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Schedules the once-a-day background refresh.
 *
 * WorkManager can't repeat at a clock time, only at intervals that drift, so each run is a
 * one-off job delayed until the next chosen time; the running job queues the following one.
 * Android may run it later than asked (Doze, battery saver, the job's conditions), never earlier.
 */
class DailyRefreshScheduler(
    context: Context,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() }
) {
    private val appContext = context.applicationContext
    private val workManager: WorkManager get() = WorkManager.getInstance(appContext)

    /** At app start: queues a run if none is, leaving a queued or running one alone. */
    fun ensureScheduled(settings: DailyRefreshSettings) {
        if (!settings.enabled) cancel() else enqueue(settings, ExistingWorkPolicy.KEEP, Duration.ZERO)
    }

    /** After a settings change: replaces whatever is queued with a run at the new time and conditions. */
    fun reschedule(settings: DailyRefreshSettings) {
        if (!settings.enabled) cancel() else enqueue(settings, ExistingWorkPolicy.REPLACE, Duration.ZERO)
    }

    /**
     * Called by the running job to queue the next day's run, after itself. Skipped if one is
     * already queued: a job that was stopped part-way and is now running again queued it last time.
     */
    suspend fun scheduleNext(settings: DailyRefreshSettings, currentRunId: UUID) {
        if (!settings.enabled) return
        val alreadyQueued = workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME).first()
            .any { it.id != currentRunId && !it.state.isFinished }
        if (alreadyQueued) return
        // At least an hour ahead, so a run that starts a little before its time can't queue
        // another one for the same day.
        enqueue(settings, ExistingWorkPolicy.APPEND_OR_REPLACE, MIN_LEAD_FOR_NEXT_RUN)
    }

    private fun cancel() {
        workManager.cancelUniqueWork(WORK_NAME)
    }

    private fun enqueue(settings: DailyRefreshSettings, policy: ExistingWorkPolicy, minLead: Duration) {
        val delay = delayUntilNextRun(now(), settings.hour, settings.minute, minLead)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (settings.unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(settings.chargingOnly)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<DailyRefreshWorker>()
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, policy, request)
    }

    companion object {
        const val WORK_NAME = "daily_refresh"
        private val MIN_LEAD_FOR_NEXT_RUN: Duration = Duration.ofHours(1)

        /** Time from [now] to the first [hour]:[minute] (local) that is later than `now + minLead`. */
        fun delayUntilNextRun(
            now: ZonedDateTime,
            hour: Int,
            minute: Int,
            minLead: Duration = Duration.ZERO
        ): Duration {
            val earliest = now.plus(minLead)
            var next = earliest.with(LocalTime.of(hour, minute))
            // plusDays keeps the local time across daylight-saving changes.
            if (!next.isAfter(earliest)) next = next.plusDays(1)
            return Duration.between(now, next)
        }
    }
}
