package rocks.urzahil.cadence.data.opml

import android.util.Xml
import rocks.urzahil.cadence.data.local.PodcastEntity
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.StringWriter
import java.util.Locale

data class OpmlFeedEntry(
    val title: String,
    val feedUrl: String
)

object OpmlManager {

    fun parse(inputStream: InputStream): List<OpmlFeedEntry> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(inputStream, null)
        }
        val entries = mutableListOf<OpmlFeedEntry>()
        val seenUrls = mutableSetOf<String>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG &&
                parser.name.orEmpty().lowercase(Locale.US) == "outline"
            ) {
                val xmlUrl = parser.getAttributeValue(null, "xmlUrl")
                    ?: parser.getAttributeValue(null, "xmlurl")
                if (!xmlUrl.isNullOrBlank()) {
                    val trimmedUrl = xmlUrl.trim()
                    if (seenUrls.add(trimmedUrl)) {
                        val title = parser.getAttributeValue(null, "title")
                            ?: parser.getAttributeValue(null, "text")
                            ?: trimmedUrl
                        entries += OpmlFeedEntry(title = title.trim(), feedUrl = trimmedUrl)
                    }
                }
            }
            eventType = parser.next()
        }
        return entries
    }

    fun export(podcasts: List<PodcastEntity>): String {
        val writer = StringWriter()
        val serializer = Xml.newSerializer()
        serializer.setOutput(writer)
        serializer.startDocument("UTF-8", true)
        serializer.startTag("", "opml")
        serializer.attribute("", "version", "2.0")

        serializer.startTag("", "head")
        serializer.startTag("", "title")
        serializer.text("Cadence Podcast Subscriptions")
        serializer.endTag("", "title")
        serializer.endTag("", "head")

        serializer.startTag("", "body")
        for (podcast in podcasts) {
            serializer.startTag("", "outline")
            serializer.attribute("", "type", "rss")
            serializer.attribute("", "text", podcast.title)
            serializer.attribute("", "title", podcast.title)
            serializer.attribute("", "xmlUrl", podcast.feedUrl)
            if (podcast.link.isNotBlank()) {
                serializer.attribute("", "htmlUrl", podcast.link)
            }
            serializer.endTag("", "outline")
        }
        serializer.endTag("", "body")
        serializer.endTag("", "opml")
        serializer.endDocument()
        return writer.toString()
    }
}
