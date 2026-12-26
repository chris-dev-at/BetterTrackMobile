package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import kotlinx.serialization.json.JsonPrimitive

/**
 * Composing one upload request to the byte.
 *
 * The server's body parser refuses anything over 100 KiB before it looks at a
 * single notification, so a batch is bounded twice: 50 items, and
 * [MAX_BODY_BYTES] of UTF-8. The JSON is assembled from the stored content
 * strings rather than re-encoded, so the size that was measured is the size
 * that is sent.
 */
internal const val MAX_BATCH_ITEMS = 50
internal const val MAX_BODY_BYTES = 80_000

/** One stored content document never exceeds this, so any single item fits a request. */
internal const val MAX_CONTENT_BYTES = 70_000

/** One captured notification waiting for the server. */
internal data class OutboxItem(
    val clientId: String,
    val packageName: String,
    val appLabel: String,
    val postedAtMs: Long,
    val contentJson: String,
)

internal fun OutboxItem.toWireJson(): String = buildString {
    append("{\"clientId\":").append(quoted(clientId))
    append(",\"packageName\":").append(quoted(packageName))
    append(",\"appLabel\":").append(quoted(appLabel))
    append(",\"postedAt\":").append(quoted(isoUtc(postedAtMs) ?: "1970-01-01T00:00:00Z"))
    append(",\"content\":").append(contentJson)
    append('}')
}

internal fun uploadBody(items: List<OutboxItem>, device: TrackingDeviceDto?): String = buildString {
    append('{')
    if (device != null) {
        append("\"device\":")
        append(TrackingJson.encodeToString(TrackingDeviceDto.serializer(), device))
        append(',')
    }
    append("\"notifications\":[")
    items.forEachIndexed { i, item ->
        if (i > 0) append(',')
        append(item.toWireJson())
    }
    append("]}")
}

/**
 * The longest prefix of [items] that fits one request. Never empty for a
 * non-empty input: an item that is too large on its own still goes out alone,
 * because holding it back would block everything behind it.
 */
internal fun takeBatch(
    items: List<OutboxItem>,
    device: TrackingDeviceDto?,
    maxItems: Int = MAX_BATCH_ITEMS,
    maxBytes: Int = MAX_BODY_BYTES,
): List<OutboxItem> {
    if (items.isEmpty()) return emptyList()
    var bytes = uploadBody(emptyList(), device).utf8Size()
    val batch = mutableListOf<OutboxItem>()
    for (item in items) {
        if (batch.size == maxItems) break
        val add = item.toWireJson().utf8Size() + if (batch.isEmpty()) 0 else 1
        if (batch.isNotEmpty() && bytes + add > maxBytes) break
        bytes += add
        batch += item
    }
    return batch
}

/**
 * The content document to store, shrunk to [maxBytes] when it is larger: the
 * leftover extras go first, largest first, then the long texts are cut shorter
 * step by step until it fits.
 */
internal fun encodeWithinLimit(content: TrackedContentDto, maxBytes: Int = MAX_CONTENT_BYTES): String {
    var current = content
    var json = encodeContent(current)
    if (json.utf8Size() <= maxBytes) return json

    val extras = current.extras.orEmpty().toMutableMap()
    val largestFirst = extras.entries.sortedByDescending { it.value.length }.map { it.key }
    for (key in largestFirst) {
        extras.remove(key)
        current = current.copy(extras = extras.toMap().ifEmpty { null })
        json = encodeContent(current)
        if (json.utf8Size() <= maxBytes) return json
    }
    for (cap in SHRINK_CAPS) {
        current = current.capTexts(cap)
        json = encodeContent(current)
        if (json.utf8Size() <= maxBytes) return json
    }
    return json
}

internal fun encodeContent(content: TrackedContentDto): String =
    TrackingJson.encodeToString(TrackedContentDto.serializer(), content)

private val SHRINK_CAPS = listOf(4_000, 2_000, 1_000, 500, 250, 100, 40)

private fun TrackedContentDto.capTexts(cap: Int): TrackedContentDto {
    fun String?.cut() = this?.truncateUtf16(cap)
    return copy(
        title = title.cut(),
        text = text.cut(),
        bigTitle = bigTitle.cut(),
        bigText = bigText.cut(),
        subText = subText.cut(),
        infoText = infoText.cut(),
        summaryText = summaryText.cut(),
        tickerText = tickerText.cut(),
        lines = lines?.map { it.truncateUtf16(cap) },
        messages = messages?.map { it.copy(sender = it.sender.cut(), text = it.text.cut()) },
        actions = actions?.map { it.truncateUtf16(cap) },
    )
}

internal fun String.utf8Size(): Int = toByteArray(Charsets.UTF_8).size

private fun quoted(value: String): String = JsonPrimitive(value).toString()
