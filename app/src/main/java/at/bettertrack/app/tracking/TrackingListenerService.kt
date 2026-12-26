package at.bettertrack.app.tracking

import android.app.Notification
import android.app.Person
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import at.bettertrack.app.di.AppGraph

/**
 * The system's door into notification tracking (github flavor only; disabled in
 * the manifest until the user starts the setup).
 *
 * The rule this class exists to keep: a notification of an app the user did not
 * pick is looked at for its PACKAGE NAME and nothing else. That is why
 * [onNotificationPosted] asks `wants` before it touches the notification, and why
 * the shade is walked by key (a key names its package) instead of through the
 * no-argument `getActiveNotifications()`, which would load all of them.
 *
 * Every callback is guarded: an exception here kills the process, and Android
 * stops rebinding a listener that keeps crashing.
 */
internal class TrackingListenerService : NotificationListenerService(), TrackingListenerHandle {

    override fun onListenerConnected() = guarded("connected") {
        TrackingRuntime.attach(this as TrackingListenerHandle)
        AppGraph.notificationTracking.onListenerConnected()
    }

    override fun onListenerDisconnected() = guarded("disconnected") {
        TrackingRuntime.detach(this as TrackingListenerHandle)
    }

    override fun onDestroy() {
        TrackingRuntime.detach(this as TrackingListenerHandle)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = guarded("posted") {
        if (sbn == null || !AppGraph.notificationTracking.wantsLive(sbn.packageName, sbn.postTime)) return@guarded
        AppGraph.notificationTracking.onPosted(readNotification(sbn))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = guarded("removed") {
        if (sbn != null) AppGraph.notificationTracking.onRemoved(sbn.packageName, sbn.key)
    }

    // ── TrackingListenerHandle ───────────────────────────────────────────────

    override fun activeKeys(): List<String>? = try {
        currentRanking?.orderedKeys?.toList()
    } catch (e: Exception) {
        null
    }

    override fun read(
        keys: List<String>,
        accept: (packageName: String, postedAtMs: Long) -> Boolean,
    ): List<RawNotification> = keys.chunked(READ_CHUNK).flatMap { chunk ->
        try {
            getActiveNotifications(chunk.toTypedArray()).orEmpty().filterNotNull().mapNotNull {
                try {
                    if (accept(it.packageName, it.postTime)) readNotification(it) else null
                } catch (e: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read active notifications: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    override fun probe(): Boolean = try {
        // The system rejects this call from a listener it no longer has bound.
        getActiveNotifications(emptyArray<String>()) != null
    } catch (e: Exception) {
        false
    }

    override fun unbind() {
        try {
            requestUnbind()
        } catch (e: Exception) {
            Log.w(TAG, "requestUnbind failed: ${e.javaClass.simpleName}")
        }
    }

    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // The class name only: an exception message may quote the notification.
            Log.w(TAG, "Listener callback '$what' failed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "BtTracking"
        const val READ_CHUNK = 20
    }
}

/** `StatusBarNotification` → [RawNotification]: moves values, decides nothing. */
internal fun readNotification(sbn: StatusBarNotification): RawNotification {
    val n: Notification = sbn.notification
    val extras: Bundle? = n.extras
    return RawNotification(
        packageName = sbn.packageName,
        key = sbn.key,
        postedAtMs = sbn.postTime,
        extras = extras?.let(::flatten).orEmpty(),
        messages = extras?.let(::readMessages).orEmpty(),
        actions = n.actions?.map { it?.title }.orEmpty(),
        tickerText = n.tickerText,
        category = n.category,
        channelId = n.channelId,
        groupKey = sbn.groupKey,
        isOngoing = sbn.isOngoing,
        isClearable = sbn.isClearable,
        isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        isSystemGroupSummary = isSystemGroupSummary(sbn.tag, n.flags),
    )
}

/** Key by key, because one unreadable custom Parcelable must not cost the title next to it. */
private fun flatten(extras: Bundle): Map<String, Any?> {
    val keys = try {
        extras.keySet().toList()
    } catch (e: Exception) {
        return emptyMap()
    }
    return keys
        .filter { it != null && it !in ExtraKeys.NEVER_READ && it != ExtraKeys.MESSAGES && it != ExtraKeys.HISTORIC_MESSAGES }
        .associateWith { key ->
            try {
                @Suppress("DEPRECATION") // The typed getters need to know the type first.
                extras.get(key)
            } catch (e: Exception) {
                null
            }
        }
}

/** `MessagingStyle` keeps its lines as Bundles under two undocumented-but-frozen names per line. */
private fun readMessages(extras: Bundle): List<RawMessage> = try {
    @Suppress("DEPRECATION")
    val raw = extras.getParcelableArray(ExtraKeys.MESSAGES).orEmpty()
    raw.mapNotNull { item ->
        val line = item as? Bundle ?: return@mapNotNull null
        @Suppress("DEPRECATION")
        val sender = line.getCharSequence("sender") ?: (line.getParcelable("sender_person") as? Person)?.name
        RawMessage(sender = sender, text = line.getCharSequence("text"), atMs = line.getLong("time"))
    }
} catch (e: Exception) {
    emptyList()
}
