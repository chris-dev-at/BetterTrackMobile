package at.bettertrack.app.tracking

import android.util.Log
import at.bettertrack.app.data.api.BtApiError
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import at.bettertrack.app.data.api.dto.TrackingStatusResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The last answer to "is the server there, and what does it hold?". Not persisted. */
internal data class TrackingServerInfo(
    val checking: Boolean = false,
    /** null until the first answer of this process. */
    val reachable: Boolean? = null,
    val status: TrackingStatusResponse? = null,
    val error: BtApiError? = null,
)

/**
 * Notification tracking (beta), end to end: the per-account gate, the setup's
 * state, capturing, the outbox and keeping the whole thing alive.
 *
 * Everything that happens to it goes through here, because the hard part is not
 * capturing but STOPPING: a sign-out, an account switch, the admin's switch and
 * the user's own must each leave nothing running, whichever system callback
 * happens to be in flight. [trackingShouldRun] is the one condition, and every
 * path re-reads it under [dataLock] before it writes.
 */
internal class NotificationTracking(
    private val supported: Boolean,
    private val ownPackage: String,
    private val repo: TrackingRepository,
    private val store: TrackingStateStore,
    private val dao: () -> TrackingDao,
    private val salt: () -> String,
    private val platform: TrackingPlatform,
    private val scope: CoroutineScope,
    /** Runs captures one after another: a parallelism-1 IO dispatcher. */
    private val captureDispatcher: CoroutineDispatcher,
    /** The signed-in user's id, or null when nobody (or nobody identified) is. */
    private val accountId: () -> String?,
    private val isOnline: () -> Boolean,
    private val device: () -> TrackingDeviceDto?,
    private val appLabel: (String) -> String?,
    private val listener: StateFlow<TrackingListenerHandle?> = TrackingRuntime.listener,
    private val service: StateFlow<TrackingServiceHandle?> = TrackingRuntime.service,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val state: StateFlow<TrackingState> get() = store.state

    private val _server = MutableStateFlow(TrackingServerInfo())
    val server: StateFlow<TrackingServerInfo> = _server.asStateFlow()

    private val _uploads = MutableStateFlow(0)
    /** Ticks after every stored batch, so an open record list can fetch the new rows. */
    val uploads: StateFlow<Int> = _uploads.asStateFlow()

    val records = TrackingRecords(repo)

    /** Held while capture rows are written and while they are wiped: never both. */
    private val dataLock = Any()

    private val engine = TrackingCaptureEngine(RoomTrackingCaptureStore(dao), salt, nowMs)

    private val uploader = TrackingUploader(
        outbox = object : TrackingOutbox {
            override suspend fun oldest(accountKey: String, limit: Int) = withContext(captureDispatcher) {
                dao().oldest(accountKey, limit).map {
                    OutboxItem(it.clientId, it.packageName, it.appLabel, it.postedAtMs, it.contentJson)
                }
            }

            override suspend fun delete(clientIds: List<String>) =
                withContext(captureDispatcher) { dao().deleteOutbox(clientIds) }
        },
        account = accountId,
        device = device,
        send = repo::upload,
        onUploaded = { _uploads.update { it + 1 } },
    )

    private val statusMutex = Mutex()
    private val livenessMutex = Mutex()
    private var lastStatusAtMs = 0L

    @Volatile
    private var lastUploadFailureAtMs = 0L

    /** Conflated: notifications arriving during an upload share the next one. */
    private val kicks = Channel<Unit>(Channel.CONFLATED)

    init {
        if (supported) {
            scope.launch {
                for (kick in kicks) {
                    guarded("upload") { flushNow() }
                }
            }
        }
    }

    fun shouldRun(): Boolean = trackingShouldRun(supported, store.now)

    /** Asked by the service itself too: a start on its way when the user switched it off must end there. */
    fun shouldHoldService(): Boolean = trackingShouldHoldService(supported, store.now)

    // ── Lifecycle triggers ───────────────────────────────────────────────────

    /** Process start (any reason: the user, boot, an update, a worker). */
    fun onAppStart() {
        if (!supported) return
        if (shouldRun()) resume("app start") else kickIfSetUp()
    }

    /** The app came to the foreground. */
    fun onForeground() {
        if (!supported) return
        if (shouldRun()) resume("foreground") else kickIfSetUp()
        scope.launch { guarded("status") { refreshStatus(minAgeMs = FOREGROUND_STATUS_AGE_MS) } }
    }

    /**
     * The app left the foreground. With the service running, a swipe from recents
     * reaches its onTaskRemoved, which arms an alarm. Android calls that for started
     * services only, never for the listener, so without the service the alarm is
     * armed here, before the swipe can happen.
     */
    fun onBackground() {
        if (shouldRun() && !shouldHoldService()) platform.armRestartCheck()
    }

    fun onSignedIn() {
        if (!supported) return
        scope.launch {
            guarded("status") { refreshStatus(minAgeMs = 0L) }
            if (shouldRun()) resume("signed in") else kickIfSetUp()
        }
    }

    fun onReconnected() {
        if (!supported) return
        lastUploadFailureAtMs = 0L
        kickIfSetUp()
    }

    /** Boot, app update, the restart alarm, the swiped-away notification. */
    fun onRestartSignal() {
        if (shouldRun()) resume("restart signal")
    }

    /** Switched off, but what was captured before is still owed to the server. */
    private fun kickIfSetUp() {
        if (store.now.consentAtMs > 0L) kicks.trySend(Unit)
    }

    /** Bring every part back. Safe to call at any time and as often as anyone likes. */
    private fun resume(reason: String) {
        Log.i(TAG, "Resuming ($reason).")
        platform.setComponentsEnabled(true)
        ensureService()
        platform.scheduleWatchdog()
        kicks.trySend(Unit)
        scope.launch { guarded("liveness") { ensureListener() } }
    }

    /** The one place that starts the service, so "permanent notification off" holds for every caller. */
    private fun ensureService() {
        if (!shouldHoldService()) return
        val running = service.value
        if (running != null) running.repost() else platform.startService()
    }

    /**
     * The 15-minute check. Suspends until the listener is back or given up on, so
     * the worker holds the process awake for exactly that long.
     */
    suspend fun watchdog(): Boolean {
        if (!shouldRun()) {
            platform.cancelWatchdog()
            return false
        }
        ensureService()
        ensureListener()
        withContext(captureDispatcher) { synchronized(dataLock) { if (shouldRun()) engine.forgetOld() } }
        refreshStatus(minAgeMs = WATCHDOG_STATUS_AGE_MS)
        return uploadFromWorker()
    }

    /** Rebind a dead listener; when asking nicely does not help, switch it off and on. */
    private suspend fun ensureListener() = livenessMutex.withLock {
        if (!shouldRun() || !platform.accessGranted()) return@withLock
        if (listenerAlive(LISTENER_WAIT_MS)) return@withLock
        Log.w(TAG, "Listener not connected; asking for a rebind.")
        platform.requestRebind()
        if (listenerAlive(LISTENER_WAIT_MS) || !shouldRun()) return@withLock
        Log.w(TAG, "Still not connected; switching the listener off and on.")
        platform.toggleListener()
        platform.requestRebind()
        listenerAlive(LISTENER_WAIT_MS)
    }

    private suspend fun listenerAlive(waitMs: Long): Boolean = withTimeoutOrNull(waitMs) {
        // Polled, not observed: a dead binding leaves its old handle in place.
        while (listener.value?.probe() != true) delay(LISTENER_POLL_MS)
        true
    } ?: false

    // ── The gate ─────────────────────────────────────────────────────────────

    /** Ask the server, unless it answered within [minAgeMs]. */
    suspend fun refreshStatus(minAgeMs: Long) {
        if (!supported) return
        val account = accountId()?.takeIf { it.isNotBlank() } ?: return
        statusMutex.withLock {
            if (minAgeMs > 0 && nowMs() - lastStatusAtMs in 0 until minAgeMs && store.now.accountId == account) return
            _server.update { it.copy(checking = true) }
            val answer = repo.status()
            // The session changed under the request: the answer is about somebody else.
            if (accountId() != account) {
                _server.update { it.copy(checking = false) }
                return
            }
            when (answer) {
                is TrackingServerStatus.Enabled -> {
                    // The sign-in seam wipes on an account switch; this is the second lock on that door.
                    val previous = store.now
                    if (previous.consentAtMs > 0L && previous.accountId != account) {
                        withContext(captureDispatcher) { wipe() }
                    }
                    lastStatusAtMs = nowMs()
                    store.setServerEnabled(account, true)
                    _server.value = TrackingServerInfo(reachable = true, status = answer.status)
                }
                TrackingServerStatus.Disabled -> {
                    lastStatusAtMs = nowMs()
                    disabledByServer(account)
                }
                is TrackingServerStatus.Unknown ->
                    _server.update { it.copy(checking = false, reachable = false, error = answer.error) }
            }
        }
    }

    /** The admin switched this account off: nothing runs, nothing waits, nothing shows. */
    private suspend fun disabledByServer(account: String) {
        val wasSetUp = store.now.consentAtMs > 0L
        withContext(captureDispatcher) {
            synchronized(dataLock) {
                store.setServerEnabled(account, false)
                store.update { it.copy(active = false) }
                if (wasSetUp) dao().clearAll()
            }
        }
        if (wasSetUp) {
            Log.i(TAG, "Switched off by the server.")
            stopEverything()
        }
        records.clear()
        _server.value = TrackingServerInfo(reachable = true)
    }

    // ── Setup and the switch ─────────────────────────────────────────────────

    /** "Start setup": only now does BetterTrack appear in Android's notification-access list. */
    fun startSetup() {
        store.update { if (it.serverEnabled) it.copy(consentAtMs = nowMs()) else it }
        if (store.now.consentAtMs > 0L) platform.setComponentsEnabled(true)
    }

    fun confirmVendorStep(id: String) = store.update { it.copy(vendorDone = it.vendorDone + id) }

    fun skipKeepRunning() = store.update { it.copy(keepRunningSkipped = true) }

    /** Tick the known finance apps, exactly once per account. */
    fun preselect(installed: Collection<InstalledApp>) {
        if (installed.isEmpty()) return
        store.update {
            if (it.preselected || it.consentAtMs == 0L) it
            else {
                val added = preselectedPicks(installed, ownPackage) - it.picks
                val now = nowMs()
                it.copy(
                    preselected = true,
                    picks = it.picks + added,
                    pickedAtMs = it.pickedAtMs + added.associateWith { now },
                )
            }
        }
    }

    fun setPicked(packageName: String, picked: Boolean) {
        if (packageName == ownPackage) return
        store.update {
            when {
                picked == (packageName in it.picks) -> it
                picked -> it.copy(
                    picks = it.picks + packageName,
                    pickedAtMs = it.pickedAtMs + (packageName to nowMs()),
                )
                else -> it.copy(picks = it.picks - packageName, pickedAtMs = it.pickedAtMs - packageName)
            }
        }
    }

    /** The user is done with the picker. What a new pick showed before that stays unread. */
    fun confirmApps() = store.update { it.copy(appsConfirmed = it.picks.isNotEmpty()) }

    fun finishSetup() {
        store.update { it.copy(setupDone = true) }
        turnOn()
    }

    fun turnOn() {
        store.update {
            when {
                !it.serverEnabled || it.consentAtMs == 0L -> it
                // Also the health card's "Fix": already on, so the moment stands.
                it.active -> it
                else -> it.copy(active = true, activeSinceMs = nowMs())
            }
        }
        if (!shouldRun()) return
        // Undoes the unbind of [turnOff]; harmless when the listener is already there.
        if (listener.value == null) platform.requestRebind()
        resume("turned on")
    }

    /**
     * The user's own switch. The grant and the picks stay, so switching back on is
     * one tap; what was captured before still goes to the server.
     */
    fun turnOff() {
        synchronized(dataLock) { store.update { it.copy(active = false) } }
        listener.value?.unbind()
        service.value?.shutdown()
        platform.cancelWatchdog()
        platform.clearNotification()
        kicks.trySend(Unit)
    }

    /**
     * The permanent notification alone. The listener, the watchdog and the moment
     * capturing began stay as they are, so nothing is missed or collected again by
     * switching. A start still on its way finds the saved "off" in onStartCommand.
     */
    fun setPermanentNotification(on: Boolean) {
        store.update { it.copy(permanentNotification = on) }
        if (on) {
            ensureService()
        } else {
            service.value?.shutdown()
            platform.clearNotification()
        }
    }

    /**
     * Sign-out, account switch, account wipe. Called on a background thread from
     * `AccountDataManager`, and blocking on purpose: when it returns, nothing of
     * this account is left and nothing can write any more.
     */
    fun wipe() {
        if (!supported) return
        val had = store.now
        synchronized(dataLock) {
            try {
                // Rows first: a process killed in between must not leave them without
                // the state that says they exist. The file is only ever created by a
                // setup, so there is none to empty without one.
                if (had.consentAtMs > 0L) dao().clearAll()
            } finally {
                store.clear()
            }
        }
        records.clear()
        _server.value = TrackingServerInfo()
        lastStatusAtMs = 0L
        lastUploadFailureAtMs = 0L
        if (had.consentAtMs > 0L) stopEverything()
    }

    private fun stopEverything() {
        service.value?.shutdown()
        platform.cancelWork()
        platform.clearNotification()
        platform.setComponentsEnabled(false)
    }

    // ── Capture ──────────────────────────────────────────────────────────────

    /** Asked with the package name only, before anything else of a notification is read. */
    fun wants(packageName: String?): Boolean =
        trackingShouldCapture(supported, store.now, packageName, ownPackage)

    /** The same question for a live callback, which also knows when it was posted. */
    fun wantsLive(packageName: String?, postedAtMs: Long): Boolean =
        packageName != null && accepts(packageName, postedAtMs, live = true)

    private fun accepts(packageName: String, postedAtMs: Long, live: Boolean): Boolean =
        wants(packageName) && trackingRecentEnough(store.now, packageName, postedAtMs, nowMs(), live)

    fun onPosted(raw: RawNotification) {
        scope.launch(captureDispatcher) {
            guarded("capture") { if (captureLocked(raw, live = true)) kicks.trySend(Unit) }
        }
    }

    fun onRemoved(packageName: String?, key: String) {
        if (!wants(packageName)) return
        scope.launch(captureDispatcher) {
            guarded("removed") {
                synchronized(dataLock) { if (shouldRun()) engine.removed(key, store.now.accountId) }
            }
        }
    }

    fun onListenerConnected() {
        if (!shouldRun()) {
            // Android rebinds a granted listener after a reboot even though the
            // user's switch is off.
            if (!store.now.active && store.now.setupDone) listener.value?.unbind()
            return
        }
        Log.i(TAG, "Listener connected.")
        ensureService()
        captureActive()
    }

    /** Pick up what arrived while the listener was away (crash, reboot, update) and is still in the shade. */
    private fun captureActive() {
        scope.launch(captureDispatcher) {
            guarded("captureActive") {
                val handle = listener.value ?: return@guarded
                val keys = handle.activeKeys() ?: return@guarded
                val wanted = keys.filter { wants(packageOfNotificationKey(it)) }
                synchronized(dataLock) {
                    if (shouldRun()) engine.reconcileShown(wanted, store.now.accountId)
                }
                val captured = if (wanted.isEmpty()) {
                    0
                } else {
                    handle.read(wanted) { pkg, postedAtMs -> accepts(pkg, postedAtMs, live = false) }
                        .count { captureLocked(it, live = false) }
                }
                if (captured > 0) kicks.trySend(Unit)
            }
        }
    }

    private fun captureLocked(raw: RawNotification, live: Boolean): Boolean {
        if (raw.isSystemGroupSummary) return false
        val label = appLabel(raw.packageName)
        return synchronized(dataLock) {
            accepts(raw.packageName, raw.postedAtMs, live) && engine.capture(raw, store.now.accountId, label)
        }
    }

    // ── Upload ───────────────────────────────────────────────────────────────

    fun observePendingCount(): Flow<Int> = dao().observeOutboxCount()

    fun observePending(limit: Int): Flow<List<TrackingOutboxRow>> = dao().observeNewest(limit)

    suspend fun pending(clientId: String): TrackingOutboxRow? =
        withContext(captureDispatcher) { dao().outboxRow(clientId) }

    /** True when it never reached the server; false when it had already been sent. */
    suspend fun deletePending(clientId: String): Boolean = uploader.deleteUnsent(clientId)

    fun retryUploads() {
        lastUploadFailureAtMs = 0L
        kicks.trySend(Unit)
    }

    /** Leave the rest to WorkManager, which waits for a network and backs off. */
    fun parkUpload() = platform.enqueueUpload()

    private suspend fun flushNow() {
        if (!hasPending()) return
        val sinceFailure = nowMs() - lastUploadFailureAtMs
        if (!isOnline() || sinceFailure in 0 until FAILURE_PAUSE_MS) {
            platform.enqueueUpload()
            return
        }
        if (settle(uploader.drain())) platform.enqueueUpload()
    }

    /** For the workers: true when something is left and WorkManager should come back. */
    suspend fun uploadFromWorker(): Boolean = if (hasPending()) settle(uploader.drain()) else false

    private suspend fun hasPending(): Boolean =
        store.now.consentAtMs > 0L && withContext(captureDispatcher) { dao().outboxCount() } > 0

    private suspend fun settle(result: TrackingDrain): Boolean = when (result) {
        is TrackingDrain.Done -> {
            lastUploadFailureAtMs = 0L
            if (result.uploaded > 0 || result.refused > 0) {
                Log.i(TAG, "Uploaded ${result.uploaded}, refused ${result.refused}.")
            }
            if (result.uploaded > 0) _server.update { it.copy(reachable = true, error = null) }
            false
        }
        is TrackingDrain.Retry -> {
            lastUploadFailureAtMs = nowMs()
            Log.i(TAG, "Upload postponed (HTTP ${result.error.httpStatus} ${result.error.code}).")
            true
        }
        // The next sign-in sends them; polling for one would be pointless work.
        TrackingDrain.NoSession -> false
        is TrackingDrain.Disabled -> {
            if (accountId() == result.accountKey) disabledByServer(result.accountKey)
            false
        }
    }

    /** Nothing in here may kill the listener, the service or a worker. Never logs content. */
    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "BtTracking"
        const val SETTINGS_STATUS_AGE_MS = 20_000L
        const val FOREGROUND_STATUS_AGE_MS = 10L * 60 * 1000
        const val WATCHDOG_STATUS_AGE_MS = 6L * 60 * 60 * 1000
        private const val LISTENER_WAIT_MS = 8_000L
        private const val LISTENER_POLL_MS = 500L
        private const val FAILURE_PAUSE_MS = 20_000L
    }
}
