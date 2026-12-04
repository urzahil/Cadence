package com.cadence.podcast.data.rss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RssFeedParserTest {

    private val sampleFeed = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
          <channel>
            <title>Cadence Weekly</title>
            <link>https://cadence.example.com</link>
            <description><![CDATA[<p>A show about <b>great audio</b>.</p>]]></description>
            <itunes:author>Jane Doe</itunes:author>
            <itunes:image href="https://cadence.example.com/art.jpg" />
            <item>
              <guid>ep-001</guid>
              <title>Episode 1: Launch</title>
              <description>First episode notes.</description>
              <pubDate>Fri, 04 Dec 2026 12:00:00 +0000</pubDate>
              <itunes:duration>01:02:03</itunes:duration>
              <enclosure url="https://cdn.example.com/ep1.mp3" length="123456" type="audio/mpeg" />
            </item>
          </channel>
        </rss>
    """.trimIndent()

    @Test
    fun parsesPodcastAndEpisodeMetadata() {
        val parser = RssFeedParser()
        val parsed = parser.parse("https://cadence.example.com/feed.xml", sampleFeed.byteInputStream())

        assertEquals("Cadence Weekly", parsed.podcast.title)
        assertEquals("Jane Doe", parsed.podcast.author)
        assertEquals("https://cadence.example.com/art.jpg", parsed.podcast.artworkUrl)
        assertEquals("A show about great audio.", parsed.podcast.description)

        assertEquals(1, parsed.episodes.size)
        val ep = parsed.episodes.first()
        assertEquals("ep-001", ep.guid)
        assertEquals("Episode 1: Launch", ep.title)
        assertEquals("https://cdn.example.com/ep1.mp3", ep.audioUrl)
        assertEquals(3723_000L, ep.durationMs)
        assertTrue(ep.publishedAtEpochMs > 0L)
    }

    @Test
    fun parsesDurationFormats() {
        assertEquals(90_000L, RssFeedParser.parseDurationMs("90"))
        assertEquals(330_000L, RssFeedParser.parseDurationMs("5:30"))
        assertEquals(3661_000L, RssFeedParser.parseDurationMs("1:01:01"))
    }
}
