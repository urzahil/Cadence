package rocks.urzahil.cadence.data.rss

import android.util.Xml
import androidx.core.text.HtmlCompat
import rocks.urzahil.cadence.data.local.EpisodeEntity
import rocks.urzahil.cadence.data.local.PodcastEntity
import rocks.urzahil.cadence.data.local.episodeKey
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedFeed(
    val podcast: PodcastEntity,
    val episodes: List<EpisodeEntity>
)

/** Parses RSS 2.0 (with iTunes / content extensions) and Atom podcast feeds. */
class RssFeedParser {

    private class ChannelData {
        var title = ""
        var author = ""
        var description = ""
        var artwork = ""
        var link = ""
    }

    private class ItemData {
        var guid = ""
        var title = ""
        var itunesTitle = ""
        var description = ""
        var audioUrl = ""
        /** Whether [audioUrl] came from a non-video enclosure; see [preferAudioEnclosure]. */
        var audioUrlIsAudio = false
        var artwork = ""
        var pubDate = 0L
        var durationMs = 0L
    }

    fun parse(feedUrl: String, inputStream: InputStream): ParsedFeed {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(inputStream, null)
        }
        var event = parser.eventType
        while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT) {
            event = parser.next()
        }
        if (event == XmlPullParser.END_DOCUMENT) throw IllegalArgumentException("Empty feed document")

        val channel = ChannelData()
        val items = mutableListOf<ItemData>()
        when (parser.name.lowercase(Locale.US)) {
            "feed" -> parseAtom(parser, channel, items)
            "rss", "rdf" -> parseRss(parser, channel, items)
            else -> throw IllegalArgumentException("Not an RSS or Atom feed (root <${parser.name}>)")
        }

        val episodes = items.filter { it.audioUrl.isNotBlank() }.map { item ->
            EpisodeEntity(
                guid = episodeKey(feedUrl, item.guid.ifBlank { item.audioUrl }),
                podcastFeedUrl = feedUrl,
                title = item.title.ifBlank { item.itunesTitle }.ifBlank { "Untitled Episode" },
                description = item.description,
                audioUrl = item.audioUrl,
                artworkUrl = item.artwork.ifBlank { channel.artwork },
                publishedAtEpochMs = item.pubDate,
                durationMs = item.durationMs
            )
        }

        val podcast = PodcastEntity(
            feedUrl = feedUrl,
            title = channel.title.ifBlank { feedUrl },
            author = channel.author,
            description = channel.description,
            artworkUrl = channel.artwork,
            link = channel.link,
            lastUpdatedEpochMs = System.currentTimeMillis(),
            isSubscribed = true
        )
        return ParsedFeed(podcast = podcast, episodes = episodes)
    }

    // region RSS

    private fun parseRss(parser: XmlPullParser, channel: ChannelData, items: MutableList<ItemData>) {
        var channelDepth = -1
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            val name = parser.name.lowercase(Locale.US)
            val ns = parser.namespaceKind()
            when {
                name == "channel" && ns == Ns.NONE -> channelDepth = parser.depth
                name == "item" && ns == Ns.NONE -> items += readRssItem(parser)
                channelDepth > 0 && parser.depth == channelDepth + 1 -> readRssChannelChild(parser, name, ns, channel)
            }
        }
    }

    private fun readRssChannelChild(parser: XmlPullParser, name: String, ns: Ns, channel: ChannelData) {
        when {
            ns == Ns.ITUNES && name == "image" -> {
                parser.attr("href").takeIf { it.isNotBlank() }?.let { channel.artwork = it }
            }
            ns == Ns.NONE && name == "image" -> {
                val url = readChildText(parser, "url")
                if (channel.artwork.isBlank() && url.isNotBlank()) channel.artwork = url
            }
            ns == Ns.NONE && name == "title" && channel.title.isBlank() -> channel.title = readText(parser).trim()
            ns == Ns.NONE && name == "link" && channel.link.isBlank() -> channel.link = readText(parser).trim()
            ns == Ns.NONE && name == "description" && channel.description.isBlank() ->
                channel.description = stripHtml(readText(parser))
            ns == Ns.ITUNES && name == "summary" && channel.description.isBlank() ->
                channel.description = stripHtml(readText(parser))
            ns == Ns.ITUNES && name == "author" -> channel.author = readText(parser).trim()
            ns == Ns.NONE && name == "managingeditor" && channel.author.isBlank() ->
                channel.author = readText(parser).trim()
        }
    }

    private fun readRssItem(parser: XmlPullParser): ItemData {
        val item = ItemData()
        val itemDepth = parser.depth
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == itemDepth) break
            if (event != XmlPullParser.START_TAG) continue
            val name = parser.name.lowercase(Locale.US)
            val ns = parser.namespaceKind()
            val direct = parser.depth == itemDepth + 1
            when {
                direct && ns == Ns.NONE && name == "title" -> item.title = readText(parser).trim()
                direct && ns == Ns.ITUNES && name == "title" -> item.itunesTitle = readText(parser).trim()
                direct && ns == Ns.NONE && name == "guid" -> item.guid = readText(parser).trim()
                direct && ns == Ns.NONE && name == "description" && item.description.isBlank() ->
                    item.description = stripHtml(readText(parser))
                direct && ns == Ns.CONTENT && name == "encoded" -> {
                    val content = stripHtml(readText(parser))
                    if (content.length > item.description.length) item.description = content
                }
                direct && ns == Ns.ITUNES && name == "summary" && item.description.isBlank() ->
                    item.description = stripHtml(readText(parser))
                direct && ns == Ns.NONE && name == "enclosure" -> {
                    val type = parser.attr("type")
                    val url = parser.attr("url")
                    if (url.isNotBlank() && isPlayableType(type, url)) {
                        item.preferAudioEnclosure(url, type)
                    }
                }
                ns == Ns.MEDIA && name == "content" && item.audioUrl.isBlank() -> {
                    val url = parser.attr("url")
                    val type = parser.attr("type")
                    if (url.isNotBlank() && type.isNotBlank() && isPlayableType(type, url)) {
                        item.preferAudioEnclosure(url, type)
                    }
                }
                direct && ns == Ns.ITUNES && name == "image" -> {
                    parser.attr("href").takeIf { it.isNotBlank() }?.let { item.artwork = it }
                }
                direct && ns == Ns.NONE && name == "pubdate" -> item.pubDate = parseDate(readText(parser).trim())
                direct && ns == Ns.ITUNES && name == "duration" -> item.durationMs = parseDurationMs(readText(parser))
            }
        }
        return item
    }

    // endregion

    // region Atom

    private fun parseAtom(parser: XmlPullParser, channel: ChannelData, items: MutableList<ItemData>) {
        val feedDepth = parser.depth
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.depth != feedDepth + 1) continue
            val name = parser.name.lowercase(Locale.US)
            val ns = parser.namespaceKind()
            when {
                ns == Ns.ATOM && name == "entry" -> items += readAtomEntry(parser)
                ns == Ns.ATOM && name == "title" -> channel.title = readText(parser).trim()
                ns == Ns.ATOM && name == "subtitle" && channel.description.isBlank() ->
                    channel.description = stripHtml(readText(parser))
                ns == Ns.ATOM && name == "author" && channel.author.isBlank() ->
                    channel.author = readChildText(parser, "name")
                ns == Ns.ATOM && name == "logo" -> channel.artwork = readText(parser).trim()
                ns == Ns.ATOM && name == "icon" && channel.artwork.isBlank() -> channel.artwork = readText(parser).trim()
                ns == Ns.ITUNES && name == "image" ->
                    parser.attr("href").takeIf { it.isNotBlank() }?.let { channel.artwork = it }
                ns == Ns.ITUNES && name == "author" && channel.author.isBlank() ->
                    channel.author = readText(parser).trim()
                ns == Ns.ATOM && name == "link" -> {
                    val rel = parser.attr("rel").ifBlank { "alternate" }
                    if (rel == "alternate" && channel.link.isBlank()) channel.link = parser.attr("href")
                }
            }
        }
    }

    private fun readAtomEntry(parser: XmlPullParser): ItemData {
        val item = ItemData()
        val entryDepth = parser.depth
        var updated = 0L
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == entryDepth) break
            if (event != XmlPullParser.START_TAG || parser.depth != entryDepth + 1) continue
            val name = parser.name.lowercase(Locale.US)
            val ns = parser.namespaceKind()
            when {
                ns == Ns.ATOM && name == "id" -> item.guid = readText(parser).trim()
                ns == Ns.ATOM && name == "title" -> item.title = readText(parser).trim()
                ns == Ns.ATOM && (name == "summary" || name == "content") -> {
                    val text = stripHtml(readText(parser))
                    if (text.length > item.description.length) item.description = text
                }
                ns == Ns.ATOM && name == "published" -> item.pubDate = parseDate(readText(parser).trim())
                ns == Ns.ATOM && name == "updated" -> updated = parseDate(readText(parser).trim())
                ns == Ns.ATOM && name == "link" && parser.attr("rel") == "enclosure" -> {
                    val type = parser.attr("type")
                    val href = parser.attr("href")
                    if (href.isNotBlank() && isPlayableType(type, href)) {
                        item.preferAudioEnclosure(href, type)
                    }
                }
                ns == Ns.ITUNES && name == "image" ->
                    parser.attr("href").takeIf { it.isNotBlank() }?.let { item.artwork = it }
                ns == Ns.ITUNES && name == "duration" -> item.durationMs = parseDurationMs(readText(parser))
            }
        }
        if (item.pubDate == 0L) item.pubDate = updated
        return item
    }

    // endregion

    // region XML helpers

    private enum class Ns { NONE, ITUNES, CONTENT, MEDIA, ATOM, OTHER }

    private fun XmlPullParser.namespaceKind(): Ns {
        // Some feeds declare the well-known namespaces with https://; treat both schemes alike.
        val uri = namespace.orEmpty().lowercase(Locale.US)
            .removePrefix("http://").removePrefix("https://")
        return when {
            uri.isEmpty() -> Ns.NONE
            uri.startsWith("www.itunes.com/dtds/podcast") -> Ns.ITUNES
            uri.startsWith("purl.org/rss/1.0/modules/content") -> Ns.CONTENT
            uri.startsWith("search.yahoo.com/mrss") -> Ns.MEDIA
            uri == "www.w3.org/2005/atom" -> Ns.ATOM
            // RSS 1.0 (RDF) puts its core elements in this namespace; they read like plain RSS.
            uri == "purl.org/rss/1.0/" || uri == "purl.org/rss/1.0" -> Ns.NONE
            else -> Ns.OTHER
        }
    }

    private fun XmlPullParser.attr(name: String): String = getAttributeValue(null, name).orEmpty().trim()

    /**
     * Reads all text inside the current element (including nested elements and CDATA) and
     * leaves the parser on the element's END_TAG. Works for empty elements too.
     */
    private fun readText(parser: XmlPullParser): String {
        val depth = parser.depth
        val sb = StringBuilder()
        while (true) {
            when (parser.next()) {
                XmlPullParser.TEXT -> sb.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> if (parser.depth == depth) return sb.toString()
                XmlPullParser.END_DOCUMENT -> return sb.toString()
            }
        }
    }

    /** Reads the text of the first direct child named [childName] and consumes the current element. */
    private fun readChildText(parser: XmlPullParser, childName: String): String {
        val depth = parser.depth
        var result = ""
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> if (parser.depth == depth + 1 &&
                    parser.name.equals(childName, ignoreCase = true) && result.isBlank()
                ) {
                    result = readText(parser).trim()
                }
                XmlPullParser.END_TAG -> if (parser.depth == depth) return result
                XmlPullParser.END_DOCUMENT -> return result
            }
        }
    }

    /**
     * Takes [url] as the episode's audio unless something better is already set. An item may
     * carry several enclosures (an audio file and a video version, say) and the last one used
     * to win, which left video playing where audio was available. An enclosure whose declared
     * type is not a video one beats a video enclosure whatever order the two come in; between
     * two of the same kind, the first still wins.
     *
     * (Written without the usual `type/subtype` wildcards on purpose: a slash-star inside a
     * comment opens a nested block comment in Kotlin, and swallows the rest of the file.)
     */
    private fun ItemData.preferAudioEnclosure(url: String, type: String) {
        val isAudio = !isVideoType(type)
        if (audioUrl.isNotBlank() && !(isAudio && !audioUrlIsAudio)) return
        audioUrl = url
        audioUrlIsAudio = isAudio
    }

    /** Only the declared type: a blank or generic one counts as audio, as [isPlayableType] does. */
    private fun isVideoType(type: String): Boolean =
        type.lowercase(Locale.US).substringBefore(';').trim().startsWith("video")

    private fun isPlayableType(type: String, url: String): Boolean {
        val t = type.lowercase(Locale.US).substringBefore(';').trim()
        if (t.isBlank() || t.startsWith("audio") || t.startsWith("video")) return true
        // Some misconfigured hosts send a generic type for ordinary audio files: trust the
        // file extension then.
        if (t == "application/octet-stream" || t == "binary/octet-stream") {
            val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
                .substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
            return ext in AUDIO_EXTENSIONS
        }
        return false
    }

    // endregion

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav", "mp4", "m4v")

        private val rfc2822Formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm Z",
            "dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz"
        )

        private val HTML_TAG = Regex("<(?:[a-zA-Z][a-zA-Z0-9]*|/[a-zA-Z][a-zA-Z0-9]*|!--)[^>]*>")
        private val HTML_ENTITY = Regex("&(?:#\\d+|#x[0-9a-fA-F]+|[a-zA-Z]+);")

        fun parseDate(raw: String): Long {
            if (raw.isBlank()) return 0L
            runCatching {
                return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }
            runCatching { return OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
            runCatching { return Instant.parse(raw).toEpochMilli() }
            // Feeds that give no offset at all: read as UTC, which beats falling through to
            // 1970 and having the episode filtered out of Up Next as ancient.
            runCatching { return LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli() }
            runCatching { return LocalDate.parse(raw).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
            for (pattern in rfc2822Formats) {
                runCatching {
                    val parsed = SimpleDateFormat(pattern, Locale.US).parse(raw)
                    if (parsed != null) return parsed.time
                }
            }
            return 0L
        }

        /** Accepts `SS`, `MM:SS`, `HH:MM:SS`, with optional fractional seconds. */
        fun parseDurationMs(raw: String): Long {
            val cleaned = raw.trim()
            if (cleaned.isBlank()) return 0L
            val parts = cleaned.split(":").map { it.trim().toDoubleOrNull() ?: return 0L }
            val seconds = when (parts.size) {
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                2 -> parts[0] * 60 + parts[1]
                1 -> parts[0]
                else -> return 0L
            }
            return (seconds * 1000).toLong().coerceAtLeast(0L)
        }

        /**
         * Converts show-notes HTML to plain text, decoding all named and numeric entities.
         * Plain-text descriptions keep their line breaks.
         */
        fun stripHtml(html: String): String {
            val text = when {
                HTML_TAG.containsMatchIn(html) ->
                    HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
                // Entity-only plain text: keep its line breaks through the HTML decoder.
                HTML_ENTITY.containsMatchIn(html) ->
                    HtmlCompat.fromHtml(html.trim().replace("\n", "<br>"), HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
                else -> html
            }
            return text
                .replace("￼", "") // image placeholders
                .replace(' ', ' ')
                .lines()
                .joinToString("\n") { it.trimEnd() }
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }
    }
}
