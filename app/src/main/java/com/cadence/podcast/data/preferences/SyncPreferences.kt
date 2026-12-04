package com.cadence.podcast.data.preferences

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cadenceDataStore: DataStore<Preferences> by preferencesDataStore(name = "cadence_prefs")

data class GPodderConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val deviceId: String = defaultDeviceId(),
    val lastSubscriptionSyncSec: Long = 0L,
    val lastEpisodeSyncSec: Long = 0L,
    val lastSyncCompletedEpochMs: Long = 0L
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    companion object {
        fun defaultDeviceId(): String {
            val sanitizedModel = (Build.MODEL ?: "android")
                .lowercase()
                .replace(Regex("[^a-z0-9-]"), "-")
                .trim('-')
                .ifBlank { "android" }
            return "cadence-$sanitizedModel"
        }
    }
}

data class PlaybackPreferences(
    val defaultSpeed: Float = 1.0f,
    val skipBackwardSec: Int = 15,
    val skipForwardSec: Int = 30
)

class SyncPreferences(private val context: Context) {

    private object Keys {
        val GPODDER_SERVER_URL = stringPreferencesKey("gpodder_server_url")
        val GPODDER_USERNAME = stringPreferencesKey("gpodder_username")
        val GPODDER_PASSWORD = stringPreferencesKey("gpodder_password")
        val GPODDER_DEVICE_ID = stringPreferencesKey("gpodder_device_id")
        val GPODDER_LAST_SUB_SYNC = longPreferencesKey("gpodder_last_sub_sync")
        val GPODDER_LAST_EP_SYNC = longPreferencesKey("gpodder_last_ep_sync")
        val GPODDER_LAST_SYNC_EPOCH = longPreferencesKey("gpodder_last_sync_epoch")
        val LAST_FEED_REFRESH_EPOCH = longPreferencesKey("last_feed_refresh_epoch")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val SKIP_BACKWARD_SEC = intPreferencesKey("skip_backward_sec")
        val SKIP_FORWARD_SEC = intPreferencesKey("skip_forward_sec")
    }

    val gPodderConfig: Flow<GPodderConfig> = context.cadenceDataStore.data.map { prefs ->
        GPodderConfig(
            serverUrl = prefs[Keys.GPODDER_SERVER_URL].orEmpty(),
            username = prefs[Keys.GPODDER_USERNAME].orEmpty(),
            password = prefs[Keys.GPODDER_PASSWORD].orEmpty(),
            deviceId = prefs[Keys.GPODDER_DEVICE_ID].orEmpty().ifBlank { GPodderConfig.defaultDeviceId() },
            lastSubscriptionSyncSec = prefs[Keys.GPODDER_LAST_SUB_SYNC] ?: 0L,
            lastEpisodeSyncSec = prefs[Keys.GPODDER_LAST_EP_SYNC] ?: 0L,
            lastSyncCompletedEpochMs = prefs[Keys.GPODDER_LAST_SYNC_EPOCH] ?: 0L
        )
    }

    val lastFeedRefreshEpochMs: Flow<Long> = context.cadenceDataStore.data.map { prefs ->
        prefs[Keys.LAST_FEED_REFRESH_EPOCH] ?: 0L
    }

    val playbackPreferences: Flow<PlaybackPreferences> = context.cadenceDataStore.data.map { prefs ->
        PlaybackPreferences(
            defaultSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            skipBackwardSec = prefs[Keys.SKIP_BACKWARD_SEC] ?: 15,
            skipForwardSec = prefs[Keys.SKIP_FORWARD_SEC] ?: 30
        )
    }

    suspend fun getGPodderConfig(): GPodderConfig = gPodderConfig.first()

    suspend fun saveGPodderCredentials(
        serverUrl: String,
        username: String,
        password: String,
        deviceId: String
    ) {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.GPODDER_SERVER_URL] = serverUrl.trim().trimEnd('/')
            prefs[Keys.GPODDER_USERNAME] = username.trim()
            prefs[Keys.GPODDER_PASSWORD] = password
            prefs[Keys.GPODDER_DEVICE_ID] = deviceId.trim().ifBlank { GPodderConfig.defaultDeviceId() }
        }
    }

    suspend fun updateSyncTimestamps(
        subscriptionSyncSec: Long? = null,
        episodeSyncSec: Long? = null,
        completedEpochMs: Long = System.currentTimeMillis()
    ) {
        context.cadenceDataStore.edit { prefs ->
            if (subscriptionSyncSec != null) prefs[Keys.GPODDER_LAST_SUB_SYNC] = subscriptionSyncSec
            if (episodeSyncSec != null) prefs[Keys.GPODDER_LAST_EP_SYNC] = episodeSyncSec
            prefs[Keys.GPODDER_LAST_SYNC_EPOCH] = completedEpochMs
        }
    }

    suspend fun clearGPodderCredentials() {
        context.cadenceDataStore.edit { prefs ->
            prefs.remove(Keys.GPODDER_SERVER_URL)
            prefs.remove(Keys.GPODDER_USERNAME)
            prefs.remove(Keys.GPODDER_PASSWORD)
            prefs.remove(Keys.GPODDER_LAST_SUB_SYNC)
            prefs.remove(Keys.GPODDER_LAST_EP_SYNC)
            prefs.remove(Keys.GPODDER_LAST_SYNC_EPOCH)
        }
    }

    suspend fun updateLastFeedRefresh(epochMs: Long = System.currentTimeMillis()) {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.LAST_FEED_REFRESH_EPOCH] = epochMs
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.cadenceDataStore.edit { prefs ->
            prefs[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f)
        }
    }
}
