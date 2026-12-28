package at.bettertrack.app.tracking

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import at.bettertrack.app.data.api.dto.TrackingDeviceDto
import java.util.concurrent.TimeUnit

/** Android side effects behind an interface, so the controller's rules are JVM-testable. */
internal interface TrackingPlatform {
    /** Switch the listener and the restart receiver on or off in the package manager. */
    fun setComponentsEnabled(enabled: Boolean)
    fun accessGranted(): Boolean
    fun startService()
    fun requestRebind()

    /** Off and straight back on: the known cure for a listener Android refuses to bind again. */
    fun toggleListener()
    fun scheduleWatchdog()

    /** One look in a moment, by an alarm that outlives the process. */
    fun armRestartCheck()
    fun enqueueUpload()
    fun cancelWatchdog()

    /** The watchdog and any parked upload. */
    fun cancelWork()
    fun clearNotification()
}

internal class AndroidTrackingPlatform(private val context: Context) : TrackingPlatform {

    private val listener = ComponentName(context, TrackingListenerService::class.java)
    private val receiver = ComponentName(context, TrackingRestartReceiver::class.java)

    override fun setComponentsEnabled(enabled: Boolean) {
        setEnabled(listener, enabled)
        setEnabled(receiver, enabled)
    }

    /** Skips the write when nothing changes: every change is a system-wide package broadcast. */
    private fun setEnabled(component: ComponentName, enabled: Boolean) = quietly("setComponent") {
        val pm = context.packageManager
        val current = pm.getComponentEnabledSetting(component)
        val isEnabled = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        if (isEnabled == enabled) return@quietly
        // Both components are disabled in the manifest, so DEFAULT is already off.
        if (!enabled && current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return@quietly
        pm.setComponentEnabledSetting(component, enabled.toState(), PackageManager.DONT_KILL_APP)
    }

    private fun Boolean.toState() =
        if (this) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    /**
     * Both halves: a grant can outlive a component that is switched off again, and
     * a disabled listener receives nothing however granted it is.
     */
    override fun accessGranted(): Boolean = try {
        context.packageManager.getComponentEnabledSetting(listener) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
            context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(listener) == true
    } catch (e: Exception) {
        Log.w(TAG, "Could not read the notification access state: ${e.javaClass.simpleName}")
        false
    }

    override fun startService() = quietly("startService") {
        // Android 12+ may refuse this from the background. The permanent chances
        // are the battery exemption, boot, the listener's bind and the watchdog.
        ContextCompat.startForegroundService(context, Intent(context, TrackingKeepAliveService::class.java))
    }

    override fun requestRebind() = quietly("requestRebind") {
        NotificationListenerService.requestRebind(listener)
    }

    override fun toggleListener() = quietly("toggleListener") {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(
            listener, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
        )
        pm.setComponentEnabledSetting(
            listener, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
        )
    }

    override fun scheduleWatchdog() = quietly("scheduleWatchdog") {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_WATCHDOG,
            ExistingPeriodicWorkPolicy.KEEP,
            // 15 minutes is WorkManager's floor. No constraints: it must also
            // revive the listener on a phone that is offline.
            PeriodicWorkRequestBuilder<TrackingWatchdogWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    override fun armRestartCheck() = quietly("armRestartCheck") {
        TrackingRestartReceiver.arm(context, RESTART_CHECK_MS)
    }

    override fun enqueueUpload() = quietly("enqueueUpload") {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_UPLOAD,
            // KEEP: a job already waiting out its backoff must not be reset by every new notification.
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TrackingUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build(),
        )
    }

    override fun cancelWatchdog() = quietly("cancelWatchdog") {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_WATCHDOG)
    }

    override fun cancelWork() = quietly("cancelWork") {
        WorkManager.getInstance(context).run {
            cancelUniqueWork(WORK_WATCHDOG)
            cancelUniqueWork(WORK_UPLOAD)
        }
    }

    override fun clearNotification() = quietly("clearNotification") {
        NotificationManagerCompat.from(context).cancel(TrackingKeepAliveService.NOTIFICATION_ID)
    }

