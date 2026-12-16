package io.github.excusemi.pulsesquared.wakeup

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A tap on a wake-up alarm notification that is not ringing: the app opens on the wake-up alarm page (the tabs follow [asked]). */
object WakeUpOpen {
    internal const val EXTRA = "open_wake_up_alarm"
    private val _asked = MutableStateFlow(false)
    val asked: StateFlow<Boolean> = _asked

    fun intent(context: Context): Intent = Intent(context, io.github.excusemi.pulsesquared.MainActivity::class.java)
        .putExtra(EXTRA, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The alarm page as a notification's tap; [code] is unique per notification. */
    fun pending(context: Context, code: Int): PendingIntent =
        PendingIntent.getActivity(context, code, intent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The activity's intent (its start or a new one): asks for the page once. */
    fun onIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA, false) != true) return
        intent.removeExtra(EXTRA)
        _asked.value = true
    }

    fun consumed() { _asked.value = false }
}
