package rocks.urzahil.cadence.data.preferences

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import rocks.urzahil.cadence.testutil.testSyncPreferences

class SyncPreferencesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun syncCursorsResetOnlyWhenIdentityChanges() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        prefs.saveGPodderCredentials("https://gpodder.net/", "jane", "pw", "phone-1")
        prefs.updateSyncTimestamps(subscriptionSyncSec = 100, episodeSyncSec = 200)

        // Same identity, new password: cursors kept.
        prefs.saveGPodderCredentials("https://gpodder.net", "jane", "new-pw", "phone-1")
        prefs.getGPodderConfig().let {
            assertEquals(100L, it.lastSubscriptionSyncSec)
            assertEquals(200L, it.lastEpisodeSyncSec)
            assertEquals("new-pw", it.password)
        }

        // Different account: start from scratch.
        prefs.saveGPodderCredentials("https://gpodder.net", "john", "pw", "phone-1")
        prefs.getGPodderConfig().let {
            assertEquals(0L, it.lastSubscriptionSyncSec)
            assertEquals(0L, it.lastEpisodeSyncSec)
        }
    }

    @Test
    fun podcastListLayoutDefaultsToGridAndPersists() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        assertEquals(PodcastListLayout.GRID, prefs.podcastListLayout.first())

        prefs.setPodcastListLayout(PodcastListLayout.LIST)
        assertEquals(PodcastListLayout.LIST, prefs.podcastListLayout.first())
    }

    @Test
    fun showRemainingTimeDefaultsToFullLengthAndPersists() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        assertFalse(prefs.getPlaybackPreferences().showRemainingTime)

        prefs.setShowRemainingTime(true)
        assertTrue(prefs.getPlaybackPreferences().showRemainingTime)

        prefs.setShowRemainingTime(false)
        assertFalse(prefs.getPlaybackPreferences().showRemainingTime)
    }

    @Test
    fun dailyRefreshDefaultsToSevenAmWithoutConditionsAndPersists() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        assertEquals(DailyRefreshSettings(true, 7, 0, unmeteredOnly = false, chargingOnly = false), prefs.getDailyRefreshSettings())

        prefs.setDailyRefreshTime(hour = 25, minute = 30)
        prefs.setDailyRefreshUnmeteredOnly(true)
        prefs.setDailyRefreshChargingOnly(true)
        prefs.setDailyRefreshEnabled(false)
        assertEquals(DailyRefreshSettings(false, 23, 30, unmeteredOnly = true, chargingOnly = true), prefs.getDailyRefreshSettings())
    }

    @Test
    fun blankDeviceIdIsReplacedWithAGeneratedOne() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        prefs.saveGPodderCredentials("https://gpodder.net", "jane", "pw", "  ")
        val config = prefs.getGPodderConfig()
        assertTrue(config.deviceId.startsWith("cadence-"))
        assertTrue(GPodderConfig.isValidDeviceId(config.deviceId))
        assertTrue(config.isConfigured)
    }

    @Test
    fun clearingCredentialsUnconfiguresSync() = runBlocking {
        val prefs = testSyncPreferences(tmp.newFolder())
        prefs.saveGPodderCredentials("https://gpodder.net", "jane", "pw", "phone-1")
        prefs.clearGPodderCredentials()
        assertFalse(prefs.getGPodderConfig().isConfigured)
    }

    @Test
    fun deviceIdValidationAndCleartextDetection() {
        assertTrue(GPodderConfig.isValidDeviceId("my-phone_2.0"))
        assertFalse(GPodderConfig.isValidDeviceId("my phone"))
        assertFalse(GPodderConfig.isValidDeviceId("phone/1"))
        assertTrue(GPodderConfig(serverUrl = "http://192.168.1.2").usesCleartext)
        assertFalse(GPodderConfig(serverUrl = "https://gpodder.net").usesCleartext)
    }
}
