package at.bettertrack.app.tracking

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import at.bettertrack.app.MainActivity
import at.bettertrack.app.R
import at.bettertrack.app.data.i18n.LocaleManager
import at.bettertrack.app.di.AppGraph

/**
 * Keeps the process alive while tracking is on, with the permanent notification
 * Android requires for that. It does no work of its own: the listener captures,
 * the controller uploads. Without it several makers freeze the process and the
 * listener with it, and a payment made meanwhile is simply never seen.
 */
internal class TrackingKeepAliveService : Service(), TrackingServiceHandle {

    private var lastStartId = 0
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Always first: Android kills an app that started a foreground service and
        // did not promote it, including when we are about to stop again.
        val promoted = promote()
        if (!promoted || !AppGraph.notificationTracking.shouldRun()) {
            stopNow()
            return START_NOT_STICKY
        }
        TrackingRuntime.attach(this as TrackingServiceHandle)
        return START_STICKY
    }

    /** Swiped away from recents. Some makers kill the process a moment later; the alarm outlives it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        try {
            if (!AppGraph.notificationTracking.shouldRun()) return
            getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + RESTART_DELAY_MS,
                TrackingRestartReceiver.pendingIntent(this, TrackingRestartReceiver.ACTION_RESTART),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not arm the restart alarm: ${e.javaClass.simpleName}")
        }
    }

    override fun onDestroy() {
        TrackingRuntime.detach(this as TrackingServiceHandle)
        super.onDestroy()
    }

    override fun repost() {
        main.post { if (AppGraph.notificationTracking.shouldRun()) promote() }
    }

    override fun shutdown() {
        TrackingRuntime.detach(this as TrackingServiceHandle)
        main.post { stopNow() }
    }

    private fun stopNow() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // With the id, not a bare stopSelf(): a start that is still on its way must
        // reach onStartCommand first, or Android reports it as never promoted.
        stopSelfResult(lastStartId)
    }

    private fun promote(): Boolean = try {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException (12+), SecurityException (14+).
        Log.w(TAG, "Not allowed to run in the foreground: ${e.javaClass.simpleName}")
        false
    }

    private fun buildNotification(): Notification {
        // A Service does not get the in-app language on its own.
        val strings = LocaleManager.wrap(this)
        ensureChannel(strings)
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = "bt.tracking.open"
            putExtra(EXTRA_OPEN_TRACKING, true)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bt)
            .setContentTitle(strings.getString(R.string.bt_track_ongoing_title))
            .setContentText(strings.getString(R.string.bt_track_ongoing_text))
            .setColor(GOLD)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, NOTIFICATION_ID, open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            // Android 14+ lets the user swipe an ongoing notification away; the
            // service keeps running, so the notification has to come back.
            .setDeleteIntent(TrackingRestartReceiver.pendingIntent(this, TrackingRestartReceiver.ACTION_DISMISSED))
            .build()
    }

    private fun ensureChannel(strings: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            strings.getString(R.string.bt_track_title),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = strings.getString(R.string.bt_track_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "BtTracking"
        const val CHANNEL_ID = "bt_tracking"
        const val NOTIFICATION_ID = 0x7B7
        const val EXTRA_OPEN_TRACKING = "bt_open_tracking"
        private const val RESTART_DELAY_MS = 2_000L
        private const val GOLD = 0xFFF6B82E.toInt()
    }
}
