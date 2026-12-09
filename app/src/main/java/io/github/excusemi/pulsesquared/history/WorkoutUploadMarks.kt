package io.github.excusemi.pulsesquared.history

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which workouts were saved for each [UploadSite] ("Saved for Strava" on the row): saved, not uploaded, the app cannot
 * know that. One string set per site in the "workout_uploads" preferences, which Export data carries.
 */
object WorkoutUploadMarks {
    const val PREFS = "workout_uploads"

    private val state = MutableStateFlow<Map<UploadSite, Set<String>>?>(null)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): Map<UploadSite, Set<String>> =
        UploadSite.entries.associateWith { prefs(context).getStringSet(it.id, null)?.toSet().orEmpty() }

    /** The marks, read once and kept current by [mark]. */
    fun flow(context: Context): StateFlow<Map<UploadSite, Set<String>>?> {
        if (state.value == null) state.value = read(context)
        return state
    }

    /** Marks [keys] ([WorkoutUploads.key]) as saved for [site]. */
    fun mark(context: Context, site: UploadSite, keys: Collection<String>) {
        val now = read(context)
        val next = now.getValue(site) + keys
        prefs(context).edit().putStringSet(site.id, next).commit()
        state.value = now + (site to next)
    }

    /** After Import data: read again. */
    fun reload(context: Context) { state.value = read(context) }
}
