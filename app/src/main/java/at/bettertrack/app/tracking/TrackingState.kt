package at.bettertrack.app.tracking

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Everything this phone remembers about notification tracking, for ONE account.
 *
 * [serverEnabled] is the last answer the server gave, cached so the Settings
 * entry is there offline too. The rest is the user's own setup and survives a
 * process death half-way through the guide.
 */
@Serializable
data class TrackingState(
    val accountId: String = "",
    val serverEnabled: Boolean = false,
    /** The user read the explanation and tapped "Start setup". Nothing is captured without it. */
    val consentAtMs: Long = 0L,
    /** The switch: capture and upload are running. */
    val active: Boolean = false,
    /** When the switch last went from off to on. Nothing posted before it is collected. */
    val activeSinceMs: Long = 0L,
    /** The guide was finished once; the entry opens the status screen from then on. */
    val setupDone: Boolean = false,
    /** Manufacturer steps the user confirmed: their real state cannot be read. */
    val vendorDone: Set<String> = emptySet(),
    /** The user chose to go on without the notification permission or battery exemption. */
    val keepRunningSkipped: Boolean = false,
    val picks: Set<String> = emptySet(),
    /** When each pick was made. An app's earlier notifications stay unread, as the intro promises. */
    val pickedAtMs: Map<String, Long> = emptyMap(),
    /** The finance apps were preselected once; from here on [picks] is the user's alone. */
    val preselected: Boolean = false,
    val appsConfirmed: Boolean = false,
    /**
     * The user's switch for the permanent notification. Off means that the
     * foreground service does not run at all, because Android allows none without
     * its notification; capturing goes on through the listener alone.
     */
    val permanentNotification: Boolean = true,
)

/** Persistence seam, so the controller's rules run as JVM tests. */
internal interface TrackingStateStorage {
    fun load(): String?

    /** [durable] saves are on disk when this returns; the rest may follow shortly after. */
    fun save(json: String?, durable: Boolean)
    fun salt(): String
}

internal class PrefsTrackingStateStorage(context: Context) : TrackingStateStorage {
    private val prefs = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun load(): String? = prefs.getString(KEY_STATE, null)

    // commit() for the durable ones: "stop" must be on disk before the process can be
    // killed, or a restart would go on capturing after the user said no.
    @SuppressLint("ApplySharedPref")
    override fun save(json: String?, durable: Boolean) {
        val edit = prefs.edit().apply { if (json == null) clear() else putString(KEY_STATE, json) }
        if (durable) edit.commit() else edit.apply()
    }

    @Synchronized
    override fun salt(): String = prefs.getString(KEY_SALT, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_SALT, it).apply() }

    companion object {
        /** Named in both backup rule files. */
        const val FILE_NAME = "bt_notification_tracking"
        private const val KEY_STATE = "state"
        private const val KEY_SALT = "salt"
    }
}

internal class TrackingStateStore(private val storage: TrackingStateStorage) {

    private val _state = MutableStateFlow(read())
    val state: StateFlow<TrackingState> = _state.asStateFlow()
    val now: TrackingState get() = _state.value

    @Synchronized
    fun update(change: (TrackingState) -> TrackingState) {
        val next = change(_state.value)
        val before = _state.value
        if (next == before) return
        storage.save(
            TrackingJson.encodeToString(TrackingState.serializer(), next),
            durable = next.active != before.active || next.serverEnabled != before.serverEnabled ||
                next.consentAtMs != before.consentAtMs ||
                next.permanentNotification != before.permanentNotification,
        )
        _state.value = next
    }

    /** Record a server verdict. Another account's setup never carries over. */
    fun setServerEnabled(accountId: String, enabled: Boolean) = update {
        (if (it.accountId == accountId) it else TrackingState(accountId = accountId)).copy(serverEnabled = enabled)
    }

    /** Sign-out, account switch, wipe: nothing is left, the hash salt included. */
    @Synchronized
    fun clear() {
        storage.save(null, durable = true)
        _state.value = TrackingState()
    }

    private fun read(): TrackingState = storage.load()
        ?.let { runCatching { TrackingJson.decodeFromString(TrackingState.serializer(), it) }.getOrNull() }
        ?: TrackingState()
}

// ── The gate ────────────────────────────────────────────────────────────────

/**
 * Whether Settings shows the beta section. All of: this build may offer it, this
 * install has a server account, someone is signed in, and the server's last
 * answer FOR THAT ACCOUNT was "enabled".
 */
internal fun trackingEntryVisible(
    supported: Boolean,
    hasServerAccount: Boolean,
    signedInAccountId: String?,
    state: TrackingState,
): Boolean = supported && hasServerAccount &&
    !signedInAccountId.isNullOrBlank() &&
    state.accountId == signedInAccountId &&
    state.serverEnabled

/**
 * Whether capturing runs at all. Deliberately does NOT ask for a live session: an
 * expired one is not a sign-out, and what arrives meanwhile waits in the outbox
 * under its own account.
 */
internal fun trackingShouldRun(supported: Boolean, state: TrackingState): Boolean =
    supported && state.active && state.serverEnabled && state.consentAtMs > 0L && state.accountId.isNotBlank()

/** Whether the foreground service, and with it the permanent notification, may run. Never decides about capturing. */
internal fun trackingShouldHoldService(supported: Boolean, state: TrackingState): Boolean =
    trackingShouldRun(supported, state) && state.permanentNotification

/** The one question asked about every notification, answered from its package name alone. */
internal fun trackingShouldCapture(
    supported: Boolean,
    state: TrackingState,
    packageName: String?,
    ownPackage: String,
): Boolean = packageName != null && packageName != ownPackage &&
    packageName in state.picks && trackingShouldRun(supported, state)

/**
 * Whether a notification of a wanted app is recent enough: "off" and "not picked"
 * must also hold for what was posted then and is still in the shade.
 *
 * Reading the shade ([live] = false) is strict. A live callback is new by
 * definition, so its time stamp only counts while the clock is plausible: after
 * the phone's clock was set back, everything would look older than the switch.
 */
internal fun trackingRecentEnough(
    state: TrackingState,
    packageName: String,
    postedAtMs: Long,
    nowMs: Long,
    live: Boolean,
): Boolean {
    val since = maxOf(state.activeSinceMs, state.pickedAtMs[packageName] ?: 0L)
    return postedAtMs >= since || (live && nowMs < since)
}

/**
 * The package inside a notification key (`user|package|id|tag|uid`), so active
 * notifications can be filtered before a single one is loaded.
 */
internal fun packageOfNotificationKey(key: String): String? =
    key.split('|', limit = 3).takeIf { it.size == 3 }?.get(1)?.takeIf { it.isNotBlank() }
