package rocks.urzahil.cadence.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.cadenceDataStore: DataStore<Preferences> by preferencesDataStore(name = "cadence_prefs")

data class GPodderConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val deviceId: String = "",
    val lastSubscriptionSyncSec: Long = 0L,
    val lastEpisodeSyncSec: Long = 0L,
    val lastSyncCompletedEpochMs: Long = 0L
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank() && deviceId.isNotBlank()

    val usesCleartext: Boolean
        get() = serverUrl.trim().startsWith("http://", ignoreCase = true)

    companion object {
        private val DEVICE_ID_PATTERN = Regex("[A-Za-z0-9._-]+")

        /** A per-install device ID, so two phones don't show up as the same gPodder device. */
        fun generateDeviceId(): String = "cadence-" + UUID.randomUUID().toString().take(8)

        /** gPodder device IDs may only contain letters, digits, dots, dashes and underscores. */
        fun isValidDeviceId(deviceId: String): Boolean = DEVICE_ID_PATTERN.matches(deviceId)
    }
}

data class PlaybackPreferences(
    val playbackSpeed: Float = 1.0f,
    val skipBackwardSec: Int = 30,
    val skipForwardSec: Int = 10,
    val autoDownloadNewEpisodes: Boolean = false,
    val autoDownloadUnmeteredOnly: Boolean = true,
    val autoDeletePlayedDownloads: Boolean = false,
    val autoDeletePlayedHours: Int = 24,
    /** When an episode ends, start the one after it in Up Next. */
    val autoPlayNext: Boolean = true,
    /** Show the time left instead of the full length on the right of a progress bar. */
    val showRemainingTime: Boolean = false
)

/** The once-a-day background refresh of feeds and gPodder. */
data class DailyRefreshSettings(
    val enabled: Boolean = true,
    /** Local time of day, 24-hour clock. */
    val hour: Int = 7,
    val minute: Int = 0,
    /** Wait for an unmetered network (Wi-Fi, Ethernet) instead of any connection. */
    val unmeteredOnly: Boolean = false,
    /** Wait until the device is charging. */
    val chargingOnly: Boolean = false
)

/** How the subscribed podcasts are laid out on the Podcasts tab. */
enum class PodcastListLayout {
    /** Two columns of large artwork cards. */
    GRID,

    /** One row per show: small artwork on the left, title and author on the right. */
    LIST
}

