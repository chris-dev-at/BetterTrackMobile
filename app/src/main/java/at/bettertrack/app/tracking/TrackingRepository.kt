package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.BtApi
import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.BtErrorCopy
import at.bettertrack.app.data.api.BtResult
import at.bettertrack.app.data.api.apiCall
import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import at.bettertrack.app.data.api.dto.TrackingRecordDto
import at.bettertrack.app.data.api.dto.TrackingStatusResponse
import at.bettertrack.app.data.api.dto.TrackingUploadResponse
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.OffsetDateTime

/** The admin switched this account's beta off (403 on an upload or a read). */
internal const val CODE_TRACKING_DISABLED = "NOTIFICATION_TRACKING_DISABLED"

internal val BtApiError.isTrackingDisabled: Boolean
    get() = httpStatus == 403 && code == CODE_TRACKING_DISABLED

/** What the server says about this account. */
internal sealed interface TrackingServerStatus {
    data class Enabled(val status: TrackingStatusResponse) : TrackingServerStatus
    data object Disabled : TrackingServerStatus

    /** No verdict: offline, 5xx, a refused token. Whatever was known stays true. */
    data class Unknown(val error: BtApiError) : TrackingServerStatus
}

/**
 * The verdict in a status answer.
 *
 * A 404 means an older server without the feature, which is "disabled". But being
 * disabled deletes the notifications still waiting on this phone, so it takes the
 * API's own 404: a proxy or hosting page answering 404 for a few minutes has no
 * error envelope, arrives as [BtErrorCopy.AppCodes.HTTP_FAILED], and decides nothing.
 */
internal fun trackingServerStatus(result: BtResult<TrackingStatusResponse>): TrackingServerStatus = when (result) {
    is BtResult.Ok ->
        if (result.value.enabled) TrackingServerStatus.Enabled(result.value) else TrackingServerStatus.Disabled
    is BtResult.Err -> when {
        result.error.isTrackingDisabled -> TrackingServerStatus.Disabled
        result.error.httpStatus == 404 && result.error.code != BtErrorCopy.AppCodes.HTTP_FAILED ->
            TrackingServerStatus.Disabled
        else -> TrackingServerStatus.Unknown(result.error)
    }
}

/** One row of the record list. A deleted record has nothing left but its two times. */
internal sealed interface TrackedRecord {
    val id: String
    val receivedAtMs: Long?

    data class Stored(
        override val id: String,
        override val receivedAtMs: Long?,
        val postedAtMs: Long?,
        val packageName: String,
        val appLabel: String,
        val content: TrackedContentDto,
        val device: TrackingDeviceDto?,
    ) : TrackedRecord

    data class Deleted(
        override val id: String,
        override val receivedAtMs: Long?,
        val deletedAtMs: Long?,
    ) : TrackedRecord

    companion object {
        fun from(dto: TrackingRecordDto): TrackedRecord {
            val received = parseIsoMs(dto.receivedAt)
            // A row that claims to be live but carries no app is unreadable; showing
            // it as deleted would be a lie, so it keeps empty content instead.
            return if (dto.deleted) {
                Deleted(dto.id, received, parseIsoMs(dto.deletedAt))
            } else {
                Stored(
                    id = dto.id,
                    receivedAtMs = received,
                    postedAtMs = parseIsoMs(dto.postedAt),
                    packageName = dto.packageName.orEmpty(),
                    appLabel = dto.appLabel?.takeIf { it.isNotBlank() } ?: dto.packageName.orEmpty(),
                    content = dto.content ?: TrackedContentDto(),
                    device = dto.device,
                )
            }
        }
    }
}

internal fun parseIsoMs(iso: String?): Long? {
    val raw = iso?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return runCatching { Instant.parse(raw).toEpochMilli() }
        .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        .getOrNull()
}

internal data class TrackedRecordPage(val records: List<TrackedRecord>, val nextBefore: String?)

/** Thin server adapter; every decision lives in the pure functions around it. */
internal class TrackingRepository(private val api: BtApi, private val json: Json) {

    suspend fun status(): TrackingServerStatus =
        trackingServerStatus(apiCall(json) { api.notificationTrackingStatus() })

    suspend fun upload(body: String): BtResult<TrackingUploadResponse> =
        apiCall(json) { api.uploadTrackedNotifications(body.toRequestBody(JSON_MEDIA)) }

    suspend fun records(before: String?, packageName: String?): BtResult<TrackedRecordPage> =
        when (val r = apiCall(json) { api.trackedNotifications(PAGE_SIZE, before, packageName) }) {
            is BtResult.Ok ->
                BtResult.Ok(TrackedRecordPage(r.value.notifications.map(TrackedRecord::from), r.value.nextBefore))
            is BtResult.Err -> r
        }

    suspend fun delete(id: String): BtResult<TrackedRecord> =
        when (val r = apiCall(json) { api.deleteTrackedNotification(id) }) {
            is BtResult.Ok -> BtResult.Ok(TrackedRecord.from(r.value.copy(deleted = true)))
            is BtResult.Err -> r
        }

    private companion object {
        const val PAGE_SIZE = 50
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
