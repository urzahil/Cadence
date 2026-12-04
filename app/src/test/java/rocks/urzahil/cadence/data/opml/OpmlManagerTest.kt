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
}
