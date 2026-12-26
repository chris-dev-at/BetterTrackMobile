package at.bettertrack.app.data.api.dto

import kotlinx.serialization.Serializable

/**
 * Wire DTOs for notification tracking (beta):
 *  - GET    /notification-tracking                     → [TrackingStatusResponse]
 *  - POST   /notification-tracking/notifications       → [TrackingUploadResponse]
 *  - GET    /notification-tracking/notifications       → [TrackingRecordsResponse]
 *  - DELETE /notification-tracking/notifications/{id}  → [TrackingRecordDto] (tombstone)
 *
 * Bearer, scope `account:security`. The upload body is composed by hand
 * (`tracking/TrackingUploadBody.kt`) because it is chunked by its exact UTF-8
 * size. Every field the server may send as an explicit `null` is nullable here:
 * the shared Json has no `coerceInputValues`.
 */
@Serializable
data class TrackingStatusResponse(
    val enabled: Boolean = false,
    val stored: Int = 0,
    val deleted: Int = 0,
    val lastReceivedAt: String? = null,
)

@Serializable
data class TrackingUploadResponse(
    val stored: Int = 0,
    val duplicates: Int = 0,
)

/**
 * One notification's content, both ways: what a capture stores in the outbox and
 * what the server gives back. The server's schema is STRICT, so a new field here
 * is a contract change: an unknown key is refused with 400.
 */
@Serializable
data class TrackedContentDto(
    val title: String? = null,
    val text: String? = null,
    val bigTitle: String? = null,
    val bigText: String? = null,
    val subText: String? = null,
    val infoText: String? = null,
    val summaryText: String? = null,
    val tickerText: String? = null,
    val lines: List<String>? = null,
    val messages: List<TrackedMessageDto>? = null,
    val actions: List<String>? = null,
    val template: String? = null,
    val category: String? = null,
    val channelId: String? = null,
    val groupKey: String? = null,
    val notificationKey: String? = null,
    val isOngoing: Boolean? = null,
    val isClearable: Boolean? = null,
    val isGroupSummary: Boolean? = null,
    val isUpdate: Boolean? = null,
    val extras: Map<String, String>? = null,
)

@Serializable
data class TrackedMessageDto(
    val sender: String? = null,
    val text: String? = null,
    val at: String? = null,
)

@Serializable
data class TrackingDeviceDto(
    val model: String? = null,
    val manufacturer: String? = null,
    val androidVersion: String? = null,
    val appVersion: String? = null,
    val locale: String? = null,
)

@Serializable
data class TrackingRecordsResponse(
    val notifications: List<TrackingRecordDto> = emptyList(),
    val nextBefore: String? = null,
)

/**
 * One stored record, discriminated by [deleted]. A tombstone carries only
 * [id], [receivedAt] and [deletedAt]; `TrackedRecord.from` turns the flat shape
 * into the two cases the UI renders.
 */
@Serializable
data class TrackingRecordDto(
    val id: String,
    val deleted: Boolean = false,
    val receivedAt: String? = null,
    val deletedAt: String? = null,
    val postedAt: String? = null,
    val packageName: String? = null,
    val appLabel: String? = null,
    val content: TrackedContentDto? = null,
    val device: TrackingDeviceDto? = null,
)
