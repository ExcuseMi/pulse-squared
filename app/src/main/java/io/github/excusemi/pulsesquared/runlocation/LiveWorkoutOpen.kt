package io.github.excusemi.pulsesquared.runlocation

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A tap on the workout GPS notification: the app opens on the live workout page (the tabs follow [asked]). */
object LiveWorkoutOpen {
    private const val EXTRA = "open_live_workout"
    private val _asked = MutableStateFlow(false)
    val asked: StateFlow<Boolean> = _asked

    fun intent(context: Context): Intent = Intent(context, io.github.excusemi.pulsesquared.MainActivity::class.java)
        .putExtra(EXTRA, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The activity's intent (its start or a new one): asks for the page once. */
    fun onIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA, false) != true) return
        intent.removeExtra(EXTRA)
        _asked.value = true
    }

    fun consumed() { _asked.value = false }
}
