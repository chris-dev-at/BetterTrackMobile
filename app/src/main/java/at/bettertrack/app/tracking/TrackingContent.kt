package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.data.api.dto.TrackedMessageDto
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * The pure half of a capture: raw notification fields in, the server's strict
 * content shape out. No Android type is touched here, which is what lets every
 * rule below be a plain JVM test; `TrackingNotificationReader` is the thin layer
 * that fills a [RawNotification] from a `StatusBarNotification`.
 */

/** The server's limits (`content` is validated strictly, so the phone truncates first). */
internal object TrackingLimits {
    const val TEXT = 8_000
    const val SHORT = 500
    const val LINES = 50
    const val MESSAGES = 50
    const val ACTIONS = 10
    const val EXTRA_KEY = 200
    /** Not a server limit: a sane ceiling on how many leftovers one record carries. */
    const val EXTRAS = 100
    const val PACKAGE = 255
    const val LABEL = 200
}

/** One `MessagingStyle` line, already lifted out of its Bundle. */
internal data class RawMessage(val sender: CharSequence?, val text: CharSequence?, val atMs: Long)

/**
 * A notification as the listener saw it. [extras] is the notification's extras
 * bundle flattened to a map; its values are untyped on purpose, and
 * [mapTrackedContent] is the only place that decides which of them are text.
 */
internal data class RawNotification(
    val packageName: String,
    val key: String,
    val postedAtMs: Long,
    val extras: Map<String, Any?> = emptyMap(),
    val messages: List<RawMessage> = emptyList(),
    val actions: List<CharSequence?> = emptyList(),
    val tickerText: CharSequence? = null,
    val category: String? = null,
    val channelId: String? = null,
    val groupKey: String? = null,
    val isOngoing: Boolean = false,
    val isClearable: Boolean = false,
    val isGroupSummary: Boolean = false,
    /** The bundle header Android itself puts over four or more loose notifications. */
    val isSystemGroupSummary: Boolean = false,
)

/** `Notification.FLAG_AUTOGROUP_SUMMARY`, hidden in the SDK. */
private const val FLAG_AUTOGROUP_SUMMARY = 0x400

/**
 * Android bundles an app's loose notifications under a header of its own making.
 * It carries no text and nobody sent it, so it is not a record. A summary the app
 * posted itself has neither mark and is captured like anything else.
 */
internal fun isSystemGroupSummary(tag: String?, flags: Int): Boolean =
    flags and FLAG_AUTOGROUP_SUMMARY != 0 ||
        tag == "ranker_group" ||
        // Android 15/16 split the bundle by section: `Aggregate_…`, with or without
        // the `user|package|g:` in front of it.
        tag != null && (tag.startsWith("Aggregate_") || "|g:Aggregate_" in tag)

internal object ExtraKeys {
    const val TITLE = "android.title"
    const val TEXT = "android.text"
    const val BIG_TITLE = "android.title.big"
    const val BIG_TEXT = "android.bigText"
    const val SUB_TEXT = "android.subText"
    const val INFO_TEXT = "android.infoText"
    const val SUMMARY_TEXT = "android.summaryText"
    const val TEXT_LINES = "android.textLines"
    const val TEMPLATE = "android.template"
    const val MESSAGES = "android.messages"
    const val HISTORIC_MESSAGES = "android.messages.historic"

    /** Carried by a named field, so never repeated under `extras`. */
    val MAPPED = setOf(
        TITLE, TEXT, BIG_TITLE, BIG_TEXT, SUB_TEXT, INFO_TEXT, SUMMARY_TEXT,
        TEXT_LINES, TEMPLATE, MESSAGES, HISTORIC_MESSAGES,
    )

    /**
     * Pictures and other heavy objects. They are never even read out of the
     * Bundle: on Android 13+ reading a key is what unparcels it.
     */
    val NEVER_READ = setOf(
        "android.largeIcon", "android.largeIcon.big", "android.picture", "android.pictureIcon",
        "android.icon", "android.appInfo", "android.mediaSession", "android.backgroundImageUri",
        "android.wearable.EXTENSIONS", "android.car.EXTENSIONS", "android.people.list",
        "android.messagingUser", "android.contains.customView", "android.verificationIcon",
        "android.conversationIcon", "android.answerIntent", "android.declineIntent",
        "android.hangUpIntent", "android.callPerson",
    )
}

/** Canonical JSON for captured content: absent fields stay absent. */
internal val TrackingJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = false
}

