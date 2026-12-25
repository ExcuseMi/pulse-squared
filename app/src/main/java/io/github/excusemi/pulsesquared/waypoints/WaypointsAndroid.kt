package io.github.excusemi.pulsesquared.waypoints

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The waypoints on the phone: kept in their own preference file (in the phone's backup and in Export data), saved from the watch button. */
object WaypointsAndroid {
    /** The preference file; Export data carries it ([io.github.excusemi.pulsesquared.backup.AppDataTransfer.EXPORT_PREFS]). */
    const val PREFS = "waypoints"
    private const val KEY = "list"

    private val _version = MutableStateFlow(0)

    /** Bumped on every change, so the pages read the list again. */
    val version: StateFlow<Int> = _version

    fun store(context: Context): WaypointStore {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WaypointStore(object : WaypointMemory {
            override fun load(): String? = prefs.getString(KEY, null)
            override fun save(text: String) { prefs.edit().putString(KEY, text).commit(); _version.value++ }
        })
    }

    /** "Save waypoint" pressed on the watch [target] (its key): the position now, kept; the watch buzzes once either way. */
    suspend fun saveFromButton(context: Context, target: String?): WaypointResult {
        val c = context.applicationContext
        val title = { ok: Boolean -> c.getString(if (ok) R.string.wp_buzz_saved else R.string.wp_buzz_failed) }
        return WaypointSaver(
            store = store(c),
            granted = { io.github.excusemi.pulsesquared.services.PhonePosition.granted(c) },
            // A fix up to two minutes old, else a current one (its own wait); never an older one.
            locate = { LastSeenAndroid.fix(c, staleOk = false) },
            places = { PhonePlaces.of(c).all() },
            street = { lat, lon -> LastSeenAndroid.street(c, lat, lon) },
            buzz = { ok -> io.github.excusemi.pulsesquared.routine.live.AppActions.buzzResult(c, target, ok, title(ok), c.getString(R.string.wp_action)) },
            log = { AppLog.log(LogSource.App, it) },
        ).save()
    }

    /** Opens [w] in a map app; false when there is none. */
    fun open(context: Context, w: Waypoint): Boolean = runCatching {
        val uri = Uri.parse(WaypointText.geoUri(w, context.getString(R.string.wp_one)))
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /** [w] as text with a map link, to the share sheet. */
    fun share(context: Context, w: Waypoint) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, WaypointText.share(w, context.getString(R.string.wp_one)))
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** All waypoints as one GPX file to the share sheet (save it to Downloads or send it). Call off the main thread; false when there are none. */
    fun shareGpx(context: Context): Boolean {
        val all = store(context).all()
        if (all.isEmpty()) return false
        val folder = File(context.cacheDir, "health-log-share").apply { mkdirs() }
        val file = File(folder, "waypoints.gpx").apply { writeText(WaypointText.gpx(all, context.getString(R.string.wp_one))) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.healthlog", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        AppLog.log(LogSource.App, "Waypoints exported as GPX: ${all.size}")
        return true
    }
}
