package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.dto.TrackedContentDto
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mapping, truncation and request sizing: what the strict server schema accepts. */
class TrackingContentTest {

    private fun raw(extras: Map<String, Any?> = emptyMap(), messages: List<RawMessage> = emptyList()) =
        RawNotification(
            packageName = "com.bank.app", key = "0|com.bank.app|7|tag|10123", postedAtMs = 1_760_000_000_000L,
            extras = extras, messages = messages,
        )

    @Test
    fun `every named field lands where the server expects it`() {
        val c = mapTrackedContent(
            raw(
                mapOf(
                    "android.title" to "Card payment",
                    "android.text" to StringBuilder("EUR 12.50"),
                    "android.title.big" to "Big",
                    "android.bigText" to "Long",
                    "android.subText" to "Sub",
                    "android.infoText" to "Info",
                    "android.summaryText" to "Sum",
                    "android.textLines" to arrayOf<CharSequence>("one", "two"),
                    "android.template" to "android.app.Notification\$InboxStyle",
                ),
                listOf(RawMessage("Bank", "Hello", 1_760_000_000_000L), RawMessage(null, null, 0)),
            ).copy(
                actions = listOf("Reply", null, "Open"), tickerText = "tick", category = "msg",
                channelId = "ch", groupKey = "g", isOngoing = true,
            ),
            isUpdate = true,
        )
        assertEquals("Card payment", c.title)
        assertEquals("EUR 12.50", c.text)
        assertEquals(listOf("Big", "Long", "Sub", "Info", "Sum", "tick"),
            listOf(c.bigTitle, c.bigText, c.subText, c.infoText, c.summaryText, c.tickerText))
        assertEquals(listOf("one", "two"), c.lines)
        assertEquals(1, c.messages!!.size)
        assertEquals("2025-10-09T08:53:20Z", c.messages!![0].at)
        assertEquals(listOf("Reply", "Open"), c.actions)
        assertEquals("android.app.Notification\$InboxStyle", c.template)
        assertEquals("0|com.bank.app|7|tag|10123", c.notificationKey)
        assertEquals(true, c.isOngoing)
        assertEquals(true, c.isUpdate)
        assertNull("mapped keys are not repeated under extras", c.extras)
    }

    @Test
    fun `extras keep primitives and text and never stringify an object`() {
        val parcelable = object { override fun toString(): String = error("must not be called") }
        val c = mapTrackedContent(
            raw(
                mapOf(
                    "amount" to 12, "flag" to true, "note" to "hi", "ratio" to 1.5,
                    "object" to parcelable, "bytes" to ByteArray(3), "none" to null, "blank" to " ",
                    "android.largeIcon" to "x", "k".repeat(201) to "too long a key",
                ),
            ),
        )
        assertEquals(mapOf("amount" to "12", "flag" to "true", "note" to "hi", "ratio" to "1.5"), c.extras)
    }

    @Test
    fun `everything is cut to the server's limits`() {
        val long = "x".repeat(9_000)
        val c = mapTrackedContent(
            raw(
                mapOf(
                    "android.title" to long, "extra" to long,
                    "android.textLines" to Array<CharSequence>(60) { "line $it" },
                ),
                List(60) { RawMessage(long, long, 5) },
            ).copy(actions = List(12) { long }, category = long),
        )
        assertEquals(8_000, c.title!!.length)
        assertEquals(8_000, c.extras!!.getValue("extra").length)
        assertEquals(50, c.lines!!.size)
        assertEquals("the newest lines survive", "line 59", c.lines!!.last())
        assertEquals(50, c.messages!!.size)
        assertEquals(500, c.messages!![0].sender!!.length)
        assertEquals(8_000, c.messages!![0].text!!.length)
        assertEquals(10, c.actions!!.size)
        assertEquals(500, c.actions!![0].length)
        assertEquals(500, c.category!!.length)
    }

    @Test
    fun `text is never cut through an emoji and never carries a NUL`() {
        assertEquals("ab", "ab😀".truncateUtf16(3))
        assertEquals("ab😀", "ab😀c".truncateUtf16(4))
        assertEquals("ab", "a\u0000b".clean(10))
        assertNull("\u0000 ".clean(10))
    }

