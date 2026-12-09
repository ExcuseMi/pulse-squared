package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import android.content.Intent
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One installed app. [notifies]: it may post notifications (it asks for the permission, or Android gives it). */
data class AppEntry(val packageName: String, val label: String, val notifies: Boolean = true)

object InstalledApps {
    /** An app that posted within this time is listed first. */
    const val RECENT_MS = 7L * 24 * 60 * 60 * 1000

    /** Apps with a launcher icon, by name. Needs the launcher `<queries>` entry of the manifest to see them on Android 11 and up. */
    fun list(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != context.packageName }
            .distinctBy { it.first }
            .map { (pkg, label) -> AppEntry(pkg, label, notifies(pm, pkg)) }
            .sortedBy { it.label.lowercase() }
    }

    /** Before Android 13 every app may post; from 13 on an app asks for the permission, or targets an older Android and gets it. */
    private fun notifies(pm: android.content.pm.PackageManager, pkg: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return true
        return try {
            val info = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_PERMISSIONS)
            val target = info.applicationInfo?.targetSdkVersion ?: 0
            target < android.os.Build.VERSION_CODES.TIRAMISU || info.requestedPermissions?.contains(android.Manifest.permission.POST_NOTIFICATIONS) == true
        } catch (e: Exception) {
            true
        }
    }

    /**
     * The list of the screen: the apps that post notifications (and any chosen or lately posting one), those that
     * posted within [RECENT_MS] first, latest first, then the rest by name.
     */
    fun forPicker(apps: List<AppEntry>, chosen: Set<String>, lastPosted: Map<String, Long>, now: Long): List<AppEntry> {
        val shown = apps.filter { it.notifies || it.packageName in chosen || it.packageName in lastPosted }
        val (recent, rest) = shown.partition { a -> lastPosted[a.packageName]?.let { now - it in 0..RECENT_MS } == true }
        return recent.sortedByDescending { lastPosted[it.packageName] } + rest.sortedBy { it.label.lowercase() }
    }

    /** The apps whose name or package contains [query], ignoring case; all of them for a blank query. */
    fun filter(apps: List<AppEntry>, query: String): List<AppEntry> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) apps else apps.filter { q in it.label.lowercase() || q in it.packageName.lowercase() }
    }
}

/** App icons for the picker: loaded off the main thread, kept in a small cache, null when the app has none or is gone. */
object AppIcons {
    private const val SIZE_PX = 96
    private const val CACHE_ICONS = 200
    private val cache = LruCache<String, ImageBitmap>(CACHE_ICONS)

    suspend fun load(context: Context, packageName: String): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap(SIZE_PX, SIZE_PX).asImageBitmap()
                    .also { cache.put(packageName, it) }
            } catch (e: Exception) {
                null
            }
        }
    }
}
