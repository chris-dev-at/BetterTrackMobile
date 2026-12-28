package at.bettertrack.app.tracking

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import at.bettertrack.app.R
import at.bettertrack.app.data.i18n.LocaleManager

/**
 * How much the user sees of the permanent notification.
 *
 * [NORMAL], [MINIMISED] and [HIDDEN] belong to Android: only the user can change
 * them, on the system's page for our channel, so they are read and never stored.
 * The service runs in all three. [OFF] is our own switch
 * ([TrackingState.permanentNotification]) and stops the service.
 */
internal enum class NoticeVisibility { NORMAL, MINIMISED, HIDDEN, OFF }

/** What Android shows while the service runs. */
internal fun systemNoticeVisibility(system: TrackingSystemState): NoticeVisibility = when {
    // Blocked for the whole app comes out the same: nothing to see.
    !system.notificationsAllowed -> NoticeVisibility.HIDDEN
    system.noticeImportance == NotificationManager.IMPORTANCE_NONE -> NoticeVisibility.HIDDEN
    system.noticeImportance == NotificationManager.IMPORTANCE_MIN -> NoticeVisibility.MINIMISED
    // Also when the channel does not exist yet: it is created as a normal one.
    else -> NoticeVisibility.NORMAL
}

internal fun noticeVisibility(state: TrackingState, system: TrackingSystemState): NoticeVisibility =
    if (state.permanentNotification) systemNoticeVisibility(system) else NoticeVisibility.OFF

/** What to do on Android's page to get from here to the wanted visibility. */
internal enum class NoticeGuide {
    /** Blocked for the whole app; the channel's own switches do nothing until that is lifted. */
    ALLOW_APP,
    SHOW,
    SHOW_AND_MINIMISE,
    HIDE,
    MINIMISE,
    UNMINIMISE,
}

/** Null when no system page is needed: our own switch alone gets there. */
internal fun noticeGuide(wanted: NoticeVisibility, system: TrackingSystemState): NoticeGuide? {
    val now = systemNoticeVisibility(system)
    return when {
        wanted == NoticeVisibility.OFF || wanted == now -> null
        !system.notificationsAllowed -> NoticeGuide.ALLOW_APP
        wanted == NoticeVisibility.HIDDEN -> NoticeGuide.HIDE
        wanted == NoticeVisibility.MINIMISED ->
            if (now == NoticeVisibility.HIDDEN) NoticeGuide.SHOW_AND_MINIMISE else NoticeGuide.MINIMISE
        else -> if (now == NoticeVisibility.HIDDEN) NoticeGuide.SHOW else NoticeGuide.UNMINIMISE
    }
}

/**
 * Creates the channel, or updates its texts. What the user chose for it in the
 * system settings always wins over the importance given here.
 */
internal fun ensureTrackingChannel(context: Context) {
    val strings = LocaleManager.wrap(context)
    val channel = NotificationChannel(
        TrackingKeepAliveService.CHANNEL_ID,
        strings.getString(R.string.bt_track_title),
        NotificationManager.IMPORTANCE_LOW,
    ).apply {
        description = strings.getString(R.string.bt_track_channel_desc)
        setShowBadge(false)
        setSound(null, null)
        enableVibration(false)
    }
    context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
}
