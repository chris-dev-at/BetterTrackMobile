package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.dto.TrackedContentDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingCaptureEngineTest {

    private val dao = FakeTrackingDao()
    private var now = 1_760_000_000_000L
    private var salt = "salt"
    private val engine = TrackingCaptureEngine(RoomTrackingCaptureStore { dao }, { salt }, { now })

    private fun n(text: String, key: String = "0|com.bank|1|null|10001") =
        RawNotification("com.bank", key, now, extras = mapOf("android.text" to text))

    private fun updates() = dao.outbox.map {
        TrackingJson.decodeFromString(TrackedContentDto.serializer(), it.contentJson).isUpdate
    }

    @Test
    fun `an exact re-post is dropped, a changed one is an update`() {
        assertTrue(engine.capture(n("a"), "u1", "Bank"))
        assertFalse(engine.capture(n("a"), "u1", "Bank"))
        assertTrue(engine.capture(n("b"), "u1", "Bank"))
        assertTrue("back to the first text is a change again", engine.capture(n("a"), "u1", "Bank"))
        assertEquals(listOf(false, true, true), updates())
        assertEquals(3, dao.outbox.map { it.clientId }.toSet().size)
    }

    @Test
    fun `what Android changes around the text is not an update`() {
        val posted = n("Paid 5").copy(groupKey = "0|com.bank|g:own", isClearable = true, category = "msg")
        assertTrue(engine.capture(posted, "u1", "Bank"))
        // The fourth notification arrives and Android bundles them.
        val bundled = posted.copy(
            groupKey = "0|com.bank|g:ranker_group", isClearable = false, isOngoing = true, isGroupSummary = true,
            category = "status", channelId = "other", tickerText = "tick",
            extras = posted.extras + mapOf("android.template" to "X", "android.showWhen" to true, "counter" to 7),
        )
        assertFalse("live", engine.capture(bundled, "u1", "Bank"))
        now += 60_000
        engine.reconcileShown(listOf(posted.key), "u1")
        assertFalse("after a reconnect", engine.capture(bundled, "u1", "Bank"))
        assertTrue(engine.capture(bundled.copy(extras = bundled.extras + ("android.text" to "Paid 6")), "u1", "Bank"))
        assertEquals(listOf(false, true), updates())
        assertTrue("still uploaded in full", "ranker_group" in dao.outbox.last().contentJson)
        assertTrue("counter" in dao.outbox.last().contentJson)
    }

    @Test
    fun `every visible field makes an update`() {
        val base = n("a")
        engine.capture(base, "u1", "Bank")
        val fields = listOf(
            "android.title", "android.title.big", "android.bigText", "android.subText", "android.infoText", "android.summaryText",
        )
        for (field in fields) {
            assertTrue(field, engine.capture(base.copy(extras = base.extras + (field to "new")), "u1", "Bank"))
        }
        assertTrue(engine.capture(base.copy(extras = base.extras + ("android.textLines" to arrayOf<CharSequence>("l"))), "u1", "Bank"))
        assertTrue(engine.capture(base.copy(messages = listOf(RawMessage("s", "m", 5))), "u1", "Bank"))
        assertTrue(engine.capture(base.copy(actions = listOf("Reply")), "u1", "Bank"))
    }

    @Test
    fun `the same words after the notification was gone are a new event`() {
        engine.capture(n("Paid 5"), "u1", "Bank")
        engine.removed("0|com.bank|1|null|10001", "u1")
        now += 2_000
        assertFalse("cancel and re-post within the grace is the same one", engine.capture(n("Paid 5"), "u1", "Bank"))
        engine.removed("0|com.bank|1|null|10001", "u1")
        now += REPOST_GRACE_MS + 1
        assertTrue(engine.capture(n("Paid 5"), "u1", "Bank"))
        assertEquals(listOf(false, false), updates())
    }

    @Test
    fun `a reconnect captures only what is new and forgets what was dismissed`() {
        engine.capture(n("a", "k1"), "u1", "Bank")
        engine.capture(n("b", "k2"), "u1", "Bank")
        now += 60_000
        engine.reconcileShown(listOf("k1"), "u1")
        assertFalse("still in the shade", engine.capture(n("a", "k1"), "u1", "Bank"))
        now += REPOST_GRACE_MS + 1
        assertTrue("dismissed meanwhile, so this is a new one", engine.capture(n("b", "k2"), "u1", "Bank"))
    }

    @Test
    fun `the memory holds salted hashes only and is forgotten in time`() {
        engine.capture(n("TAN 123456"), "u1", "Bank")
        val row = dao.seen.values.single()
        assertEquals(64, row.keyHash.length)
        assertEquals(64, row.contentHash.length)
        val other = FakeTrackingDao()
        TrackingCaptureEngine(RoomTrackingCaptureStore { other }, { "other" }, { now }).capture(n("TAN 123456"), "u1", "Bank")
        assertNotEquals(row.contentHash, other.seen.values.single().contentHash)

        now += SEEN_RETENTION_MS + 1
        engine.forgetOld()
        assertTrue(dao.seen.isEmpty())
    }

    @Test
    fun `a missing label falls back to the package, a broken time to now`() {
        engine.capture(n("a").copy(postedAtMs = 0), "u1", " ")
        assertEquals("com.bank", dao.outbox.single().appLabel)
        assertEquals(now, dao.outbox.single().postedAtMs)
        assertEquals("u1", dao.outbox.single().accountKey)
    }
}
