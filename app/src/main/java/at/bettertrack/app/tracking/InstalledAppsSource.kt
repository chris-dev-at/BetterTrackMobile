package at.bettertrack.app.tracking

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The phone's installed apps, off the main thread. Labels are the slow part (each
 * one opens that app's resources), so a loaded list is kept for the process and
 * re-read in the background when the picker opens again.
 */
internal class InstalledAppsSource(private val context: Context) {

    @Volatile
    var cached: List<InstalledApp>? = null
        private set

    private val labels = ConcurrentHashMap<String, String>()

    /** About 6 MB at 96px: a screenful many times over, so scrolling back does not reload. */
    private val icons = object : LruCache<String, Bitmap>(ICON_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun load(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).mapTo(HashSet()) { it.activityInfo.packageName }
        pm.getInstalledApplications(0)
            .asSequence()
            .filter { it.enabled }
            .map { info -> InstalledApp(info.packageName, readLabel(pm, info), info.packageName in launchable) }
            .toList()
            .also { cached = it }
    }

    fun label(packageName: String): String? = labels[packageName] ?: try {
        val pm = context.packageManager
        readLabel(pm, pm.getApplicationInfo(packageName, 0))
    } catch (e: Exception) {
        null
    }

    private fun readLabel(pm: PackageManager, info: ApplicationInfo): String =
        labels[info.packageName] ?: runCatching { pm.getApplicationLabel(info).toString() }
            .getOrNull().clean(TrackingLimits.LABEL)
            .let { it ?: info.packageName }
            .also { labels[info.packageName] = it }

    fun cachedIcon(packageName: String): Bitmap? = icons.get(packageName)

    /** Null for an app that is not installed (any more). */
    suspend fun icon(packageName: String): Bitmap? = icons.get(packageName) ?: withContext(Dispatchers.IO) {
        try {
            context.packageManager.getApplicationIcon(packageName).toBitmap(ICON_PX, ICON_PX)
                .also { icons.put(packageName, it) }
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val ICON_PX = 96
        const val ICON_CACHE_BYTES = 6 * 1024 * 1024
    }
}