class SyncPreferences(
    private val dataStore: DataStore<Preferences>,
    private val credentialCipher: CredentialCipher
) {
    constructor(context: Context) : this(context.cadenceDataStore, KeystoreCredentialCipher())

    private object Keys {
        val GPODDER_SERVER_URL = stringPreferencesKey("gpodder_server_url")
        val GPODDER_USERNAME = stringPreferencesKey("gpodder_username")
        val GPODDER_PASSWORD = stringPreferencesKey("gpodder_password")
        val GPODDER_DEVICE_ID = stringPreferencesKey("gpodder_device_id")
        val GPODDER_LAST_SUB_SYNC = longPreferencesKey("gpodder_last_sub_sync")
        val GPODDER_LAST_EP_SYNC = longPreferencesKey("gpodder_last_ep_sync")
        val GPODDER_LAST_SYNC_EPOCH = longPreferencesKey("gpodder_last_sync_epoch")
        val GPODDER_EARLY_UPLOADS = stringSetPreferencesKey("gpodder_early_uploaded_actions")
        val LAST_FEED_REFRESH_EPOCH = longPreferencesKey("last_feed_refresh_epoch")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val SKIP_BACKWARD_SEC = intPreferencesKey("skip_backward_sec")
        val SKIP_FORWARD_SEC = intPreferencesKey("skip_forward_sec")
        val AUTO_DOWNLOAD_NEW_EPISODES = booleanPreferencesKey("auto_download_new_episodes")
        val AUTO_DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("auto_download_wifi_only")
        val AUTO_DELETE_PLAYED_DOWNLOADS = booleanPreferencesKey("auto_delete_played_downloads")
        val AUTO_DELETE_PLAYED_HOURS = intPreferencesKey("auto_delete_played_hours")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val SHOW_REMAINING_TIME = booleanPreferencesKey("show_remaining_time")
        val PODCAST_LIST_LAYOUT = stringPreferencesKey("podcast_list_layout")
        val DAILY_REFRESH_ENABLED = booleanPreferencesKey("daily_refresh_enabled")
        val DAILY_REFRESH_HOUR = intPreferencesKey("daily_refresh_hour")
        val DAILY_REFRESH_MINUTE = intPreferencesKey("daily_refresh_minute")
        val DAILY_REFRESH_UNMETERED_ONLY = booleanPreferencesKey("daily_refresh_unmetered_only")
        val DAILY_REFRESH_CHARGING_ONLY = booleanPreferencesKey("daily_refresh_charging_only")
    }

    /** Last stored (encrypted) password and its plain text, so unrelated writes don't decrypt again. */
    @Volatile private var decryptedPassword: Pair<String, String>? = null

    private fun decryptPassword(stored: String?): String {
        if (stored.isNullOrEmpty()) return ""
        decryptedPassword?.let { (cipherText, plain) -> if (cipherText == stored) return plain }
        val plain = credentialCipher.decrypt(stored).orEmpty()
        decryptedPassword = stored to plain
        return plain
    }

    // Every DataStore write (speed, layout, refresh time...) re-emits here. Decrypting is
    // Keystore IPC, so it is cached per stored value and kept off the collector's (main) thread.
    val gPodderConfig: Flow<GPodderConfig> = dataStore.data.map { prefs ->
        GPodderConfig(
            serverUrl = prefs[Keys.GPODDER_SERVER_URL].orEmpty(),
            username = prefs[Keys.GPODDER_USERNAME].orEmpty(),
            password = decryptPassword(prefs[Keys.GPODDER_PASSWORD]),
            deviceId = prefs[Keys.GPODDER_DEVICE_ID].orEmpty(),
            lastSubscriptionSyncSec = prefs[Keys.GPODDER_LAST_SUB_SYNC] ?: 0L,
            lastEpisodeSyncSec = prefs[Keys.GPODDER_LAST_EP_SYNC] ?: 0L,
            lastSyncCompletedEpochMs = prefs[Keys.GPODDER_LAST_SYNC_EPOCH] ?: 0L
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    // distinctUntilChanged on each of these: DataStore re-emits the whole preference set on
    // every write, so without it changing the playback speed also woke every collector of the
    // layout, the refresh time and so on.
    val lastFeedRefreshEpochMs: Flow<Long> = dataStore.data.map { prefs ->
        prefs[Keys.LAST_FEED_REFRESH_EPOCH] ?: 0L
    }.distinctUntilChanged()

    val playbackPreferences: Flow<PlaybackPreferences> = dataStore.data.map { prefs ->
        PlaybackPreferences(
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            skipBackwardSec = prefs[Keys.SKIP_BACKWARD_SEC] ?: 30,
            skipForwardSec = prefs[Keys.SKIP_FORWARD_SEC] ?: 10,
            autoDownloadNewEpisodes = prefs[Keys.AUTO_DOWNLOAD_NEW_EPISODES] ?: false,
            autoDownloadUnmeteredOnly = prefs[Keys.AUTO_DOWNLOAD_WIFI_ONLY] ?: true,
            autoDeletePlayedDownloads = prefs[Keys.AUTO_DELETE_PLAYED_DOWNLOADS] ?: false,
            autoDeletePlayedHours = prefs[Keys.AUTO_DELETE_PLAYED_HOURS] ?: 24,
            autoPlayNext = prefs[Keys.AUTO_PLAY_NEXT] ?: true,
            showRemainingTime = prefs[Keys.SHOW_REMAINING_TIME] ?: false
        )
    }.distinctUntilChanged()

    val podcastListLayout: Flow<PodcastListLayout> = dataStore.data.map { prefs ->
        prefs[Keys.PODCAST_LIST_LAYOUT]
            ?.let { stored -> PodcastListLayout.entries.firstOrNull { it.name == stored } }
            ?: PodcastListLayout.GRID
    }.distinctUntilChanged()

    val dailyRefreshSettings: Flow<DailyRefreshSettings> = dataStore.data.map { prefs ->
        val defaults = DailyRefreshSettings()
        DailyRefreshSettings(
            enabled = prefs[Keys.DAILY_REFRESH_ENABLED] ?: defaults.enabled,
            hour = prefs[Keys.DAILY_REFRESH_HOUR] ?: defaults.hour,
            minute = prefs[Keys.DAILY_REFRESH_MINUTE] ?: defaults.minute,
            unmeteredOnly = prefs[Keys.DAILY_REFRESH_UNMETERED_ONLY] ?: defaults.unmeteredOnly,
            chargingOnly = prefs[Keys.DAILY_REFRESH_CHARGING_ONLY] ?: defaults.chargingOnly
        )
    }.distinctUntilChanged()

    suspend fun getDailyRefreshSettings(): DailyRefreshSettings = dailyRefreshSettings.first()

    suspend fun setDailyRefreshEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DAILY_REFRESH_ENABLED] = enabled }
    }

    suspend fun setDailyRefreshTime(hour: Int, minute: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.DAILY_REFRESH_HOUR] = hour.coerceIn(0, 23)
            prefs[Keys.DAILY_REFRESH_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setDailyRefreshUnmeteredOnly(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DAILY_REFRESH_UNMETERED_ONLY] = enabled }
    }

    suspend fun setDailyRefreshChargingOnly(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.DAILY_REFRESH_CHARGING_ONLY] = enabled }
    }

    suspend fun getGPodderConfig(): GPodderConfig = gPodderConfig.first()

    suspend fun getPlaybackPreferences(): PlaybackPreferences = playbackPreferences.first()

    /**
     * Saves credentials. When the server, account or device changes, the sync cursors are
     * reset so the next sync starts from scratch against the new account/device.
     */
    suspend fun saveGPodderCredentials(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String
    ) {
        val newServer = serverUrl.trim().trimEnd('/')
        val newUser = username.trim()
        val newDevice = deviceId.trim().ifBlank { GPodderConfig.generateDeviceId() }
        dataStore.edit { prefs ->
            val identityChanged = prefs[Keys.GPODDER_SERVER_URL] != newServer ||
                prefs[Keys.GPODDER_USERNAME] != newUser ||
                prefs[Keys.GPODDER_DEVICE_ID] != newDevice
            prefs[Keys.GPODDER_SERVER_URL] = newServer
            prefs[Keys.GPODDER_USERNAME] = newUser
            prefs[Keys.GPODDER_PASSWORD] = credentialCipher.encrypt(password)
            prefs[Keys.GPODDER_DEVICE_ID] = newDevice
            if (identityChanged) {
                prefs.remove(Keys.GPODDER_LAST_SUB_SYNC)
                prefs.remove(Keys.GPODDER_LAST_EP_SYNC)
                prefs.remove(Keys.GPODDER_LAST_SYNC_EPOCH)
                prefs.remove(Keys.GPODDER_EARLY_UPLOADS)
            }
        }
    }

    /**
     * @param clearEarlyUploads the episode cursor has moved past every action recorded with
     *   [addEarlyUploadedActions], so the server will not send them back any more.
     */
    suspend fun updateSyncTimestamps(
        subscriptionSyncSec: Long? = null,
        episodeSyncSec: Long? = null,
        completedEpochMs: Long = System.currentTimeMillis(),
        clearEarlyUploads: Boolean = false
    ) {
        dataStore.edit { prefs ->
            if (subscriptionSyncSec != null) prefs[Keys.GPODDER_LAST_SUB_SYNC] = subscriptionSyncSec
            if (episodeSyncSec != null) prefs[Keys.GPODDER_LAST_EP_SYNC] = episodeSyncSec
            prefs[Keys.GPODDER_LAST_SYNC_EPOCH] = completedEpochMs
            if (clearEarlyUploads) prefs.remove(Keys.GPODDER_EARLY_UPLOADS)
        }
    }

    /**
     * Episode actions this device uploaded outside a full sync, as [earlyUploadKey]s. Such an
     * upload can't move the episode cursor (actions from other devices may still be waiting
     * behind it), so the next sync fetches these actions back; they are recognised here and
     * not applied over whatever has happened locally since.
     */
    suspend fun getEarlyUploadedActions(): Set<String> =
        dataStore.data.first()[Keys.GPODDER_EARLY_UPLOADS].orEmpty()

    suspend fun addEarlyUploadedActions(keys: Collection<String>) {
        if (keys.isEmpty()) return
        dataStore.edit { prefs ->
            val all = prefs[Keys.GPODDER_EARLY_UPLOADS].orEmpty() + keys
            // Bounded, in case full syncs keep failing: the newest are the ones that matter.
            prefs[Keys.GPODDER_EARLY_UPLOADS] = if (all.size <= MAX_EARLY_UPLOADS) {
                all
            } else {
                all.sortedByDescending { it.substringBefore(' ').toLongOrNull() ?: 0L }
                    .take(MAX_EARLY_UPLOADS)
                    .toSet()
            }
        }
    }

    suspend fun clearGPodderCredentials() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.GPODDER_SERVER_URL)
            prefs.remove(Keys.GPODDER_USERNAME)
            prefs.remove(Keys.GPODDER_PASSWORD)
            prefs.remove(Keys.GPODDER_LAST_SUB_SYNC)
            prefs.remove(Keys.GPODDER_LAST_EP_SYNC)
            prefs.remove(Keys.GPODDER_LAST_SYNC_EPOCH)
            prefs.remove(Keys.GPODDER_EARLY_UPLOADS)
        }
        // After the write, not before: the plaintext must not outlive the disconnect in memory,
        // and clearing first would let a read racing the write re-cache it from the stored
        // ciphertext. Once that is gone, [decryptPassword] returns early and caches nothing.
        decryptedPassword = null
    }

    suspend fun updateLastFeedRefresh(epochMs: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_FEED_REFRESH_EPOCH] = epochMs
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        dataStore.edit { prefs ->
            prefs[Keys.PLAYBACK_SPEED] = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        }
    }

    suspend fun setSkipBackwardSec(seconds: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.SKIP_BACKWARD_SEC] = seconds.coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC)
        }
    }

    suspend fun setSkipForwardSec(seconds: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.SKIP_FORWARD_SEC] = seconds.coerceIn(MIN_SKIP_SEC, MAX_SKIP_SEC)
        }
    }

    suspend fun setAutoDownloadNewEpisodes(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_DOWNLOAD_NEW_EPISODES] = enabled
        }
    }

    suspend fun setAutoDownloadUnmeteredOnly(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_DOWNLOAD_WIFI_ONLY] = enabled
        }
    }

    suspend fun setAutoDeletePlayedDownloads(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_DELETE_PLAYED_DOWNLOADS] = enabled
        }
    }

    suspend fun setAutoDeletePlayedHours(hours: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_DELETE_PLAYED_HOURS] = hours.coerceIn(1, 720)
        }
    }

    suspend fun setAutoPlayNext(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.AUTO_PLAY_NEXT] = enabled
        }
    }

    suspend fun setShowRemainingTime(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.SHOW_REMAINING_TIME] = enabled
        }
    }

    suspend fun setPodcastListLayout(layout: PodcastListLayout) {
        dataStore.edit { prefs ->
            prefs[Keys.PODCAST_LIST_LAYOUT] = layout.name
        }
    }

    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3.0f
        const val MIN_SKIP_SEC = 5
        const val MAX_SKIP_SEC = 120
        private const val MAX_EARLY_UPLOADS = 1000

        /** Identifies one uploaded episode action: its timestamp (epoch seconds) and episode URL. */
        fun earlyUploadKey(timestampEpochSec: Long, episodeUrl: String): String = "$timestampEpochSec $episodeUrl"
    }
}
