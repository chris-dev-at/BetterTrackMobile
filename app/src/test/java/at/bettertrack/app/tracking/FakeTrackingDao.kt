package at.bettertrack.app.tracking

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal class FakeTrackingDao : TrackingDao {
    val outbox = java.util.concurrent.CopyOnWriteArrayList<TrackingOutboxRow>()
    val seen = java.util.concurrent.ConcurrentHashMap<String, TrackingSeenRow>()
    private var seq = 0L

    override fun insertOutbox(row: TrackingOutboxRow) { outbox += row.copy(seq = ++seq) }
    override fun putSeen(row: TrackingSeenRow) { seen[row.keyHash] = row }
    override fun seen(keyHash: String) = seen[keyHash]
    override fun touchSeen(keyHash: String, nowMs: Long) {
        seen.computeIfPresent(keyHash) { _, r -> r.copy(lastSeenAtMs = nowMs, removedAtMs = null) }
    }
    override fun markRemoved(keyHash: String, nowMs: Long) {
        seen.computeIfPresent(keyHash) { _, r -> if (r.removedAtMs == null) r.copy(removedAtMs = nowMs) else r }
    }
    override fun shownKeyHashes() = seen.values.filter { it.removedAtMs == null }.map { it.keyHash }
    override fun forgetSeenBefore(beforeMs: Long) { seen.values.removeIf { it.lastSeenAtMs < beforeMs } }
    override fun oldest(accountKey: String, limit: Int) =
        outbox.filter { it.accountKey == accountKey }.sortedBy { it.seq }.take(limit)
    override fun outboxRow(clientId: String) = outbox.firstOrNull { it.clientId == clientId }
    override fun deleteOutbox(clientIds: List<String>): Int {
        val before = outbox.size
        outbox.removeIf { it.clientId in clientIds }
        return before - outbox.size
    }
    override fun outboxCount() = outbox.size
    override fun observeOutboxCount(): Flow<Int> = flowOf(outbox.size)
    override fun observeNewest(limit: Int): Flow<List<TrackingOutboxRow>> = flowOf(outbox.toList())
    override fun clearOutbox() { outbox.clear() }
    override fun clearSeen() { seen.clear() }
}
