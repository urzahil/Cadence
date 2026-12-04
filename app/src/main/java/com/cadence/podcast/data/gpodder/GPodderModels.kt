package com.cadence.podcast.data.gpodder

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
    @SerialName("update_urls")
    val updateUrls: List<List<String>> = emptyList()
)

@Serializable
data class EpisodeActionDto(
    val podcast: String,
    val episode: String,
    val device: String? = null,
    val action: String, // "play", "download", "delete", "new"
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
