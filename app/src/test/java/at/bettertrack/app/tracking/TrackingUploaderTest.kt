package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.BtResult
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import at.bettertrack.app.data.api.dto.TrackingUploadResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingUploaderTest {

    private val rows = mutableListOf<OutboxItem>()
    private var account: String? = "u1"
    private var device: TrackingDeviceDto? = TrackingDeviceDto(model = "M")
    private val bodies = mutableListOf<String>()
    private var answer: (String) -> BtResult<TrackingUploadResponse> = { ok }

    private val ok = BtResult.Ok(TrackingUploadResponse(1, 0))
    private fun err(status: Int, code: String = "X") = BtResult.Err(BtApiError(httpStatus = status, code = code))

    private val outbox = object : TrackingOutbox {
        override suspend fun oldest(accountKey: String, limit: Int) = rows.take(limit)
        override suspend fun delete(clientIds: List<String>): Int {
            val before = rows.size
            rows.removeAll { it.clientId in clientIds }
            return before - rows.size
        }
    }
    private val uploader = TrackingUploader(outbox, { account }, { device }, { bodies += it; answer(it) })

    private fun fill(n: Int) = repeat(n) { rows += OutboxItem("id-$it", "com.bank", "Bank", 1L, "{}") }
    private fun String.items() = Regex("clientId").findAll(this).count()

    @Test
    fun `drains everything oldest first in batches of 50`() = runBlocking {
        fill(120)
        assertEquals(TrackingDrain.Done(uploaded = 120, refused = 0), uploader.drain())
        assertEquals(listOf(50, 50, 20), bodies.map { it.items() })
        assertTrue(bodies[0].indexOf("id-0") < bodies[0].indexOf("id-49"))
        assertTrue(rows.isEmpty())
    }

    @Test
    fun `offline, a server error, a rate limit and a refused token keep every row`() = runBlocking {
        for (status in listOf(0, 500, 503, 429, 401, 403, 404)) {
            rows.clear(); bodies.clear(); fill(3)
            answer = { err(status) }
            assertTrue("$status", uploader.drain() is TrackingDrain.Retry)
            assertEquals("$status", 3, rows.size)
            assertEquals("$status asks once", 1, bodies.size)
        }
        answer = { ok }
        assertEquals(TrackingDrain.Done(3, 0), uploader.drain())
    }

    @Test
    fun `a refused batch goes out one by one and loses only the bad item`() = runBlocking {
        fill(5)
        answer = { if ("id-2\"" in it) err(400) else ok }
        assertEquals(TrackingDrain.Done(uploaded = 4, refused = 1), uploader.drain())
        assertTrue(rows.isEmpty())
        // The batch, five singles, and the bad one once more without the device block.
        assertEquals(listOf(5, 1, 1, 1, 1, 1, 1), bodies.map { it.items() })
        assertTrue(bodies.count { "device" !in it } == 1)
    }

    @Test
    fun `a refused device block does not cost a single notification`() = runBlocking {
        fill(3)
        answer = { if ("device" in it) err(400) else ok }
        assertEquals(TrackingDrain.Done(uploaded = 3, refused = 0), uploader.drain())
    }

    @Test
    fun `losing the network half-way through the singles keeps the rest`() = runBlocking {
        fill(4)
        device = null
        answer = { body -> if (body.items() > 1) err(400) else if ("id-1\"" in body) err(0) else ok }
        assertTrue(uploader.drain() is TrackingDrain.Retry)
        assertEquals(listOf("id-1", "id-2", "id-3"), rows.map { it.clientId })
    }

    @Test
    fun `switched off by the admin stops at once`() = runBlocking {
        fill(60)
        answer = { err(403, CODE_TRACKING_DISABLED) }
        assertEquals(TrackingDrain.Disabled("u1"), uploader.drain())
        assertEquals(1, bodies.size)
    }

    @Test
    fun `nothing is sent without an identified account, or after it changed`() = runBlocking {
        fill(60)
        account = null
        assertEquals(TrackingDrain.NoSession, uploader.drain())
        account = ""
        assertEquals(TrackingDrain.NoSession, uploader.drain())
        assertTrue(bodies.isEmpty())
        account = "u1"
        answer = { account = "u2"; ok }
        assertEquals(TrackingDrain.NoSession, uploader.drain())
        assertEquals(1, bodies.size)
    }

    @Test
    fun `deleting a waiting row says whether it was still here`() = runBlocking {
        fill(1)
        assertTrue(uploader.deleteUnsent("id-0"))
        assertEquals(false, uploader.deleteUnsent("id-0"))
    }
}
