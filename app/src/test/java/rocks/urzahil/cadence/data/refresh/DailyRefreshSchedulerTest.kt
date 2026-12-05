package rocks.urzahil.cadence.data.refresh

import org.junit.Assert.assertEquals
import org.junit.Test
import rocks.urzahil.cadence.data.refresh.DailyRefreshScheduler.Companion.delayUntilNextRun
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyRefreshSchedulerTest {

    private val rome = ZoneId.of("Europe/Rome")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, rome)

    @Test
    fun beforeTheTimeRunsTheSameDay() {
        assertEquals(Duration.ofMinutes(90), delayUntilNextRun(at(2026, 6, 1, 5, 30), 7, 0))
    }

    @Test
    fun atOrAfterTheTimeRunsTheNextDay() {
        assertEquals(Duration.ofHours(24), delayUntilNextRun(at(2026, 6, 1, 7, 0), 7, 0))
        assertEquals(Duration.ofHours(23), delayUntilNextRun(at(2026, 6, 1, 8, 0), 7, 0))
    }

    @Test
    fun minimumLeadSkipsARunDueSoon() {
        // A run that starts slightly early must not queue a second run for the same morning.
        val delay = delayUntilNextRun(at(2026, 6, 1, 6, 59), 7, 0, minLead = Duration.ofHours(1))
        assertEquals(Duration.ofHours(24).plusMinutes(1), delay)
    }

    @Test
    fun lateRunAfterMidnightStillRunsThatMorning() {
        val delay = delayUntilNextRun(at(2026, 6, 2, 1, 0), 7, 0, minLead = Duration.ofHours(1))
        assertEquals(Duration.ofHours(6), delay)
    }

    @Test
    fun keepsLocalTimeAcrossDaylightSavingChange() {
        // Clocks go forward on 29 March 2026 in Rome: 23 real hours from 07:00 to 07:00.
        assertEquals(Duration.ofHours(23), delayUntilNextRun(at(2026, 3, 28, 7, 0), 7, 0))
    }
}
