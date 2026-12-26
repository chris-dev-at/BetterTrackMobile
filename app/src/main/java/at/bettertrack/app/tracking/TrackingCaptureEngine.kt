package at.bettertrack.app.tracking

import java.security.MessageDigest
import java.util.UUID

/** How long a hash is remembered after its notification was last seen. */
internal const val SEEN_RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000

/**
 * Many apps update a notification by cancelling it and posting it again. Within
 * this window that still counts as the same notification; after it, the same
 * words are a new event (two identical payments a minute apart are two payments).
 */
internal const val REPOST_GRACE_MS: Long = 10_000L

/** The dedupe memory and the outbox, as the engine needs them. Room behind it in the app. */
internal interface TrackingCaptureStore {
    fun seen(keyHash: String): TrackingSeenRow?
    fun touch(keyHash: String, nowMs: Long)
    fun record(row: TrackingOutboxRow, seen: TrackingSeenRow)
    fun markRemoved(keyHash: String, nowMs: Long)
    fun shownKeyHashes(): List<String>
    fun forgetBefore(beforeMs: Long)
}

internal class RoomTrackingCaptureStore(private val dao: () -> TrackingDao) : TrackingCaptureStore {
    override fun seen(keyHash: String) = dao().seen(keyHash)
    override fun touch(keyHash: String, nowMs: Long) = dao().touchSeen(keyHash, nowMs)
    override fun record(row: TrackingOutboxRow, seen: TrackingSeenRow) = dao().record(row, seen)
    override fun markRemoved(keyHash: String, nowMs: Long) = dao().markRemoved(keyHash, nowMs)
    override fun shownKeyHashes() = dao().shownKeyHashes()
    override fun forgetBefore(beforeMs: Long) = dao().forgetSeenBefore(beforeMs)
}

/**
 * Decides whether a notification is new, an update or a re-post, and writes the
 * outbox row. Not thread-safe by itself: the controller calls it from one thread.
 */
internal class TrackingCaptureEngine(
    private val store: TrackingCaptureStore,
    private val salt: () -> String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** True when a row was written, false for an exact re-post. */
    fun capture(raw: RawNotification, accountKey: String, appLabel: String?): Boolean {
        val now = nowMs()
        val keyHash = hash(accountKey, raw.key)
        val seen = store.seen(keyHash)
        val stillShown = seen != null && (seen.removedAtMs == null || now - seen.removedAtMs < REPOST_GRACE_MS)
        val contentHash = hash(accountKey, encodeContent(visibleContent(mapTrackedContent(raw))))
        if (stillShown && seen?.contentHash == contentHash) {
            store.touch(keyHash, now)
            return false
        }
        store.record(
            TrackingOutboxRow(
                clientId = newId(),
                accountKey = accountKey,
                packageName = raw.packageName.truncateUtf16(TrackingLimits.PACKAGE),
                appLabel = appLabel.clean(TrackingLimits.LABEL)
                    ?: raw.packageName.truncateUtf16(TrackingLimits.LABEL),
                postedAtMs = if (isoUtc(raw.postedAtMs) != null) raw.postedAtMs else now,
                contentJson = encodeWithinLimit(mapTrackedContent(raw, isUpdate = stillShown)),
                createdAtMs = now,
            ),
            TrackingSeenRow(keyHash = keyHash, contentHash = contentHash, lastSeenAtMs = now),
        )
        return true
    }

    fun removed(key: String, accountKey: String) = store.markRemoved(hash(accountKey, key), nowMs())

    /**
     * The listener was away and is back: whatever was dismissed meanwhile is no
     * longer shown, so the same words arriving later count as new again.
     */
    fun reconcileShown(activeKeys: Collection<String>, accountKey: String) {
        val active = activeKeys.mapTo(HashSet()) { hash(accountKey, it) }
        val now = nowMs()
        store.shownKeyHashes().forEach { if (it !in active) store.markRemoved(it, now) }
    }

    fun forgetOld() = store.forgetBefore(nowMs() - SEEN_RETENTION_MS)

    /** Salted per install: a TAN is six digits, and a bare hash of one is a lookup table away. */
    private fun hash(accountKey: String, value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt().toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(accountKey.toByteArray(Charsets.UTF_8))
        digest.update(0)
        return digest.digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
