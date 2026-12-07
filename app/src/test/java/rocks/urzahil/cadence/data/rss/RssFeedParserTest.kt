package rocks.urzahil.cadence.data.rss

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        assertEquals("https://cadence.example.com/feed.xml::ep-001", ep.guid)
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
        assertEquals(90_500L, RssFeedParser.parseDurationMs("90.5"))
        assertEquals(0L, RssFeedParser.parseDurationMs("about an hour"))
        assertEquals(0L, RssFeedParser.parseDurationMs(""))
    }

    @Test
    fun parsesDateFormats() {
        assertEquals(0L, RssFeedParser.parseDate(""))
        val rfc = RssFeedParser.parseDate("Fri, 04 Dec 2026 12:00:00 +0000")
        assertEquals(rfc, RssFeedParser.parseDate("2026-12-04T12:00:00Z"))
        assertEquals(rfc, RssFeedParser.parseDate("2026-12-04T13:00:00+01:00"))
    }

    // Regression: these parsed to 0 (1970), which filtered the episode out of Up Next.
    @Test
    fun parsesDatesWithoutAnOffsetAsUtc() {
        val midday = RssFeedParser.parseDate("Fri, 04 Dec 2026 12:00:00 +0000")
        assertEquals(midday, RssFeedParser.parseDate("2026-12-04T12:00:00"))

        val midnight = RssFeedParser.parseDate("Fri, 04 Dec 2026 00:00:00 +0000")
        assertEquals(midnight, RssFeedParser.parseDate("2026-12-04"))
    }

    @Test
    fun sameGuidInDifferentFeedsGivesDifferentKeys() {
        val parser = RssFeedParser()
        val a = parser.parse("https://a.example.com/feed", sampleFeed.byteInputStream()).episodes.single()
        val b = parser.parse("https://b.example.com/feed", sampleFeed.byteInputStream()).episodes.single()
        assertNotEquals(a.guid, b.guid)
    }

    @Test
    fun itemWithoutGuidFallsBackToAudioUrl() {
        val feed = """
            <rss version="2.0"><channel><title>T</title>
              <item><title>No guid</title><enclosure url="https://cdn.example.com/x.mp3" type="audio/mpeg"/></item>
            </channel></rss>
        """.trimIndent()
        val ep = RssFeedParser().parse("https://f.example.com/rss", feed.byteInputStream()).episodes.single()
        assertEquals("https://f.example.com/rss::https://cdn.example.com/x.mp3", ep.guid)
    }

    @Test
    fun namespacedTitleDoesNotOverrideItemTitleAndEmptyElementsAreSafe() {
        val feed = """
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Show</title>
                <description/>
                <image><url>https://example.com/rss-art.png</url><title>Ignored image title</title></image>
                <item>
                  <title>Real title</title>
                  <itunes:title>Short</itunes:title>
                  <guid>g1</guid>
                  <description></description>
                  <content:encoded><![CDATA[<p>Rich &amp; long notes</p>]]></content:encoded>
                  <enclosure url="https://cdn.example.com/a.mp3" type="audio/mpeg"/>
                </item>
                <item>
                  <itunes:title>Only itunes title</itunes:title>
                  <guid>g2</guid>
                  <enclosure url="https://cdn.example.com/b.mp3" type="audio/mpeg"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val parsed = RssFeedParser().parse("https://f.example.com/rss", feed.byteInputStream())
        assertEquals("Show", parsed.podcast.title)
        assertEquals("https://example.com/rss-art.png", parsed.podcast.artworkUrl)
        assertEquals(listOf("Real title", "Only itunes title"), parsed.episodes.map { it.title })
        assertEquals("Rich & long notes", parsed.episodes.first().description)
    }

    @Test
    fun skipsItemsWithoutPlayableMedia() {
        val feed = """
            <rss version="2.0"><channel><title>T</title>
              <item><title>Text only</title><guid>1</guid></item>
              <item><title>PDF</title><guid>2</guid><enclosure url="https://x/doc.pdf" type="application/pdf"/></item>
              <item><title>Audio</title><guid>3</guid><enclosure url="https://x/a.m4a" type="audio/x-m4a"/></item>
            </channel></rss>
        """.trimIndent()
        val episodes = RssFeedParser().parse("https://f/rss", feed.byteInputStream()).episodes
        assertEquals(listOf("Audio"), episodes.map { it.title })
    }

    @Test
    fun parsesAtomFeeds() {
        val feed = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Show</title>
              <subtitle>Subtitle here</subtitle>
              <author><name>Ada</name></author>
              <link rel="alternate" href="https://atom.example.com"/>
              <logo>https://atom.example.com/logo.png</logo>
              <entry>
                <id>urn:uuid:1</id>
                <title>First</title>
                <updated>2026-12-01T10:00:00Z</updated>
                <summary>Short</summary>
                <content type="html">&lt;p&gt;Longer content&lt;/p&gt;</content>
                <link rel="enclosure" href="https://atom.example.com/1.mp3" type="audio/mpeg"/>
              </entry>
            </feed>
        """.trimIndent()
        val parsed = RssFeedParser().parse("https://atom.example.com/feed", feed.byteInputStream())
        assertEquals("Atom Show", parsed.podcast.title)
        assertEquals("Ada", parsed.podcast.author)
        assertEquals("Subtitle here", parsed.podcast.description)
        assertEquals("https://atom.example.com/logo.png", parsed.podcast.artworkUrl)
        val ep = parsed.episodes.single()
        assertEquals("https://atom.example.com/feed::urn:uuid:1", ep.guid)
        assertEquals("https://atom.example.com/1.mp3", ep.audioUrl)
        assertEquals("Longer content", ep.description)
        assertEquals(RssFeedParser.parseDate("2026-12-01T10:00:00Z"), ep.publishedAtEpochMs)
    }

    @Test
    fun stripHtmlDecodesEntitiesAndKeepsParagraphBreaks() {
        assertEquals("Tom & Jerry", RssFeedParser.stripHtml("Tom &amp; Jerry"))
        assertEquals("Line one\nLine two", RssFeedParser.stripHtml("Line one\nLine two"))
        assertEquals("Fish &\nChips", RssFeedParser.stripHtml("Fish &amp;\nChips"))
        val html = RssFeedParser.stripHtml("<p>One</p><p>Two</p><p>Three</p>")
        assertTrue(html.startsWith("One"))
        assertTrue(html.contains("Two"))
        assertFalse(html.contains("<"))
        assertFalse(html.contains("\n\n\n"))
    }

    @Test
    fun acceptsHttpsNamespaceDeclarations() {
        val feed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="https://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <title>Secure Show</title>
                <itunes:image href="https://example.com/art.jpg" />
                <item>
                  <guid>a</guid>
                  <title>A</title>
                  <itunes:duration>10:00</itunes:duration>
                  <enclosure url="https://cdn.example.com/a.mp3" type="audio/mpeg" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = RssFeedParser().parse("https://example.com/feed.xml", feed.byteInputStream())

        assertEquals("https://example.com/art.jpg", parsed.podcast.artworkUrl)
        assertEquals(600_000L, parsed.episodes.single().durationMs)
    }

    @Test
    fun parsesAtomWithHttpsNamespace() {
        val feed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="https://www.w3.org/2005/Atom">
              <title>Atom Show</title>
              <entry>
                <id>e1</id>
                <title>Entry</title>
                <link rel="enclosure" href="https://cdn.example.com/e1.mp3" type="audio/mpeg" />
              </entry>
            </feed>
        """.trimIndent()

        val parsed = RssFeedParser().parse("https://example.com/atom.xml", feed.byteInputStream())

        assertEquals("Atom Show", parsed.podcast.title)
        assertEquals("https://cdn.example.com/e1.mp3", parsed.episodes.single().audioUrl)
    }

    @Test
    fun parsesRss10RdfItems() {
        val feed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns="http://purl.org/rss/1.0/">
              <channel rdf:about="https://example.com/">
                <title>RDF Show</title>
              </channel>
              <item rdf:about="https://example.com/1">
                <title>One</title>
                <enclosure url="https://cdn.example.com/1.mp3" type="audio/mpeg" />
              </item>
            </rdf:RDF>
        """.trimIndent()

        val parsed = RssFeedParser().parse("https://example.com/rdf.xml", feed.byteInputStream())

        assertEquals("RDF Show", parsed.podcast.title)
        assertEquals("https://cdn.example.com/1.mp3", parsed.episodes.single().audioUrl)
    }

    @Test
    fun acceptsOctetStreamEnclosuresOnlyForAudioFiles() {
        val feed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0">
              <channel>
                <title>Show</title>
                <item>
                  <guid>audio</guid>
                  <enclosure url="https://cdn.example.com/a.m4a?token=1" type="application/octet-stream" />
                </item>
                <item>
                  <guid>pdf</guid>
                  <enclosure url="https://cdn.example.com/notes.pdf" type="application/octet-stream" />
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = RssFeedParser().parse("https://example.com/feed.xml", feed.byteInputStream())

        assertEquals(listOf("https://cdn.example.com/a.m4a?token=1"), parsed.episodes.map { it.audioUrl })
    }

    // Regression: the last enclosure won, so a video version replaced the audio one.
    @Test
    fun audioEnclosureWinsOverAVideoOneInEitherOrder() {
        val audioThenVideo = feedWithEnclosures(
            """<enclosure url="https://cdn.example.com/ep.mp3" type="audio/mpeg" />
                  <enclosure url="https://cdn.example.com/ep.mp4" type="video/mp4" />"""
        )
        val videoThenAudio = feedWithEnclosures(
            """<enclosure url="https://cdn.example.com/ep.mp4" type="video/mp4" />
                  <enclosure url="https://cdn.example.com/ep.mp3" type="audio/mpeg" />"""
        )

        listOf(audioThenVideo, videoThenAudio).forEach { feed ->
            val parsed = RssFeedParser().parse("https://example.com/feed.xml", feed.byteInputStream())
            assertEquals(
                listOf("https://cdn.example.com/ep.mp3"),
                parsed.episodes.map { it.audioUrl }
            )
        }
    }

    @Test
    fun videoOnlyItemsStillPlay() {
        val feed = feedWithEnclosures(
            """<enclosure url="https://cdn.example.com/ep.mp4" type="video/mp4" />"""
        )

        val parsed = RssFeedParser().parse("https://example.com/feed.xml", feed.byteInputStream())

        assertEquals(listOf("https://cdn.example.com/ep.mp4"), parsed.episodes.map { it.audioUrl })
    }

    private fun feedWithEnclosures(enclosures: String): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0">
          <channel>
            <title>Show</title>
            <item>
              <guid>ep</guid>
              $enclosures
            </item>
          </channel>
        </rss>
    """.trimIndent()
}