    @Test
    fun `an implausible timestamp is null, a real one is UTC`() {
        assertNull(isoUtc(0))
        assertNull(isoUtc(-5))
        assertNull(isoUtc(Long.MAX_VALUE))
        assertTrue(isoUtc(1_760_000_000_123L)!!.endsWith(".123Z"))
    }

    // ── Sizing ───────────────────────────────────────────────────────────────

    private fun item(id: Int, bytes: Int = 10) =
        OutboxItem("id-$id", "com.bank.app", "Bank", 1_760_000_000_000L, "{\"text\":\"${"y".repeat(bytes)}\"}")

    @Test
    fun `an oversized record loses extras first, then text`() {
        val withExtras = TrackedContentDto(
            text = "keep me",
            extras = (1..20).associate { "k$it" to "e".repeat(8_000) } + ("small" to "s"),
        )
        val shrunk = TrackingJson.decodeFromString(TrackedContentDto.serializer(), encodeWithinLimit(withExtras))
        assertEquals("keep me", shrunk.text)
        assertEquals("the small extra survives, the largest went first", "s", shrunk.extras!!["small"])

        val textOnly = TrackedContentDto(title = "T", lines = List(50) { "€".repeat(8_000) })
        val json = encodeWithinLimit(textOnly)
        assertTrue(json.utf8Size() <= MAX_CONTENT_BYTES)
        assertEquals(50, TrackingJson.decodeFromString(TrackedContentDto.serializer(), json).lines!!.size)
    }

    @Test
    fun `the largest possible record always fits one request`() {
        // Control characters are the worst case: one character, six bytes of JSON.
        val worst = "\u0001".repeat(8_000)
        val content = mapTrackedContent(
            raw(
                mapOf("android.title" to worst, "android.textLines" to Array<CharSequence>(50) { worst }) +
                    (1..100).associate { "k$it" to worst },
                List(50) { RawMessage(worst, worst, 1_760_000_000_000L) },
            ).copy(actions = List(10) { worst }, tickerText = worst),
        )
        val item = OutboxItem("a".repeat(36), "p".repeat(255), "ü".repeat(200), 1, encodeWithinLimit(content))
        val device = TrackingDeviceDto("m".repeat(500), "m".repeat(500), "a", "b", "de-AT")
        assertTrue(uploadBody(listOf(item), device).utf8Size() <= MAX_BODY_BYTES)
    }

    @Test
    fun `a batch is bounded by count`() {
        assertEquals(50, takeBatch(List(70) { item(it) }, null).size)
        assertTrue(takeBatch(emptyList(), null).isEmpty())
    }

    @Test
    fun `a batch is bounded by its real UTF-8 size`() {
        val items = List(10) { item(it, bytes = 30_000) }
        val batch = takeBatch(items, null)
        assertEquals(2, batch.size)
        assertTrue(uploadBody(batch, null).utf8Size() <= MAX_BODY_BYTES)
        assertEquals("one that never fits still goes out alone", 1, takeBatch(listOf(item(1, 200_000)), null).size)
    }

    @Test
    fun `the body is the exact wire shape`() {
        val nasty = item(1).copy(appLabel = "Bank \"A\" \\ \n")
        val body = Json.parseToJsonElement(uploadBody(listOf(nasty), TrackingDeviceDto(model = "M"))).jsonObject
        assertEquals(setOf("device", "notifications"), body.keys)
        val sent = body.getValue("notifications").jsonArray.single().jsonObject
        assertEquals(setOf("clientId", "packageName", "appLabel", "postedAt", "content"), sent.keys)
        assertEquals("Bank \"A\" \\ \n", sent.getValue("appLabel").jsonPrimitive.content)
        assertEquals("2025-10-09T08:53:20Z", sent.getValue("postedAt").jsonPrimitive.content)
        assertFalse(uploadBody(listOf(nasty), null).contains("device"))
    }
}
