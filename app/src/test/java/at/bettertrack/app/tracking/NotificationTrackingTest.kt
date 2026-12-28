package at.bettertrack.app.tracking

import at.bettertrack.app.data.api.BtApi
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** The controller end to end over a real HTTP stack: starting is easy, stopping is what is tested. */
class NotificationTrackingTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var tracking: NotificationTracking

    private val dao = FakeTrackingDao()
    private val storage = MemoryStorage()
    private val platform = FakePlatform()
    private val listener = MutableStateFlow<TrackingListenerHandle?>(null)
    private val service = MutableStateFlow<TrackingServiceHandle?>(null)
    @Volatile private var account: String? = "u1"
    @Volatile private var online = true
    @Volatile private var statusAnswer = MockResponse().setBody("""{"enabled":true,"stored":1,"deleted":0,"lastReceivedAt":null}""")
    @Volatile private var uploadAnswer = MockResponse().setBody("""{"stored":1,"duplicates":0}""")
    private val uploaded = CopyOnWriteArrayList<String>()

    private class MemoryStorage : TrackingStateStorage {
        @Volatile var saved: String? = null
        override fun load() = saved
        override fun save(json: String?, durable: Boolean) { saved = json }
        override fun salt() = "salt"
    }

    private class FakePlatform : TrackingPlatform {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var components = false
        override fun setComponentsEnabled(enabled: Boolean) { components = enabled }
        override fun accessGranted() = false
        override fun startService() { calls += "startService" }
        override fun requestRebind() { calls += "rebind" }
        override fun toggleListener() { calls += "toggle" }
        override fun scheduleWatchdog() { calls += "watchdog" }
        override fun armRestartCheck() { calls += "arm" }
        override fun enqueueUpload() { calls += "enqueueUpload" }
        override fun cancelWatchdog() { calls += "cancelWatchdog" }
        override fun cancelWork() { calls += "cancelWork" }
        override fun clearNotification() { calls += "clearNotification" }
    }

    private class FakeListener(var active: Map<String, RawNotification>) : TrackingListenerHandle {
        val read = CopyOnWriteArrayList<String>()
        @Volatile var unbound = false
        override fun activeKeys() = active.keys.toList()
        override fun read(keys: List<String>, accept: (String, Long) -> Boolean) = keys.map { active.getValue(it) }
            .filter { accept(it.packageName, it.postedAtMs) }.onEach { read += it.key }
        override fun probe() = true
        override fun unbind() { unbound = true }
    }

    private class FakeService : TrackingServiceHandle {
        @Volatile var stopped = false
        @Volatile var reposts = 0
        override fun repost() { reposts++ }
        override fun shutdown() { stopped = true }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "POST" -> uploadAnswer.also { uploaded += request.body.readUtf8() }
                else -> statusAnswer
            }
        }
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tracking = create()
    }

    private fun create(): NotificationTracking {
        val api = Retrofit.Builder().baseUrl(server.url("/api/v1/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build().create(BtApi::class.java)
        return NotificationTracking(
            supported = true, ownPackage = "own.app", repo = TrackingRepository(api, json),
            store = TrackingStateStore(storage), dao = { dao }, salt = storage::salt, platform = platform,
            scope = scope, captureDispatcher = Dispatchers.IO.limitedParallelism(1),
            accountId = { account }, isOnline = { online }, device = { TrackingDeviceDto(model = "M") },
            appLabel = { "Label" }, listener = listener, service = service, nowMs = ::now,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            if (System.nanoTime() > end) fail("Timed out: $what")
            Thread.sleep(10)
        }
    }

    private fun raw(text: String, pkg: String = "com.bank", key: String = "0|$pkg|1|null|1") =
        RawNotification(pkg, key, now(), mapOf("android.text" to text))

    @Volatile private var clockAheadMs = 0L
    private fun now() = System.currentTimeMillis() + clockAheadMs

    /** Connect and wait until the pass over the shade is over. */
    private fun connect(vararg shade: RawNotification): FakeListener {
        val handle = FakeListener(shade.associateBy { it.key })
        listener.value = handle
        tracking.onListenerConnected()
        // The capture thread is serial and uploads go oldest first: once this marker, posted after
        // the pass, was sent and the outbox is empty, the pass and all it captured are done. Found by
        // its own text and never by counting: a row the server has seen stays in the outbox until the
        // answer is back, and several rows can share one upload.
        val marker = "marker-${UUID.randomUUID()}"
        tracking.onPosted(raw(marker, key = "0|com.bank|999|null|1"))
        await("the pass over the shade") { uploaded.any { marker in it } && dao.outbox.isEmpty() }
        return handle
    }

    private fun setUpAndStart() = runBlocking {
        tracking.refreshStatus(0)
        tracking.startSetup()
        tracking.setPicked("com.bank", true)
        tracking.confirmApps()
        tracking.finishSetup()
        assertTrue(tracking.shouldRun())
    }

    @Test
    fun `without the server's yes nothing can be started`() = runBlocking {
        tracking.startSetup()
        tracking.finishSetup()
        assertFalse(tracking.shouldRun())
        assertFalse(platform.components)
        statusAnswer = MockResponse().setResponseCode(404).setBody("""{"error":{"code":"NOT_FOUND","message":"x"}}""")
        tracking.refreshStatus(0)
        assertFalse(tracking.state.value.serverEnabled)
        assertTrue(platform.calls.none { it == "startService" })
    }

    @Test
    fun `a picked notification is stored and sent, an unpicked one never`() {
        setUpAndStart()
        assertTrue(platform.components)
        assertTrue("startService" in platform.calls && "watchdog" in platform.calls)
        assertTrue(tracking.wants("com.bank"))
        assertFalse(tracking.wants("com.chat"))
        tracking.onPosted(raw("Paid"))
        tracking.onPosted(raw("Private", pkg = "com.chat"))
        await("upload") { uploaded.isNotEmpty() && dao.outbox.isEmpty() }
        assertTrue("Paid" in uploaded.single())
        assertTrue(uploaded.none { "Private" in it })
    }

    @Test
    fun `offline the row waits and the reconnect sends it`() {
        setUpAndStart()
        online = false
        tracking.onPosted(raw("Paid"))
        await("parked") { dao.outbox.size == 1 && "enqueueUpload" in platform.calls }
        assertTrue(uploaded.isEmpty())
        online = true
        tracking.onReconnected()
        await("sent") { dao.outbox.isEmpty() && uploaded.size == 1 }
    }

    @Test
    fun `a failed upload survives a new process and is sent by the worker`() = runBlocking {
        setUpAndStart()
        uploadAnswer = MockResponse().setResponseCode(503)
        tracking.onPosted(raw("Paid"))
        await("parked") { "enqueueUpload" in platform.calls }
        assertEquals(1, dao.outbox.size)
        val reborn = create()
        assertTrue(reborn.shouldRun())
        assertTrue("still failing: come back", reborn.uploadFromWorker())
        uploadAnswer = MockResponse().setBody("""{"stored":1,"duplicates":0}""")
        assertFalse(reborn.uploadFromWorker())
        assertTrue(dao.outbox.isEmpty())
    }

    @Test
    fun `connecting reads only the picked apps from the shade`() {
        setUpAndStart()
        val bank = raw("In the shade")
        val chat = raw("Secret", pkg = "com.chat")
        val handle = FakeListener(mapOf(bank.key to bank, chat.key to chat))
        listener.value = handle
        tracking.onListenerConnected()
        await("captured") { uploaded.any { "In the shade" in it } }
        assertEquals(listOf(bank.key), handle.read.toList())
        tracking.onListenerConnected()
        await("second pass") { handle.read.size == 2 }
        Thread.sleep(100)
        assertEquals("no duplicate after a reconnect", 1, uploaded.count { "In the shade" in it })
    }

    @Test
    fun `a reconnect after Android bundled the shade sends nothing twice, deleted records included`() {
        setUpAndStart()
        val shade = (1..4).map { raw("Paid $it", key = "0|com.bank|$it|null|1") }
        shade.forEach { tracking.onPosted(it) }
        await("first uploads") { dao.outbox.isEmpty() && (1..4).all { i -> uploaded.any { "Paid $i" in it } } }
        val bundled = shade.map { it.copy(groupKey = "0|com.bank|g:ranker_group", isClearable = false) }
        val header = raw("", key = "0|com.bank|2147483647|ranker_group|1").copy(isSystemGroupSummary = true)
        connect(*bundled.toTypedArray(), header)
        for (i in 1..4) assertEquals(1, uploaded.count { "Paid $i" in it })
        assertTrue("Android's own header is no record", uploaded.none { "2147483647" in it })
        tracking.onPosted(header)
        connect()
        assertTrue(uploaded.none { "2147483647" in it })
    }

    @Test
    fun `off means off, also for what is still in the shade afterwards`() {
        setUpAndStart()
        tracking.turnOff()
        clockAheadMs += 60_000
        val whileOff = raw("While off", key = "0|com.bank|1|null|1")
        clockAheadMs += 60_000
        tracking.turnOn()
        val after = raw("After", key = "0|com.bank|2|null|1")
        val handle = connect(whileOff, after)
        assertEquals("not even read", listOf(after.key), handle.read.toList())
        assertEquals(1, uploaded.count { "After" in it })

        // "Fix" on the health card while it is on must not move the moment.
        clockAheadMs += 60_000
        tracking.turnOn()
        val missed = after.copy(key = "0|com.bank|3|null|1", extras = mapOf("android.text" to "Missed in a crash"))
        connect(whileOff, after, missed)
        assertEquals(1, uploaded.count { "Missed in a crash" in it })
        assertEquals(1, uploaded.count { "After" in it })
        assertTrue(uploaded.none { "While off" in it })
    }

    @Test
    fun `a new pick starts with the pick, on every later reconnect too`() {
        setUpAndStart()
        clockAheadMs += 60_000
        val before = raw("Before the pick", pkg = "com.chat")
        clockAheadMs += 60_000
        tracking.setPicked("com.chat", true)
        tracking.confirmApps()
        assertTrue(connect(before).read.isEmpty())
        clockAheadMs += 3_600_000
        assertTrue(connect(before).read.isEmpty())
        tracking.onPosted(raw("After the pick", pkg = "com.chat"))
        await("the new one") { uploaded.any { "After the pick" in it } }
        assertTrue(uploaded.none { "Before the pick" in it })

        // Unticked and ticked again: what came in between stays out as well.
        tracking.setPicked("com.chat", false)
        clockAheadMs += 60_000
        val between = raw("In between", pkg = "com.chat", key = "0|com.chat|2|null|1")
        clockAheadMs += 60_000
        tracking.setPicked("com.chat", true)
        assertTrue(connect(before, between).read.isEmpty())
    }

    @Test
    fun `the admin's off on an upload clears and stops everything`() {
        setUpAndStart()
        val svc = FakeService().also { service.value = it }
        uploadAnswer = MockResponse().setResponseCode(403)
            .setBody("""{"error":{"code":"NOTIFICATION_TRACKING_DISABLED","message":"off"}}""")
        tracking.onPosted(raw("Paid"))
        await("stopped") { svc.stopped && !platform.components && "clearNotification" in platform.calls }
        assertTrue(dao.outbox.isEmpty())
        assertTrue(dao.seen.isEmpty())
        assertFalse(tracking.wants("com.bank"))
        assertFalse(trackingEntryVisible(true, true, "u1", tracking.state.value))
        assertEquals("a re-enable finds the picks again", setOf("com.bank"), tracking.state.value.picks)
    }

    @Test
    fun `an unreachable server changes nothing`() = runBlocking {
        setUpAndStart()
        for (answer in listOf(MockResponse().setResponseCode(500), MockResponse().setResponseCode(404).setBody("<html>"))) {
            statusAnswer = answer
            tracking.refreshStatus(0)
            assertTrue(tracking.shouldRun())
            assertEquals(false, tracking.server.value.reachable)
        }
    }

    @Test
    fun `a wipe leaves nothing and nothing can write afterwards`() {
        setUpAndStart()
        online = false
        tracking.onPosted(raw("Paid"))
        await("stored") { dao.outbox.size == 1 }
        tracking.wipe()
        assertTrue(dao.outbox.isEmpty() && dao.seen.isEmpty())
        assertEquals(null, storage.saved)
        assertFalse(platform.components)
        assertTrue("cancelWork" in platform.calls)
        tracking.onPosted(raw("Late"))
        Thread.sleep(100)
        assertTrue(dao.outbox.isEmpty())
    }

    @Test
    fun `another account never inherits the setup`() = runBlocking {
        setUpAndStart()
        account = "u2"
        tracking.refreshStatus(0)
        val s = tracking.state.value
        assertEquals("u2", s.accountId)
        assertTrue(s.picks.isEmpty() && !s.active && s.consentAtMs == 0L)
        assertTrue(dao.outbox.isEmpty())
    }

    @Test
    fun `switching off keeps the setup and still sends what was captured`() {
        setUpAndStart()
        val handle = FakeListener(emptyMap()).also { listener.value = it }
        online = false
        tracking.onPosted(raw("Paid"))
        await("stored") { dao.outbox.size == 1 }
        tracking.turnOff()
        assertTrue(handle.unbound)
        assertFalse(tracking.wants("com.bank"))
        assertTrue("the grant stays", platform.components)
        assertTrue(tracking.state.value.setupDone)
        online = true
        tracking.onReconnected()
        await("sent") { dao.outbox.isEmpty() }
    }

    @Test
    fun `the finance apps are ticked once and never again`() = runBlocking {
        tracking.refreshStatus(0)
        val phone = listOf(InstalledApp("at.erstebank.george", "George", true), InstalledApp("com.chat", "Chat", true))
        tracking.preselect(phone)
        assertTrue("not before the consent", tracking.state.value.picks.isEmpty())
        tracking.startSetup()
        tracking.preselect(emptyList())
        tracking.preselect(phone)
        assertEquals(setOf("at.erstebank.george"), tracking.state.value.picks)
        tracking.setPicked("at.erstebank.george", false)
        tracking.preselect(phone)
        assertTrue(tracking.state.value.picks.isEmpty())
        tracking.setPicked("own.app", true)
        assertTrue(tracking.state.value.picks.isEmpty())
    }

    @Test
    fun `a dismissed notice is put back by the running service`() {
        setUpAndStart()
        val svc = FakeService().also { service.value = it }
        tracking.onRestartSignal()
        assertEquals(1, svc.reposts)
        tracking.turnOff()
        tracking.onRestartSignal()
        assertEquals("not after switching off", 1, svc.reposts)
    }

    // ── The permanent notification's own switch ──────────────────────────────

    @Test
    fun `without the permanent notification the service stops and capturing goes on`() {
        setUpAndStart()
        val handle = connect()
        val svc = FakeService().also { service.value = it }
        val since = tracking.state.value.activeSinceMs
        clockAheadMs += 60_000
        platform.calls.clear()

        tracking.setPermanentNotification(false)
        assertTrue(svc.stopped)
        assertTrue("clearNotification" in platform.calls)
        assertFalse(tracking.shouldHoldService())
        assertTrue(tracking.shouldRun())
        assertFalse("the listener stays", handle.unbound)
        assertTrue(platform.components)
        assertTrue("cancelWatchdog" !in platform.calls && "cancelWork" !in platform.calls)
        assertEquals(since, tracking.state.value.activeSinceMs)
        tracking.onPosted(raw("Paid while it is off"))
        await("capture goes on") { uploaded.any { "Paid while it is off" in it } }

        // Missed in a gap and still in the shade: the reconnect picks it up as before.
        connect(raw("Missed", key = "0|com.bank|7|null|1"))
        assertEquals(1, uploaded.count { "Missed" in it })
    }

    @Test
    fun `nothing starts the service while its notification is off, and everything else still runs`() = runBlocking {
        setUpAndStart()
        tracking.setPermanentNotification(false)
        platform.calls.clear()
        val triggers = mapOf<String, suspend () -> Unit>(
            "app start" to { tracking.onAppStart() },
            "foreground" to { tracking.onForeground() },
            "sign-in" to { tracking.onSignedIn() },
            "boot, update, alarm, dismissed" to { tracking.onRestartSignal() },
            "the Fix buttons" to { tracking.turnOn() },
        )
        for ((what, trigger) in triggers) {
            platform.calls.clear()
            trigger()
            await("$what keeps the watchdog") { "watchdog" in platform.calls }
            assertFalse(what, "startService" in platform.calls)
        }
        platform.calls.clear()
        tracking.watchdog()
        connect()
        assertTrue("startService" !in platform.calls && "cancelWatchdog" !in platform.calls)

        // A service that is somehow still there is not told to show itself again.
        val svc = FakeService().also { service.value = it }
        tracking.onRestartSignal()
        assertEquals(0, svc.reposts)
    }

    @Test
    fun `switching the permanent notification back on starts the service and collects nothing old`() {
        setUpAndStart()
        val since = tracking.state.value.activeSinceMs
        tracking.setPermanentNotification(false)
        clockAheadMs += 60_000
        platform.calls.clear()
        tracking.setPermanentNotification(true)
        assertEquals(listOf("startService"), platform.calls.toList())
        assertTrue(tracking.shouldHoldService())
        assertEquals(since, tracking.state.value.activeSinceMs)
    }

    @Test
    fun `with tracking off the switch is only remembered`() {
        setUpAndStart()
        tracking.turnOff()
        platform.calls.clear()
        tracking.setPermanentNotification(false)
        tracking.setPermanentNotification(true)
        assertFalse("startService" in platform.calls)
        tracking.setPermanentNotification(false)
        tracking.turnOn()
        assertTrue(tracking.shouldRun())
        assertFalse("startService" in platform.calls)
        tracking.turnOff()
        assertFalse("off and on again keeps the choice", tracking.state.value.permanentNotification)
    }

    @Test
    fun `leaving the app arms the restart check only when no service would do it`() {
        tracking.onBackground()
        setUpAndStart()
        tracking.onBackground()
        assertFalse("arm" in platform.calls)
        tracking.setPermanentNotification(false)
        tracking.onBackground()
        assertTrue("arm" in platform.calls)
        platform.calls.clear()
        tracking.turnOff()
        tracking.onBackground()
        assertFalse("arm" in platform.calls)
    }

    @Test
    fun `the choice survives a new process and a sign-out forgets it`() {
        setUpAndStart()
        tracking.setPermanentNotification(false)
        assertFalse(create().shouldHoldService())
        assertTrue(create().shouldRun())
        tracking.wipe()
        assertEquals(null, storage.saved)
        assertTrue(tracking.state.value.permanentNotification)
        assertTrue(create().state.value.permanentNotification)
    }

    @Test
    fun `a state saved before the switch existed has the notification on`() {
        storage.saved = """{"accountId":"u1","serverEnabled":true,"consentAtMs":1,"active":true,"activeSinceMs":5,""" +
            """"setupDone":true,"picks":["com.bank"]}"""
        val updated = create()
        assertTrue(updated.shouldRun() && updated.shouldHoldService())
        assertEquals(5L, updated.state.value.activeSinceMs)
    }
}
