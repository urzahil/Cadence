package com.cadence.podcast.data.rss

import android.util.Xml
import com.cadence.podcast.data.local.EpisodeEntity
import com.cadence.podcast.data.local.PodcastEntity
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedFeed(
    val podcast: PodcastEntity,
    val episodes: List<EpisodeEntity>
)

class RssFeedParser {

    fun parse(feedUrl: String, inputStream: InputStream): ParsedFeed {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(inputStream, null)
        }

        var podcastTitle = ""
        var podcastAuthor = ""
        var podcastDescription = ""
        var podcastArtwork = ""
        var podcastLink = ""

        val episodes = mutableListOf<EpisodeEntity>()
        var inChannel = false
        var inItem = false
        var inChannelImage = false

        var itemGuid = ""
        var itemTitle = ""
        var itemDescription = ""
        var itemAudioUrl = ""
        var itemArtwork = ""
        var itemPubDate = 0L
        var itemDurationMs = 0L

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name.orEmpty().lowercase(Locale.US)
                    val prefix = parser.prefix.orEmpty().lowercase(Locale.US)
                    when {
                        name == "channel" -> inChannel = true
                        name == "item" && inChannel -> {
                            inItem = true
                            itemGuid = ""
                            itemTitle = ""
                            itemDescription = ""
                            itemAudioUrl = ""
                            itemArtwork = ""
                            itemPubDate = 0L
                            itemDurationMs = 0L
                        }
                        inItem -> {
                            when {
                                name == "title" -> itemTitle = readText(parser).trim()
                                name == "guid" -> itemGuid = readText(parser).trim()
                                name == "description" && itemDescription.isBlank() -> {
                                    itemDescription = stripHtml(readText(parser))
                                }
                                name == "encoded" && prefix == "content" -> {
                                    val content = stripHtml(readText(parser))
                                    if (content.length > itemDescription.length) {
                                        itemDescription = content
                                    }
                                }
                                name == "summary" && prefix == "itunes" && itemDescription.isBlank() -> {
                                    itemDescription = stripHtml(readText(parser))
                                }
                                name == "enclosure" -> {
                                    val url = parser.getAttributeValue(null, "url").orEmpty().trim()
                                    val type = parser.getAttributeValue(null, "type").orEmpty().lowercase(Locale.US)
                                    if (url.isNotBlank() && (type.isBlank() || type.startsWith("audio") || type.startsWith("video"))) {
                                        itemAudioUrl = url
                                    }
                                }
                                name == "image" && prefix == "itunes" -> {
                                    val href = parser.getAttributeValue(null, "href").orEmpty().trim()
                                    if (href.isNotBlank()) itemArtwork = href
                                }
                                name == "pubdate" -> {
                                    itemPubDate = parseDate(readText(parser).trim())
                                }
                                name == "duration" && prefix == "itunes" -> {
                                    itemDurationMs = parseDurationMs(readText(parser).trim())
                                }
                            }
                        }
                        inChannel -> {
                            when {
                                name == "image" && prefix == "itunes" -> {
                                    val href = parser.getAttributeValue(null, "href").orEmpty().trim()
                                    if (href.isNotBlank()) podcastArtwork = href
                                }
                                name == "image" && prefix.isBlank() -> inChannelImage = true
                                inChannelImage && name == "url" -> {
                                    val url = readText(parser).trim()
                                    if (podcastArtwork.isBlank() && url.isNotBlank()) {
                                        podcastArtwork = url
                                    }
                                }
                                !inChannelImage && name == "title" && podcastTitle.isBlank() -> {
                                    podcastTitle = readText(parser).trim()
                                }
                                !inChannelImage && name == "link" && podcastLink.isBlank() -> {
                                    podcastLink = readText(parser).trim()
                                }
                                !inChannelImage && name == "description" && podcastDescription.isBlank() -> {
                                    podcastDescription = stripHtml(readText(parser))
                                }
                                !inChannelImage && name == "author" && prefix == "itunes" -> {
                                    podcastAuthor = readText(parser).trim()
                                }
                                !inChannelImage && name == "managingeditor" && podcastAuthor.isBlank() -> {
                                    podcastAuthor = readText(parser).trim()
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val name = parser.name.orEmpty().lowercase(Locale.US)
                    val prefix = parser.prefix.orEmpty().lowercase(Locale.US)
                    when {
                        name == "item" && inItem -> {
                            if (itemAudioUrl.isNotBlank()) {
                                val resolvedGuid = itemGuid.ifBlank { "$feedUrl::$itemAudioUrl" }
                                episodes += EpisodeEntity(
                                    guid = resolvedGuid,
                                    podcastFeedUrl = feedUrl,
                                    title = itemTitle.ifBlank { "Untitled Episode" },
                                    description = itemDescription,
                                    audioUrl = itemAudioUrl,
                                    artworkUrl = itemArtwork.ifBlank { podcastArtwork },
                                    publishedAtEpochMs = itemPubDate,
                                    durationMs = itemDurationMs
                                )
                            }
                            inItem = false
                        }
                        name == "image" && prefix.isBlank() -> inChannelImage = false
                        name == "channel" -> inChannel = false
                    }
                }
            }
            eventType = parser.next()
        }

        val podcast = PodcastEntity(
            feedUrl = feedUrl,
            title = podcastTitle.ifBlank { feedUrl },
            author = podcastAuthor,
            description = podcastDescription,
            artworkUrl = podcastArtwork,
            link = podcastLink,
            lastUpdatedEpochMs = System.currentTimeMillis(),
            isSubscribed = true
        )
        return ParsedFeed(podcast = podcast, episodes = episodes)
    }

    private fun readText(parser: XmlPullParser): String {
        val sb = StringBuilder()
        if (parser.next() == XmlPullParser.TEXT) {
            sb.append(parser.text.orEmpty())
            parser.nextTag()
        }
        return sb.toString()
    }

    companion object {
        private val rfc2822Formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm Z",
            "dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz"
        )

        fun parseDate(raw: String): Long {
            if (raw.isBlank()) return 0L
            runCatching {
                return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }
            runCatching {
                return Instant.parse(raw).toEpochMilli()
            }
            for (pattern in rfc2822Formats) {
                runCatching {
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    val parsed = sdf.parse(raw)
                    if (parsed != null) return parsed.time
                }
            }
            return 0L
        }

        fun parseDurationMs(raw: String): Long {
            val cleaned = raw.trim()
            if (cleaned.isBlank()) return 0L
            cleaned.toLongOrNull()?.let { return it * 1000L }
            val parts = cleaned.split(":").mapNotNull { it.trim().toLongOrNull() }
            return when (parts.size) {
                3 -> ((parts[0] * 3600) + (parts[1] * 60) + parts[2]) * 1000L
                2 -> ((parts[0] * 60) + parts[1]) * 1000L
                1 -> parts[0] * 1000L
                else -> 0L
            }
        }

        fun stripHtml(html: String): String {
            return html
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }
    }
}
