package rocks.urzahil.cadence.ui

import rocks.urzahil.cadence.data.repository.mapConcurrently
import rocks.urzahil.cadence.data.repository.runCatchingCancellable
import rocks.urzahil.cadence.ui.components.PLAYBACK_SPEEDS
import rocks.urzahil.cadence.ui.components.nextSpeed
import rocks.urzahil.cadence.ui.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class UtilTest {

    @Test
    fun nextSpeedCyclesThroughPresetsAndWraps() {
        assertEquals(1.2f, nextSpeed(1.0f))
        assertEquals(PLAYBACK_SPEEDS.first(), nextSpeed(2.0f))
        // A custom speed between presets goes to the next preset up.
        assertEquals(1.5f, nextSpeed(1.3f))
        assertEquals(PLAYBACK_SPEEDS.first(), nextSpeed(2.5f))
    }

    @Test
    fun formatSpeedDropsTrailingZeros() {
        assertEquals("1×", FormatUtils.formatSpeed(1.0f))
        assertEquals("1.5×", FormatUtils.formatSpeed(1.5f))
        assertEquals("1.75×", FormatUtils.formatSpeed(1.75f))
        assertEquals("0.8×", FormatUtils.formatSpeed(0.8f))
    }

    @Test
    fun mapConcurrentlyRespectsLimitAndKeepsOrder() = runTest {
        val running = AtomicInteger()
        val peak = AtomicInteger()
        val result = (1..20).toList().mapConcurrently(limit = 3) { n ->
            val now = running.incrementAndGet()
            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            delay(10)
            running.decrementAndGet()
            n * 2
        }
        assertEquals((1..20).map { it * 2 }, result)
        assertTrue("peak ${peak.get()}", peak.get() <= 3)
    }

    @Test
    fun runCatchingCancellableRethrowsCancellation() = runTest {
        assertTrue(runCatchingCancellable { error("boom") }.isFailure)
        try {
            runCatchingCancellable { throw CancellationException("stop") }
            fail("cancellation must propagate")
        } catch (_: CancellationException) {
        }
    }
}