    /** None of these may take down the caller: a listener callback, a receiver, a sign-out. */
    private inline fun quietly(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "BtTracking"

        /** Long enough to open recents and swipe the app away first. */
        private const val RESTART_CHECK_MS = 30_000L
        const val WORK_WATCHDOG = "bt-tracking-watchdog"
        const val WORK_UPLOAD = "bt-tracking-upload"
    }
}

/** Reads of the real system state, for the guide and the health card. */
internal fun readTrackingSystemState(context: Context, platform: TrackingPlatform): TrackingSystemState =
    TrackingSystemState(
        notificationsAllowed = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false),
        batteryExempt = runCatching {
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false),
        accessGranted = platform.accessGranted(),
        noticeImportance = runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(TrackingKeepAliveService.CHANNEL_ID)?.importance
        }.getOrNull(),
    )

internal fun trackingDevice(appVersion: String): TrackingDeviceDto = TrackingDeviceDto(
    model = Build.MODEL.clean(TrackingLimits.SHORT),
    manufacturer = Build.MANUFACTURER.clean(TrackingLimits.SHORT),
    androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    appVersion = appVersion.clean(TrackingLimits.SHORT),
    locale = android.content.res.Resources.getSystem().configuration.locales[0]?.toLanguageTag(),
)

/**
 * Opens the system screens the guide needs. Every one has a fallback, ending at
 * the app's own info page, because each maker moves or removes some of them.
 */
internal class TrackingSettingsOpener(private val context: Context) {

    private val packageUri: Uri get() = Uri.fromParts("package", context.packageName, null)

    fun appInfo(): Boolean = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))

    fun appNotifications(): Boolean = open(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
    ) || appInfo()

    /**
     * Android's page for the permanent notification alone. The channel has to exist
     * first, which it does not before the service ran once.
     */
    fun trackingChannel(): Boolean {
        runCatching { ensureTrackingChannel(context) }
        return open(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, TrackingKeepAliveService.CHANNEL_ID),
        ) || appNotifications()
    }

    // BatteryLife: the direct exemption dialog is a Play policy question, and this
    // feature (its manifest permission included) exists only in the github build.
    @SuppressLint("BatteryLife")
    fun batteryExemption(): Boolean =
        open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)) ||
            open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) ||
            appInfo()

    fun notificationAccess(): Boolean {
        val component = ComponentName(context, TrackingListenerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
            if (open(detail)) return true
        }
        return open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) || appInfo()
    }

    fun vendor(step: VendorStep): Boolean = step.targets.any { target ->
        val intent = Intent(target.action)
        val pkg = target.packageName
        if (pkg != null && target.className != null) {
            intent.component = ComponentName(pkg, target.className)
        } else if (pkg != null) {
            intent.setPackage(pkg)
        }
        target.extras.forEach { (key, value) -> if (value is Int) intent.putExtra(key, value) }
        if (target.withAppExtras) {
            intent.putExtra("package_name", context.packageName)
            intent.putExtra("package_label", context.applicationInfo.loadLabel(context.packageManager).toString())
        }
        open(intent)
    } || appInfo()

    private fun open(intent: Intent): Boolean {
        val activity = context.hostActivity()
        return openSystemPage(ownTask = activity != null) { newTask ->
            if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (activity ?: context).startActivity(intent)
        }
    }
}

/**
 * Opens a system page inside our own task when there is one, so that a single Back
 * returns to the app. In a new task the page lands on top of whatever the Settings
 * app had open before, and Back goes there instead. A page that refuses without the
 * new task gets one more try with it before it counts as missing.
 */
internal fun openSystemPage(ownTask: Boolean, start: (newTask: Boolean) -> Unit): Boolean {
    fun attempt(newTask: Boolean): Boolean = try {
        start(newTask)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        // Several makers ship these screens non-exported on some versions.
        false
    } catch (e: RuntimeException) {
        Log.w("BtTracking", "A settings screen refused to open: ${e.javaClass.simpleName}")
        false
    }
    return (ownTask && attempt(newTask = false)) || attempt(newTask = true)
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}
