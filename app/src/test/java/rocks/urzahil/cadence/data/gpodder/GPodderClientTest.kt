package rocks.urzahil.cadence.data.gpodder

import rocks.urzahil.cadence.data.preferences.GPodderConfig
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Instant

class GPodderClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: GPodderClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        client = GPodderClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(user: String = "jane", basePath: String = "/") = GPodderConfig(
        serverUrl = server.url(basePath).toString(),
        username = user,
        password = "secret",
        deviceId = "phone-1"
    )

    @Test
    fun normalizesCustomServerUrls() {
        assertEquals("https://gpodder.net", GPodderClient.normalizeBaseUrl("gpodder.net/"))
        assertEquals("https://pods.myserver.org", GPodderClient.normalizeBaseUrl("https://pods.myserver.org///"))
        assertEquals("http://192.168.1.10:8080", GPodderClient.normalizeBaseUrl("http://192.168.1.10:8080/"))
    }

    @Test
    fun apiUrlKeepsBasePathAndEncodesSegments() {
        val cfg = GPodderConfig(serverUrl = "https://example.com/gpodder/", username = "a b@c", password = "p", deviceId = "d")
        val url = GPodderClient.apiUrl(cfg, "auth", cfg.username, "login.json")
        assertEquals("https://example.com/gpodder/api/2/auth/a%20b@c/login.json", url.toString())
    }

    @Test
    fun loginSendsBasicAuthToEncodedPath() = runBlocking {
        server.enqueue(MockResponse())
        client.login(config(user = "jane doe"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/2/auth/jane%20doe/login.json", request.requestUrl!!.encodedPath)
        assertTrue(request.getHeader("Authorization")!!.startsWith("Basic "))
    }

    @Test
    fun loginFailureReportsStatusAndAuthReason() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        try {
            client.login(config())
            fail("expected GPodderException")
        } catch (e: GPodderException) {
            assertEquals(401, e.statusCode)
            assertTrue(e.isAuthError)
            assertTrue(e.message!!.contains("Wrong username or password"))
        }
    }

    @Test
    fun redirectBetweenHttpAndHttpsIsNotFollowed() = runBlocking {
        val httpsTarget = "https://${server.hostName}:${server.port}/gpodder/api/2/auth/jane/login.json"
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", httpsTarget))
        try {
            client.login(config())
            fail("expected GPodderException")
        } catch (e: GPodderException) {
            assertNull(e.statusCode)
            assertTrue(e.message, e.message!!.contains("Set the server URL to https://${server.hostName}:${server.port}/gpodder "))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun parsesUpdateUrlsFromSubscriptionUpload() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"timestamp": 42, "update_urls": [["http://a/feed ", "http://a/feed"], ["http://b", "http://b"], ["http://c", ""]]}"""
            )
        )
        val response = client.uploadSubscriptionChanges(config(), add = listOf("http://a/feed "), remove = emptyList())
        assertEquals(42L, response.timestamp)
        assertEquals(mapOf("http://a/feed " to "http://a/feed"), response.urlRewrites())
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"add\""))
    }

    @Test
    fun episodeActionsRoundTripAndIgnoreUnknownFields() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"timestamp": 7, "actions": [{"podcast": "p", "episode": "e", "action": "play", "position": 10, "guid": "x", "unknown": true}]}"""
            )
        )
        val response = client.getEpisodeActions(config(), sinceSec = 5)
        assertEquals(7L, response.timestamp)
        assertEquals(10, response.actions.single().position)
        assertEquals("5", server.takeRequest().requestUrl!!.queryParameter("since"))
    }

    @Test
    fun newActionsAreSerialisedWithoutPositionFields() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"timestamp": 1}"""))
        client.uploadEpisodeActions(
            config(),
            listOf(EpisodeActionDto(podcast = "p", episode = "e", action = "new", timestamp = "2026-12-04T10:00:00"))
        )
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, !body.contains("position") && !body.contains("started") && !body.contains("total"))
    }

    @Test
    fun gPodderTimeUsesSpecFormatAndParsesLeniently() {
        val instant = Instant.parse("2026-12-04T10:15:30.789Z")
        assertEquals("2026-12-04T10:15:30", GPodderTime.format(instant))
        val expected = Instant.parse("2026-12-04T10:15:30Z")
        assertEquals(expected, GPodderTime.parse("2026-12-04T10:15:30"))
        assertEquals(expected, GPodderTime.parse("2026-12-04T10:15:30Z"))
        assertEquals(expected, GPodderTime.parse("2026-12-04T11:15:30+01:00"))
        assertEquals(Instant.parse("2026-12-04T10:15:30.5Z"), GPodderTime.parse("2026-12-04T10:15:30.5"))
        assertNull(GPodderTime.parse("yesterday"))
        assertNull(GPodderTime.parse(null))
    }
}