internal fun mapTrackedContent(raw: RawNotification, isUpdate: Boolean = false): TrackedContentDto {
    fun text(key: String) = (raw.extras[key] as? CharSequence).clean(TrackingLimits.TEXT)
    val lines = (raw.extras[ExtraKeys.TEXT_LINES] as? Array<*>).orEmpty()
        .mapNotNull { (it as? CharSequence).clean(TrackingLimits.TEXT) }
        // InboxStyle appends, so the newest lines are the last ones.
        .takeLast(TrackingLimits.LINES)
    val messages = raw.messages
        .map {
            TrackedMessageDto(
                sender = it.sender.clean(TrackingLimits.SHORT),
                text = it.text.clean(TrackingLimits.TEXT),
                at = isoUtc(it.atMs),
            )
        }
        .filter { it.sender != null || it.text != null }
        .takeLast(TrackingLimits.MESSAGES)
    val actions = raw.actions
        .mapNotNull { it.clean(TrackingLimits.SHORT) }
        .take(TrackingLimits.ACTIONS)
    return TrackedContentDto(
        title = text(ExtraKeys.TITLE),
        text = text(ExtraKeys.TEXT),
        bigTitle = text(ExtraKeys.BIG_TITLE),
        bigText = text(ExtraKeys.BIG_TEXT),
        subText = text(ExtraKeys.SUB_TEXT),
        infoText = text(ExtraKeys.INFO_TEXT),
        summaryText = text(ExtraKeys.SUMMARY_TEXT),
        tickerText = raw.tickerText.clean(TrackingLimits.TEXT),
        lines = lines.ifEmpty { null },
        messages = messages.ifEmpty { null },
        actions = actions.ifEmpty { null },
        template = (raw.extras[ExtraKeys.TEMPLATE] as? CharSequence).clean(TrackingLimits.SHORT),
        category = raw.category.clean(TrackingLimits.SHORT),
        channelId = raw.channelId.clean(TrackingLimits.SHORT),
        groupKey = raw.groupKey.clean(TrackingLimits.SHORT),
        notificationKey = raw.key.clean(TrackingLimits.SHORT),
        isOngoing = raw.isOngoing,
        isClearable = raw.isClearable,
        isGroupSummary = raw.isGroupSummary,
        isUpdate = isUpdate,
        extras = leftoverExtras(raw.extras).ifEmpty { null },
    )
}

/**
 * What the user sees, and nothing else: the identity of a capture for telling a
 * re-post from an update.
 *
 * Everything around it moves without anyone posting anything. Android rewrites the
 * group key when it bundles four or more notifications, flags follow the shade's
 * state, extras carry timestamps. Hashing those stored the same message again on
 * every reconnect, and brought records back that the user had deleted.
 */
internal fun visibleContent(content: TrackedContentDto): TrackedContentDto = TrackedContentDto(
    title = content.title,
    text = content.text,
    bigTitle = content.bigTitle,
    bigText = content.bigText,
    subText = content.subText,
    infoText = content.infoText,
    summaryText = content.summaryText,
    lines = content.lines,
    messages = content.messages,
    actions = content.actions,
)

/** Primitives and text only; anything else is dropped, never `toString()`ed. */
private fun leftoverExtras(extras: Map<String, Any?>): Map<String, String> =
    extras.entries.asSequence()
        .filter { (key, _) ->
            key.isNotBlank() && key.length <= TrackingLimits.EXTRA_KEY &&
                key !in ExtraKeys.MAPPED && key !in ExtraKeys.NEVER_READ && '\u0000' !in key
        }
        .mapNotNull { (key, value) ->
            val plain: CharSequence? = when (value) {
                is CharSequence -> value
                is Boolean, is Int, is Long, is Short, is Byte, is Float, is Double, is Char -> value.toString()
                else -> null
            }
            plain.clean(TrackingLimits.TEXT)?.let { key to it }
        }
        .sortedBy { it.first }
        .take(TrackingLimits.EXTRAS)
        .toMap()

/**
 * Text as the server accepts it: no NUL (its database cannot store one), at most
 * [max] UTF-16 units without cutting a surrogate pair, and null instead of blank.
 */
internal fun CharSequence?.clean(max: Int): String? {
    // `toString()` drops the spans of a styled text along with the wrapper.
    val plain = this?.toString()?.replace("\u0000", "") ?: return null
    if (plain.isBlank()) return null
    return plain.truncateUtf16(max)
}

internal fun String.truncateUtf16(max: Int): String = when {
    length <= max -> this
    max <= 0 -> ""
    this[max - 1].isHighSurrogate() -> substring(0, max - 1)
    else -> substring(0, max)
}

/** ISO-8601 UTC with `Z`, or null for a timestamp no real notification carries. */
internal fun isoUtc(epochMs: Long): String? =
    if (epochMs in 1L until MAX_PLAUSIBLE_MS) Instant.ofEpochMilli(epochMs).toString() else null

/** 2100-01-01: past it `Instant` would eventually print a five-digit year. */
private const val MAX_PLAUSIBLE_MS = 4_102_444_800_000L
