package rocks.urzahil.cadence.testutil

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import rocks.urzahil.cadence.data.local.CadenceDatabase
import rocks.urzahil.cadence.data.preferences.PlainTextCredentialCipher
import rocks.urzahil.cadence.data.preferences.SyncPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

fun inMemoryDatabase(context: Context): CadenceDatabase =
    Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java).build()

fun testSyncPreferences(dir: File, scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())): SyncPreferences =
    SyncPreferences(
        dataStore = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "test.preferences_pb") },
        credentialCipher = PlainTextCredentialCipher
    )

/** Polls [condition] until it holds, failing after [timeoutMs]. */
suspend fun awaitCondition(timeoutMs: Long = 10_000, condition: suspend () -> Boolean) {
    withTimeout(timeoutMs) {
        while (!condition()) delay(20)
    }
}

object TestFeeds {
    /**
     * A `pubDate` [days] before now. Up Next and auto-download only take recent episodes, so a
     * fixed date would make tests start failing once it is old enough.
     */
    fun daysAgo(days: Long): String =
        DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).minusDays(days))

    data class Item(
        val guid: String?,
        val title: String,
        val audioPath: String,
        val pubDate: String = daysAgo(10),
        val duration: String = "1:00:00"
    )

    fun rss(baseUrl: String, title: String, items: List<Item>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>""")
        append("<title>$title</title><link>$baseUrl</link><description>About $title</description>")
        items.forEach { item ->
            append("<item>")
            append("<title>${item.title}</title>")
            if (item.guid != null) append("<guid>${item.guid}</guid>")
            append("<pubDate>${item.pubDate}</pubDate>")
            append("<itunes:duration>${item.duration}</itunes:duration>")
            append("""<enclosure url="$baseUrl${item.audioPath}" type="audio/mpeg" length="1000"/>""")
            append("</item>")
        }
        append("</channel></rss>")
    }
}
