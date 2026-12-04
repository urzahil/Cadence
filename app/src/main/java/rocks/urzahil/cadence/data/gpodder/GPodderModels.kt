package rocks.urzahil.cadence.data.gpodder

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Serializable
data class DeviceUpdateRequest(
    val caption: String,
    val type: String = "mobile"
)

@Serializable
data class SubscriptionDeltaResponse(
    val add: List<String> = emptyList(),
    val remove: List<String> = emptyList(),
    val timestamp: Long = 0L
)

@Serializable
data class SubscriptionUploadRequest(
    val add: List<String> = emptyList(),
    val remove: List<String> = emptyList()
)

@Serializable
data class SubscriptionUploadResponse(
    val timestamp: Long = 0L,
    /** Pairs of `[submittedUrl, sanitizedUrl]`; clients must rename feeds whose URL changed. */
    @SerialName("update_urls")
    val updateUrls: List<List<String>> = emptyList()
) {
    /** Map of local URL to server URL for every entry that actually changed. */
    fun urlRewrites(): Map<String, String> = updateUrls
        .filter { it.size >= 2 && it[1].isNotBlank() && it[0] != it[1] }
        .associate { it[0] to it[1] }
}

@Serializable
data class EpisodeActionDto(
    val podcast: String,
    val episode: String,
    val device: String? = null,
    val action: String, // "play" or "new"
    val timestamp: String? = null,
    val started: Int? = null,
    val position: Int? = null,
    val total: Int? = null
)

@Serializable
data class EpisodeActionsResponse(
    val actions: List<EpisodeActionDto> = emptyList(),
    val timestamp: Long = 0L
)

@Serializable
data class EpisodeActionsUploadResponse(
    val timestamp: Long = 0L
)

/** Timestamps in the format the gPodder API v2 specifies: `yyyy-MM-ddTHH:mm:ss`, UTC, no zone suffix. */
object GPodderTime {
    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    fun format(instant: Instant): String =
        FORMAT.format(instant.truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC))

    /** Lenient parse: accepts the spec format plus fractional seconds and/or a zone offset. Returns null when unparseable. */
    fun parse(raw: String?): Instant? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(value) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(value).toInstant(ZoneOffset.UTC) }.getOrNull()
    }
}
