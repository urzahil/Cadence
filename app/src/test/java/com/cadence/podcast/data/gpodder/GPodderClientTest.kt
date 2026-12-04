package com.cadence.podcast.data.gpodder

import org.junit.Assert.assertEquals
import org.junit.Test

class GPodderClientTest {

    @Test
    fun normalizesCustomServerUrls() {
        assertEquals("https://gpodder.net", GPodderClient.normalizeBaseUrl("gpodder.net/"))
        assertEquals("https://pods.myserver.org", GPodderClient.normalizeBaseUrl("https://pods.myserver.org///"))
        assertEquals("http://192.168.1.10:8080", GPodderClient.normalizeBaseUrl("http://192.168.1.10:8080/"))
    }
}
