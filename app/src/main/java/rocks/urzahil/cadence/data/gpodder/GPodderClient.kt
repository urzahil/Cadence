package rocks.urzahil.cadence.data.gpodder

import rocks.urzahil.cadence.data.network.executeCancellable
import rocks.urzahil.cadence.data.preferences.GPodderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class GPodderException(message: String, val statusCode: Int? = null) : IOException(message) {
    val isAuthError: Boolean get() = statusCode == 401 || statusCode == 403
}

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
        // Never follow a redirect between https and http. A downgrade would send the session
        // cookie (and the request body) in the clear; an upgrade would drop the Authorization
        // header and fail with a confusing 401. Either way the user should fix the server URL.
        .followSslRedirects(false)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isEmpty()) return
                cookieStore.merge(url.host, cookies) { old, new ->
                    old.filterNot { o -> new.any { it.name == o.name } } + new
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val now = System.currentTimeMillis()
                return cookieStore[url.host].orEmpty().filter { it.expiresAt > now && it.matches(url) }
            }
        })
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Logs in only when there is no usable session cookie for the server yet. Every other
     * request carries HTTP Basic credentials of its own (see [authenticatedBuilder]), so the
     * login exists to pick up a session — repeating it on every sync achieved nothing and
     * risked the rate limits on shared servers such as gpodder.net.
     *
     * [clearSession] drops the cookie, so an auth failure makes the next sync log in again.
     */
    suspend fun ensureLogin(config: GPodderConfig) {
        if (hasSession(config)) return
        login(config)
    }

    private fun hasSession(config: GPodderConfig): Boolean {
        val host = normalizeBaseUrl(config.serverUrl).toHttpUrlOrNull()?.host ?: return false
        val now = System.currentTimeMillis()
        return cookieStore[host].orEmpty().any { it.expiresAt > now }
    }

    suspend fun login(config: GPodderConfig) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(config, "auth", config.username, "login.json"))
            .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
            .post("".toRequestBody(null))
            .build()

        client.newCall(request).executeCancellable { response ->
            response.rejectSchemeChangingRedirect()
            if (!response.isSuccessful) {
                val reason = if (response.code == 401 || response.code == 403) {
                    "Wrong username or password"
                } else {
                    "Check the server URL"
                }
                throw GPodderException("Authentication failed (HTTP ${response.code}). $reason.", response.code)
            }
        }
    }

    suspend fun registerDevice(config: GPodderConfig, caption: String = "Cadence Android") =
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(DeviceUpdateRequest(caption = caption, type = "mobile"))
                .toRequestBody(jsonMediaType)
            val request = authenticatedBuilder(apiUrl(config, "devices", config.username, "${config.deviceId}.json"), config)
                .post(body)
                .build()
            client.newCall(request).executeCancellable { response ->
                response.requireSuccess("Failed to register device")
            }
        }

    suspend fun getSubscriptionChanges(
        config: GPodderConfig,
        sinceSec: Long
    ): SubscriptionDeltaResponse = withContext(Dispatchers.IO) {
        val url = apiUrl(config, "subscriptions", config.username, "${config.deviceId}.json")
            .newBuilder().addQueryParameter("since", sinceSec.toString()).build()
        val request = authenticatedBuilder(url, config).get().build()
        client.newCall(request).executeCancellable { response ->
            response.requireSuccess("Subscription fetch failed")
            response.parseJson<SubscriptionDeltaResponse>("Subscription fetch failed")
        }
    }

    suspend fun uploadSubscriptionChanges(
        config: GPodderConfig,
        add: List<String>,
        remove: List<String>
    ): SubscriptionUploadResponse = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(SubscriptionUploadRequest(add = add, remove = remove))
        val request = authenticatedBuilder(apiUrl(config, "subscriptions", config.username, "${config.deviceId}.json"), config)
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).executeCancellable { response ->
            response.requireSuccess("Subscription upload failed")
            response.parseJson<SubscriptionUploadResponse>("Subscription upload failed")
        }
    }

    suspend fun getEpisodeActions(
        config: GPodderConfig,
        sinceSec: Long
    ): EpisodeActionsResponse = withContext(Dispatchers.IO) {
        val url = apiUrl(config, "episodes", "${config.username}.json")
            .newBuilder().addQueryParameter("since", sinceSec.toString()).build()
        val request = authenticatedBuilder(url, config).get().build()
        client.newCall(request).executeCancellable { response ->
            response.requireSuccess("Episode action fetch failed")
            response.parseJson<EpisodeActionsResponse>("Episode action fetch failed")
        }
    }

    suspend fun uploadEpisodeActions(
        config: GPodderConfig,
        actions: List<EpisodeActionDto>
    ): EpisodeActionsUploadResponse = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(actions)
        val request = authenticatedBuilder(apiUrl(config, "episodes", "${config.username}.json"), config)
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).executeCancellable { response ->
            response.requireSuccess("Episode action upload failed")
            response.parseJson<EpisodeActionsUploadResponse>("Episode action upload failed")
        }
    }

    fun clearSession() {
        cookieStore.clear()
    }

    /**
     * Reads a JSON body, turning a non-JSON `200 OK` into something the user can act on.
     * Captive portals and misconfigured reverse proxies answer with an HTML sign-in page, and
     * the raw parser message ("Unexpected JSON token at offset 0...") went straight into a
     * snackbar.
     */
    private inline fun <reified T> Response.parseJson(what: String): T {
        val text = body?.string().orEmpty()
        return try {
            json.decodeFromString<T>(text)
        } catch (err: SerializationException) {
            throw GPodderException(
                "$what: the server didn't answer with gPodder data. Check the server URL, " +
                    "and whether a network sign-in page is in the way."
            )
        }
    }

    private fun Response.requireSuccess(what: String) {
        rejectSchemeChangingRedirect()
        if (!isSuccessful) throw GPodderException("$what (HTTP $code).", code)
    }

    /**
     * Turns an unfollowed https <-> http redirect (see [client]) into an actionable error.
     * No status code is set, so callers show this message rather than a generic "HTTP 301".
     */
    private fun Response.rejectSchemeChangingRedirect() {
        if (!isRedirect) return
        val target = header("Location")?.let { request.url.resolve(it) } ?: return
        if (target.scheme == request.url.scheme) return
        if (!target.isHttps) {
            // Never suggest a downgrade: that is exactly what this guards against.
            throw GPodderException(
                "The server tried to redirect to an unencrypted http:// address. " +
                    "Cadence won't send your gPodder session over it."
            )
        }
        // Keep any base path the server lives under (everything before /api/2/).
        val basePath = target.encodedPath.substringBefore("/api/2/", missingDelimiterValue = "/")
        val base = target.newBuilder().encodedPath(basePath.ifEmpty { "/" }).query(null).build()
            .toString().trimEnd('/')
        throw GPodderException("The server moved to https. Set the server URL to $base in Settings.")
    }

    private fun authenticatedBuilder(url: HttpUrl, config: GPodderConfig): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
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

        /**
         * Builds `<server>/api/2/<segments...>`. Each segment is percent-encoded, so usernames
         * with spaces, `@` or other special characters are sent correctly. Base paths are kept.
         */
        fun apiUrl(config: GPodderConfig, vararg segments: String): HttpUrl {
            val base = normalizeBaseUrl(config.serverUrl).toHttpUrlOrNull()
                ?: throw GPodderException("Invalid server URL: ${config.serverUrl}")
            val builder = base.newBuilder().addPathSegment("api").addPathSegment("2")
            segments.forEach { builder.addPathSegment(it) }
            return builder.build()
        }
    }
}
