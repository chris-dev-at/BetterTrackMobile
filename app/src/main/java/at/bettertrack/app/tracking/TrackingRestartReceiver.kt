package at.bettertrack.app.tracking

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import at.bettertrack.app.di.AppGraph

/**
 * Everything that means "tracking may have stopped": boot (with the quick-boot
 * variants some makers send instead), an app update, the alarm around the app being
 * swiped from recents, and the permanent notification being dismissed.
 *
 * Disabled in the manifest and switched on together with the listener, so it does
 * not exist for anyone who never set tracking up.
 */
internal class TrackingRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in ACTIONS) return
        try {
            AppGraph.notificationTracking.onRestartSignal()
        } catch (e: Exception) {
            Log.w("BtTracking", "Restart failed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val ACTION_RESTART = "at.bettertrack.app.tracking.RESTART"
        const val ACTION_DISMISSED = "at.bettertrack.app.tracking.DISMISSED"

        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            ACTION_RESTART,
            ACTION_DISMISSED,
        )

        /** Inexact, so it needs no permission; a later call replaces the one before. */
        fun arm(context: Context, delayMs: Long) {
            context.getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs,
                pendingIntent(context, ACTION_RESTART),
            )
        }

        fun pendingIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            Intent(context, TrackingRestartReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
