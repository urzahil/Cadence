package com.cadence.podcast.data.gpodder

import com.cadence.podcast.data.preferences.GPodderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class GPodderException(message: String, val statusCode: Int? = null) : IOException(message)

/**
 * Standard gPodder API v2 client supporting any custom gPodder server URL
 * (e.g. gpodder.net, oPodSync, g2p, or self-hosted gPodder API v2 servers)
 * with HTTP Basic authentication + session cookies.
 */
class GPodderClient(baseClient: OkHttpClient) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    private val cookieStore = ConcurrentHashMap<String, List<Cookie>>()

    private val client: OkHttpClient = baseClient.newBuilder()
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isNotEmpty()) {
                    cookieStore[url.host] = cookies
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                return cookieStore[url.host].orEmpty()
            }
        })
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun login(config: GPodderConfig) = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.serverUrl)
        val url = "$baseUrl/api/2/auth/${config.username}/login.json"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(config.username, config.password))
            .post("".toRequestBody(null))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw GPodderException(
                    "Authentication failed (HTTP ${response.code}). Check server URL, username, and password.",
                    response.code
                )
            }
        }
    }

    suspend fun registerDevice(config: GPodderConfig, caption: String = "Cadence Android") =
        withContext(Dispatchers.IO) {
            val baseUrl = normalizeBaseUrl(config.serverUrl)
            val url = "$baseUrl/api/2/devices/${config.username}/${config.deviceId}.json"
            val body = json.encodeToString(DeviceUpdateRequest(caption = caption, type = "mobile"))
                .toRequestBody(jsonMediaType)
            val request = authenticatedBuilder(url, config).post(body).build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw GPodderException(
                        "Failed to register device (HTTP ${response.code}).",
                        response.code
                    )
                }
            }
        }

    suspend fun getSubscriptionChanges(
        config: GPodderConfig,
        sinceSec: Long
    ): SubscriptionDeltaResponse = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.serverUrl)
        val url = "$baseUrl/api/2/subscriptions/${config.username}/${config.deviceId}.json?since=$sinceSec"
        val request = authenticatedBuilder(url, config).get().build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GPodderException("Subscription fetch failed (HTTP ${response.code}).", response.code)
            }
            json.decodeFromString<SubscriptionDeltaResponse>(raw)
        }
    }

    suspend fun uploadSubscriptionChanges(
        config: GPodderConfig,
        add: List<String>,
        remove: List<String>
    ): SubscriptionUploadResponse = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.serverUrl)
        val url = "$baseUrl/api/2/subscriptions/${config.username}/${config.deviceId}.json"
        val payload = json.encodeToString(SubscriptionUploadRequest(add = add, remove = remove))
        val request = authenticatedBuilder(url, config)
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GPodderException("Subscription upload failed (HTTP ${response.code}).", response.code)
            }
            json.decodeFromString<SubscriptionUploadResponse>(raw)
        }
    }

    suspend fun getEpisodeActions(
        config: GPodderConfig,
        sinceSec: Long
    ): EpisodeActionsResponse = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.serverUrl)
        val url = "$baseUrl/api/2/episodes/${config.username}.json?since=$sinceSec"
        val request = authenticatedBuilder(url, config).get().build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GPodderException("Episode action fetch failed (HTTP ${response.code}).", response.code)
            }
            json.decodeFromString<EpisodeActionsResponse>(raw)
        }
    }

    suspend fun uploadEpisodeActions(
        config: GPodderConfig,
        actions: List<EpisodeActionDto>
    ): EpisodeActionsUploadResponse = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(config.serverUrl)
        val url = "$baseUrl/api/2/episodes/${config.username}.json"
        val payload = json.encodeToString(actions)
        val request = authenticatedBuilder(url, config)
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GPodderException("Episode action upload failed (HTTP ${response.code}).", response.code)
            }
            json.decodeFromString<EpisodeActionsUploadResponse>(raw)
        }
    }

    fun clearSession() {
        cookieStore.clear()
    }

    private fun authenticatedBuilder(url: String, config: GPodderConfig): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(config.username, config.password))
            .header("Accept", "application/json")
    }

    companion object {
        fun normalizeBaseUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            return when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                else -> "https://$trimmed"
            }
        }
    }
}
