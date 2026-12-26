package at.bettertrack.app.tracking

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import at.bettertrack.app.BuildConfig
import at.bettertrack.app.di.AppGraph
import kotlinx.coroutines.CancellationException

/** Uploads what the in-process path could not: offline, or the process was gone. */
internal class TrackingUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = trackingWork {
        if (AppGraph.notificationTracking.uploadFromWorker()) Result.retry() else Result.success()
    }
}

/** Every 15 minutes: service up, listener bound, outbox flushed, beta still enabled. */
internal class TrackingWatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = trackingWork {
        if (AppGraph.notificationTracking.watchdog()) {
            // Not retry(): that would move this check, not the upload.
            AppGraph.notificationTracking.parkUpload()
        }
        Result.success()
    }
}

/** A worker never throws, and does nothing in a build that has no tracking. */
private suspend fun trackingWork(block: suspend () -> androidx.work.ListenableWorker.Result) =
    if (!BuildConfig.NOTIFICATION_TRACKING_SUPPORTED) {
        androidx.work.ListenableWorker.Result.success()
    } else {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BtTracking", "Tracking work failed: ${e.javaClass.simpleName}")
            androidx.work.ListenableWorker.Result.success()
        }
    }
