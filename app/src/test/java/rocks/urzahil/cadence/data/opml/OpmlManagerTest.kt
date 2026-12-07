package rocks.urzahil.cadence.data.opml

import rocks.urzahil.cadence.data.local.PodcastEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpmlManagerTest {

    @Test
    fun roundTripsOpmlExportAndParse() {
        val podcasts = listOf(
            PodcastEntity(
                feedUrl = "https://example.com/one.xml",
                title = "Show One",
                link = "https://example.com/one"
            ),
            PodcastEntity(
                feedUrl = "https://example.com/two.xml",
                title = "Show Two"
            )
        )

        val exportedXml = OpmlManager.export(podcasts)
        val parsed = OpmlManager.parse(exportedXml.byteInputStream())

        assertEquals(2, parsed.size)
        assertEquals("https://example.com/one.xml", parsed[0].feedUrl)
        assertEquals("Show One", parsed[0].title)
        assertEquals("https://example.com/two.xml", parsed[1].feedUrl)
    }

    // Regression: only xmlUrl and xmlurl were recognised, so xmlURL exports came in empty.
    @Test
    fun readsTheFeedAttributeWhateverItsCase() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <body>
                <outline type="rss" text="Lower" xmlurl="https://example.com/lower.xml" />
                <outline type="rss" TEXT="Upper" xmlURL="https://example.com/upper.xml" />
                <outline type="rss" Text="Mixed" XmlUrl="https://example.com/mixed.xml" />
              </body>
            </opml>
        """.trimIndent()

        val parsed = OpmlManager.parse(opml.byteInputStream())

        assertEquals(
            listOf(
                "https://example.com/lower.xml",
                "https://example.com/upper.xml",
                "https://example.com/mixed.xml"
            ),
            parsed.map { it.feedUrl }
        )
        assertEquals(listOf("Lower", "Upper", "Mixed"), parsed.map { it.title })
    }
}
